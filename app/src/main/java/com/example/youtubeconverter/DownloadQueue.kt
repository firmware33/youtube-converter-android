package com.example.youtubeconverter

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class JobMode { MP3, MP4 }

enum class JobState { QUEUED, SEARCHING, FETCHING, DOWNLOADING, CONVERTING, DONE, FAILED }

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

    fun resetFailed() {
        _jobs.update { list ->
            list.map {
                if (it.state == JobState.FAILED) it.copy(state = JobState.QUEUED, progress = 0f, note = "")
                else it
            }
        }
    }

    fun clearFinished() {
        _jobs.update { list ->
            list.filter {
                it.state == JobState.QUEUED || it.state == JobState.SEARCHING ||
                    it.state == JobState.FETCHING || it.state == JobState.DOWNLOADING ||
                    it.state == JobState.CONVERTING
            }
        }
    }
}
