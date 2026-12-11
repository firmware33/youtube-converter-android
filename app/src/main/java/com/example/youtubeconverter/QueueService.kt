package com.example.youtubeconverter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Works through [DownloadQueue]. Several jobs can run at the same time.
 *
 * A job that has a song name and no link is searched first, then the first
 * YouTube result is downloaded.
 *
 * The Python part only returns stream URLs. The bytes are downloaded here, so the
 * app can show a real percentage for every item.
 */
class QueueService : Service() {

    companion object {
        const val ACTION_START = "com.example.youtubeconverter.QUEUE_START"
        private const val CHANNEL_ID = "download_queue"
        private const val NOTIFICATION_ID = 42
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var running = false
    private var pendingStart = false
    private var watchJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(applicationContext))
        }
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification("Starting...", 0, true))

        synchronized(lock) {
            pendingStart = true
            if (running) return START_NOT_STICKY
            running = true
        }

        if (watchJob?.isActive != true) {
            watchJob = scope.launch { watchQueue() }
        }

        scope.launch {
            while (true) {
                val more = synchronized(lock) {
                    if (pendingStart) {
                        pendingStart = false
                        true
                    } else {
                        running = false
                        false
                    }
                }
                if (!more) break
                processAll()
            }
            finish()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun processAll() {
        val count = DownloadQueue.parallelDownloads.coerceIn(1, 4)
        coroutineScope {
            repeat(count) {
                launch {
                    while (true) {
                        val job = DownloadQueue.claimNext() ?: break
                        process(job)
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun finish() {
        val jobs = DownloadQueue.jobs.value
        val ok = jobs.count { it.state == JobState.DONE }
        val failed = jobs.count { it.state == JobState.FAILED }
        val canceled = jobs.count { it.state == JobState.CANCELLED }
        val where = DownloadSettings.folderName(applicationContext)
        val text = when {
            jobs.isEmpty() -> "Nothing to download"
            failed == 0 && canceled == 0 -> "$ok file(s) saved in $where"
            else -> listOfNotNull(
                if (ok > 0) "$ok saved" else null,
                if (failed > 0) "$failed failed" else null,
                if (canceled > 0) "$canceled canceled" else null
            ).joinToString(", ")
        }
        notify(completedNotification(text))
        stopForeground(false)
        stopSelf()
    }

    /** Thrown when the user cancels an item. */
    private class CanceledDownload : Exception("Canceled by you")

    private suspend fun process(job: QueueJob) {
        if (DownloadQueue.isCanceled(job.id)) return
        val mode = if (job.mode == JobMode.MP3) "audio" else "video"
        val module = Python.getInstance().getModule("queue_download")
        val info: List<PyObject>
        var usedQuery = ""

        if (job.url.isEmpty() && job.query.isNotEmpty()) {
            // One yt-dlp run does the search and the format lookup, so a song
            // does not pay for two extractions.
            DownloadQueue.update(job.id) {
                it.copy(state = JobState.SEARCHING, progress = 0.01f, note = "Searching: ${job.query}")
            }
            info = try {
                module.callAttr("resolve_query", job.query, mode, job.resolution).asList()
            } catch (e: Exception) {
                fail(job.id, e.localizedMessage ?: "Search failed")
                return
            }
            usedQuery = info.getOrNull(9)?.toString().orEmpty()
        } else if (job.url.isNotEmpty()) {
            DownloadQueue.update(job.id) {
                it.copy(state = JobState.FETCHING, progress = 0.02f, note = "Reading video info")
            }
            info = try {
                module.callAttr("get_download_info", job.url, mode, job.resolution).asList()
            } catch (e: Exception) {
                fail(job.id, e.localizedMessage ?: "Could not read the video")
                return
            }
        } else {
            fail(job.id, "This item has no link")
            return
        }

        if (info.getOrNull(0)?.toString() != "True") {
            val reason = info.getOrNull(1)?.toString().orEmpty().take(160)
            fail(job.id, reason.ifEmpty { "No YouTube result" })
            return
        }

        processLink(job, info, usedQuery)
    }

    private suspend fun processLink(job: QueueJob, info: List<PyObject>, usedQuery: String) {
        val title = info[2].toString()
        val videoUrl = info[3].toString()
        val videoSize = info[4].toString().toLongOrNull() ?: 0L
        val audioUrl = info[5].toString()
        val audioSize = info[6].toString().toLongOrNull() ?: 0L
        val ext = info[7].toString().ifEmpty { "m4a" }
        // YouTube checks the same headers yt-dlp used, or it answers 403.
        val headers = info.getOrNull(8)?.toString().orEmpty()
        val safeTitle = sanitize(title.ifEmpty { "download_${job.id}" })

        val startNote = if (usedQuery.isNotEmpty() && usedQuery != job.query) {
            "Found with \"$usedQuery\" - starting download"
        } else {
            "Starting download"
        }
        DownloadQueue.update(job.id) { it.copy(title = title, note = startNote) }

        val dir = File(cacheDir, "queue").apply { mkdirs() }
        val videoFile = File(dir, "${job.id}_video.mp4")
        val audioFile = File(dir, "${job.id}_audio.$ext")

        try {
            if (videoUrl.isNotEmpty() && audioUrl.isNotEmpty()) {
                downloadToFile(job.id, videoUrl, videoFile, videoSize, headers) { percent ->
                    progress(job.id, 0.05f + 0.50f * percent / 100f, "Video ${percent.toInt()}%")
                }
                if (DownloadQueue.isCanceled(job.id)) throw CanceledDownload()
                downloadToFile(job.id, audioUrl, audioFile, audioSize, headers) { percent ->
                    progress(job.id, 0.55f + 0.30f * percent / 100f, "Audio ${percent.toInt()}%")
                }
                if (DownloadQueue.isCanceled(job.id)) throw CanceledDownload()

                DownloadQueue.update(job.id) {
                    it.copy(state = JobState.CONVERTING, progress = 0.9f, note = "Merging video and audio")
                }
                val out = File(dir, "${job.id}_out.mp4")
                mergeVideoAndAudio(applicationContext, videoFile.absolutePath, audioFile.absolutePath, out.absolutePath)
                if (!out.exists() || out.length() == 0L) throw IOException("Merge failed")
                saveOutput(out.absolutePath, safeTitle, "mp4")
                out.delete()
            } else {
                downloadToFile(job.id, audioUrl, audioFile, audioSize, headers) { percent ->
                    progress(job.id, 0.05f + 0.75f * percent / 100f, "Audio ${percent.toInt()}%")
                }
                if (DownloadQueue.isCanceled(job.id)) throw CanceledDownload()

                DownloadQueue.update(job.id) {
                    it.copy(state = JobState.CONVERTING, progress = 0.85f, note = "Converting to MP3")
                }
                val out = File(dir, "${job.id}_out.mp3")
                convertAudioToMp3(applicationContext, audioFile.absolutePath, out.absolutePath)
                if (!out.exists() || out.length() == 0L) throw IOException("Conversion failed")
                saveOutput(out.absolutePath, safeTitle, "mp3")
                out.delete()
            }

            videoFile.delete()
            audioFile.delete()
            val where = DownloadSettings.folderName(applicationContext)
            DownloadQueue.update(job.id) {
                it.copy(state = JobState.DONE, progress = 1f, title = title, note = "Saved in $where")
            }
        } catch (e: Exception) {
            videoFile.delete()
            audioFile.delete()
            if (e is CanceledDownload || DownloadQueue.isCanceled(job.id)) {
                DownloadQueue.update(job.id) {
                    it.copy(state = JobState.CANCELLED, progress = 0f, note = "Canceled by you")
                }
            } else {
                fail(job.id, e.localizedMessage ?: "Download failed")
            }
        }
    }

    /** Saves to the folder the user picked, or to Download/Converted Files. */
    private fun saveOutput(path: String, baseName: String, ext: String) {
        val tree = DownloadSettings.folderUri(applicationContext)
        if (tree != null && DownloadSettings.saveToFolder(applicationContext, tree, File(path), baseName, ext)) {
            return
        }
        saveToDownloads(applicationContext, path, "$baseName.$ext", ext)
    }

    private fun fail(id: Long, message: String) {
        DownloadQueue.update(id) { it.copy(state = JobState.FAILED, note = message) }
    }

    private val lastNote = HashMap<Long, String>()
    private val lastPercent = HashMap<Long, Int>()

    private fun progress(id: Long, value: Float, note: String) {
        val percent = (value * 100).toInt()
        if (lastNote[id] == note && lastPercent[id] == percent) return
        lastNote[id] = note
        lastPercent[id] = percent
        DownloadQueue.update(id) { it.copy(state = JobState.DOWNLOADING, progress = value, note = note) }
    }

    /** Copies one URL to a file and reports the percentage of the bytes received. */
    private fun downloadToFile(
        jobId: Long,
        url: String,
        dest: File,
        knownSize: Long,
        headers: String,
        onProgress: (Int) -> Unit
    ) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Accept-Encoding", "identity")
                headers.lineSequence().forEach { line ->
                    val split = line.indexOf(':')
                    if (split > 0) {
                        val name = line.substring(0, split).trim()
                        val value = line.substring(split + 1).trim()
                        if (name.isNotEmpty() && value.isNotEmpty()) setRequestProperty(name, value)
                    }
                }
            }
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Server said $code")

            val total = if (connection.contentLengthLong > 0) connection.contentLengthLong else knownSize
            var received = 0L
            var lastReported = 0L

            connection.inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    onProgress(0)
                    while (true) {
                        if (DownloadQueue.isCanceled(jobId)) throw CanceledDownload()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        received += count
                        if (received - lastReported >= 512 * 1024) {
                            lastReported = received
                            onProgress(if (total > 0) (received * 100 / total).toInt() else 0)
                        }
                    }
                }
            }
            onProgress(100)
        } finally {
            connection?.disconnect()
        }
    }

    private fun sanitize(name: String): String {
        val cleaned = name.map { c ->
            if (c.isLetterOrDigit() || c == ' ' || c == '_' || c == '-' || c == '.') c else '_'
        }.joinToString("").trim()
        return cleaned.take(80).ifEmpty { "download" }
    }

    private suspend fun watchQueue() {
        DownloadQueue.jobs.collect { jobs ->
            if (jobs.isEmpty()) return@collect
            val total = jobs.size
            val finished = jobs.count {
                it.state == JobState.DONE || it.state == JobState.FAILED || it.state == JobState.CANCELLED
            }
            val fraction = jobs.sumOf { job ->
                when (job.state) {
                    JobState.DONE, JobState.FAILED, JobState.CANCELLED -> 1.0
                    else -> job.progress.toDouble()
                }
            } / total
            val current = jobs.firstOrNull {
                it.state == JobState.SEARCHING || it.state == JobState.FETCHING ||
                    it.state == JobState.DOWNLOADING || it.state == JobState.CONVERTING
            }
            val text = current?.let { "${it.title.ifEmpty { it.query.ifEmpty { "Video" } }} - ${it.note}" }
                ?: "$finished of $total finished"
            notify(buildNotification(text, (fraction * 100).toInt(), false))
        }
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Shows the download queue progress" }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String, percent: Int, indeterminate: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Downloads")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(!indeterminate)
            .setProgress(100, percent, indeterminate)
            .build()
    }

    private fun completedNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Downloads finished")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    }

    private fun notify(notification: Notification) {
        if (ActivityCompat.checkSelfPermission(
                this,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
    }
}
