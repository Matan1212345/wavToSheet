package io.github.matan1212345.wavtosheet.process

import io.github.matan1212345.wavtosheet.core.Stage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the processing service is doing now, for the Home card and the notification. */
data class Job(
    val songId: String,
    val title: String,
    val stage: Stage?,
    /** 0..1 over all stages. */
    val overall: Double,
    /** Seconds, or null until there's enough progress to estimate. */
    val secondsLeft: Long?,
    val queued: Int,
)

object ProcessingState {
    private val _job = MutableStateFlow<Job?>(null)
    val job: StateFlow<Job?> = _job.asStateFlow()

    internal fun set(job: Job?) {
        _job.value = job
    }
}
