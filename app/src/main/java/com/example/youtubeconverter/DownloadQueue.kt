package com.example.youtubeconverter

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class JobMode { MP3, MP4 }

enum class JobState { QUEUED, SEARCHING, FETCHING, DOWNLOADING, CONVERTING, DONE, FAILED, CANCELLED }

data class QueueJob(
    val id: Long,
    val url: String = "",
    val query: String = "",
    val title: String = "",
    val mode: JobMode = JobMode.MP3,
    val resolution: String = "",
    val state: JobState = JobState.QUEUED,
    val progress: Float = 0f,
    val note: String = ""
)

/** True while the item is not finished yet. */
fun JobState.isActive(): Boolean = when (this) {
    JobState.QUEUED, JobState.SEARCHING, JobState.FETCHING,
    JobState.DOWNLOADING, JobState.CONVERTING -> true
    else -> false
}

/**
 * One shared list of download jobs. The screen reads it, and the service writes it.
 */
object DownloadQueue {

    private val _jobs = MutableStateFlow<List<QueueJob>>(emptyList())
    val jobs: StateFlow<List<QueueJob>> = _jobs

    /** How many jobs download at the same time. */
    val parallelDownloads: Int = 4

    private var nextId = 1L
    private val lock = Any()

    fun add(links: List<String>, mode: JobMode, resolution: String = ""): Int = addJobs(
        links.map { link -> QueueJob(id = 0, url = link.trim(), mode = mode, resolution = resolution) }
    )

    /** Adds song names. The service searches each name and downloads the first result. */
    fun addQueries(queries: List<String>, mode: JobMode, resolution: String = ""): Int = addJobs(
        queries.map { query -> QueueJob(id = 0, query = query.trim(), mode = mode, resolution = resolution) }
    )

    private fun addJobs(items: List<QueueJob>): Int {
        val clean = items.filter { it.url.isNotEmpty() || it.query.isNotEmpty() }
        if (clean.isEmpty()) return 0
        val withIds = clean.map { it.copy(id = nextId++) }
        _jobs.update { it + withIds }
        return withIds.size
    }

    fun update(id: Long, change: (QueueJob) -> QueueJob) {
        _jobs.update { list -> list.map { if (it.id == id) change(it) else it } }
    }

    /**
     * Takes the next waiting job and marks it as taken, so that two workers never
     * download the same item.
     */
    fun claimNext(): QueueJob? = synchronized(lock) {
        val job = _jobs.value.firstOrNull { it.state == JobState.QUEUED } ?: return null
        _jobs.update { list -> list.map { if (it.id == job.id) it.copy(state = JobState.FETCHING) else it } }
        job
    }

    /** Stops one item. A waiting item is skipped, a running item stops at the next block. */
    fun cancel(id: Long) {
        _jobs.update { list ->
            list.map {
                if (it.id == id && it.state.isActive()) {
                    it.copy(state = JobState.CANCELLED, note = "Canceled by you", progress = 0f)
                } else {
                    it
                }
            }
        }
    }

    /** The worker asks this between blocks, so it can stop fast. */
    fun isCanceled(id: Long): Boolean =
        _jobs.value.any { it.id == id && it.state == JobState.CANCELLED }

    fun resetFailed() {
        _jobs.update { list ->
            list.map {
                if (it.state == JobState.FAILED) it.copy(state = JobState.QUEUED, progress = 0f, note = "")
                else it
            }
        }
    }

    fun clearFinished() {
        _jobs.update { list -> list.filter { it.state.isActive() } }
    }
}
