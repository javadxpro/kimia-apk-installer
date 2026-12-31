package com.kimia.apkinstaller.core

import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Sequential job queue (pure JVM).
 *
 * Installs/backups/restores run one at a time on a single worker thread:
 * package installation is a device-global operation, so parallelism would
 * only create races. The queue supports cancellation (cooperative, checked
 * by tasks through [JobControl]), reordering of waiting jobs, and snapshot
 * reads for the UI. All state changes fire [Listener.onChanged].
 *
 * The Android layer submits real tasks (installers, backup engine, ...);
 * this class knows nothing about Android.
 */
class QueueManager(private val listener: Listener? = null) {

    enum class JobState { QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED }

    enum class JobType { INSTALL, UNINSTALL, BACKUP, RESTORE, EXTRACT, VERIFY, SCAN, APP_BATCH, GENERIC }

    /** Outcome of a task body. */
    sealed interface Outcome {
        data class Success(val detail: String? = null) : Outcome
        data class Failure(val code: String, val message: String) : Outcome
    }

    /** Control surface handed to the running task. */
    interface JobControl {
        val jobId: String
        val isCancelled: Boolean
        fun reportProgress(fraction: Float, message: String? = null)
        /** Register cleanup to run if the job is cancelled (e.g. kill a pm process). */
        fun onCancel(action: () -> Unit)
    }

    data class Job(
        val id: String,
        val type: JobType,
        val title: String,
        @Volatile var state: JobState = JobState.QUEUED,
        @Volatile var progress: Float = 0f,
        @Volatile var message: String? = null,
        @Volatile var errorCode: String? = null,
        val createdAtMs: Long,
        @Volatile var startedAtMs: Long? = null,
        @Volatile var finishedAtMs: Long? = null,
        internal var seq: Long = 0L,
        internal val task: ((JobControl) -> Outcome)? = null
    )

    interface Listener {
        fun onChanged(job: Job)
    }

    private val lock = Any()
    private val waiting = LinkedBlockingQueue<QueuedWork>()
    private val jobs = LinkedHashMap<String, Job>()
    private val seqCounter = AtomicLong(0)
    private val shutdownFlag = AtomicBoolean(false)

    @Volatile
    private var worker: Thread? = null

    private class QueuedWork(val job: Job, val control: ControlImpl)

    private inner class ControlImpl(override val jobId: String) : JobControl {
        @Volatile
        override var isCancelled: Boolean = false
            private set

        @Volatile
        private var cancelAction: (() -> Unit)? = null

        override fun onCancel(action: () -> Unit) {
            cancelAction = action
        }

        fun requestCancel() {
            isCancelled = true
            try {
                cancelAction?.invoke()
            } catch (_: Exception) {
                // Cleanup must never break the queue thread.
            }
        }

        override fun reportProgress(fraction: Float, message: String?) {
            val job = synchronized(lock) { jobs[jobId] } ?: return
            job.progress = fraction.coerceIn(0f, 1f)
            if (message != null) job.message = message
            listener?.onChanged(job.snapshot())
        }
    }

    private fun Job.snapshot(): Job = copy(
        // task/seq are internal plumbing; snapshots handed to listeners/UI are data-only.
        task = null
    )

    fun start() {
        if (worker?.isAlive == true) return
        val t = Thread({ runLoop() }, "kimia-queue")
        t.isDaemon = true
        worker = t
        t.start()
    }

    fun shutdown() {
        shutdownFlag.set(true)
        worker?.interrupt()
        worker = null
    }

    private fun runLoop() {
        while (!shutdownFlag.get()) {
            val work = try {
                waiting.take()
            } catch (_: InterruptedException) {
                if (shutdownFlag.get()) break else continue
            }
            runJob(work)
        }
    }

    private fun runJob(work: QueuedWork) {
        val job = work.job
        if (work.control.isCancelled) {
            finish(job, JobState.CANCELLED, Outcome.Failure("CANCELLED", "Cancelled before start"))
            return
        }
        synchronized(lock) {
            job.state = JobState.RUNNING
            job.startedAtMs = System.currentTimeMillis()
        }
        listener?.onChanged(job.snapshot())

        val outcome: Outcome = try {
            job.task?.invoke(work.control) ?: Outcome.Failure("NO_TASK", "Job has no task")
        } catch (e: InterruptedException) {
            Outcome.Failure("CANCELLED", "Interrupted")
        } catch (e: Exception) {
            Outcome.Failure("EXCEPTION", e.message ?: e.javaClass.simpleName)
        }

        val finalState = when {
            work.control.isCancelled -> JobState.CANCELLED
            outcome is Outcome.Success -> JobState.SUCCEEDED
            else -> JobState.FAILED
        }
        finish(job, finalState, outcome)
    }

    private fun finish(job: Job, state: JobState, outcome: Outcome) {
        synchronized(lock) {
            job.state = state
            job.finishedAtMs = System.currentTimeMillis()
            if (outcome is Outcome.Failure) {
                job.errorCode = outcome.code
                job.message = outcome.message
            } else if (outcome is Outcome.Success) {
                job.progress = 1f
                if (!outcome.detail.isNullOrBlank()) job.message = outcome.detail
            }
        }
        listener?.onChanged(job.snapshot())
    }

    /** Enqueues a job; returns its id. [task] runs on the worker thread. */
    fun submit(type: JobType, title: String, task: (JobControl) -> Outcome): String {
        val id = UUID.randomUUID().toString()
        val job = Job(
            id = id,
            type = type,
            title = title,
            createdAtMs = System.currentTimeMillis(),
            seq = seqCounter.incrementAndGet(),
            task = task
        )
        val control = ControlImpl(id)
        synchronized(lock) { jobs[id] = job }
        waiting.put(QueuedWork(job, control))
        listener?.onChanged(job.snapshot())
        return id
    }

    fun cancel(jobId: String): Boolean {
        val job = synchronized(lock) { jobs[jobId] } ?: return false
        if (job.state == JobState.SUCCEEDED || job.state == JobState.FAILED || job.state == JobState.CANCELLED) return false
        // Cancel the control (running task cooperates / cleanup hook fires).
        controls[jobId]?.requestCancel()
        if (job.state == JobState.QUEUED) {
            // Remove from the waiting queue so it finishes immediately as CANCELLED.
            waiting.removeAll { it.job.id == jobId }
            finish(job, JobState.CANCELLED, Outcome.Failure("CANCELLED", "Cancelled"))
        }
        return true
    }

    fun retry(jobId: String): String? {
        val old = synchronized(lock) { jobs[jobId] } ?: return null
        val task = old.task ?: return null
        return submit(old.type, old.title, task)
    }

    fun moveUp(jobId: String): Boolean = reorder(jobId, -1)
    fun moveDown(jobId: String): Boolean = reorder(jobId, 1)

    private fun reorder(jobId: String, delta: Int): Boolean {
        var target: QueuedWork? = null
        synchronized(lock) {
            val waitingJobs = jobs.values
                .filter { it.state == JobState.QUEUED }
                .sortedBy { it.seq }
            val idx = waitingJobs.indexOfFirst { it.id == jobId }
            if (idx < 0) return false
            val swapIdx = idx + delta
            if (swapIdx !in waitingJobs.indices) return false
            val a = waitingJobs[idx]
            val b = waitingJobs[swapIdx]
            val tmp = a.seq; a.seq = b.seq; b.seq = tmp
            // Rebuild the blocking queue in the new order.
            val pending = mutableListOf<QueuedWork>()
            while (true) {
                val w = waiting.poll() ?: break
                pending.add(w)
            }
            pending.sortBy { it.job.seq }
            pending.forEach { waiting.put(it) }
            target = pending.firstOrNull { it.job.id == jobId }
        }
        return target != null
    }

    fun clearFinished() {
        synchronized(lock) {
            val it = jobs.entries.iterator()
            while (it.hasNext()) {
                val j = it.next().value
                if (j.state == JobState.SUCCEEDED || j.state == JobState.FAILED || j.state == JobState.CANCELLED) {
                    it.remove()
                    controls.remove(j.id)
                }
            }
        }
    }

    fun snapshot(): List<Job> = synchronized(lock) {
        jobs.values
            .sortedWith(compareBy<Job> { orderOf(it.state) }.thenBy { it.seq })
            .map { it.snapshot() }
    }

    fun job(jobId: String): Job? = synchronized(lock) { jobs[jobId]?.snapshot() }

    private fun orderOf(state: JobState): Int = when (state) {
        JobState.RUNNING -> 0
        JobState.QUEUED -> 1
        else -> 2
    }

    // Live controls by job id, used by cancel(). Guarded by `lock`.
    private val controls = mutableMapOf<String, ControlImpl>()
}
