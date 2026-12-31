package com.kimia.apkinstaller.core

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.kimia.apkinstaller.MainActivity
import com.kimia.apkinstaller.R

/**
 * Foreground-style progress notifications for long jobs (install/backup/...).
 * Notifications are posted only for jobs that actually run; permission is
 * requested by the UI layer on Android 13+ (see MainActivity).
 */
class JobNotifier(private val context: Context) {

    private val lastProgress = mutableMapOf<String, Int>()

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_JOBS, context.getString(R.string.notification_channel_jobs), NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Installals, backups and long operations" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_INSTALLS, context.getString(R.string.notification_channel_installs), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Finished installations" }
        )
    }

    fun onJobChanged(job: QueueManager.Job) {
        try {
            when (job.state) {
                QueueManager.JobState.RUNNING -> {
                    val pct = (job.progress * 100).toInt()
                    val prev = lastProgress[job.id] ?: -1
                    // Throttle updates to 5% steps to avoid notification churn.
                    if (pct - prev >= 5 || prev < 0) {
                        lastProgress[job.id] = pct
                        notifyProgress(job, pct)
                    }
                }
                QueueManager.JobState.SUCCEEDED -> {
                    lastProgress.remove(job.id)
                    notifyFinished(job, success = true)
                }
                QueueManager.JobState.FAILED, QueueManager.JobState.CANCELLED -> {
                    lastProgress.remove(job.id)
                    if (job.state == QueueManager.JobState.FAILED) notifyFinished(job, success = false)
                    else NotificationManagerCompat.from(context).cancel(job.id.hashCode())
                }
                QueueManager.JobState.QUEUED -> Unit
            }
        } catch (_: Exception) {
            // Notifications are best-effort only.
        }
    }

    private fun hasPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun notifyProgress(job: QueueManager.Job, pct: Int) {
        if (!hasPermission()) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            context, job.id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL_JOBS)
            .setSmallIcon(R.drawable.ic_stat_kimia)
            .setContentTitle(job.title)
            .setContentText(job.message ?: "")
            .setProgress(100, pct, pct == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(job.id.hashCode(), n) }
    }

    private fun notifyFinished(job: QueueManager.Job, success: Boolean) {
        if (!hasPermission()) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_PAGE, "history")
        }
        val pi = PendingIntent.getActivity(
            context, job.id.hashCode() + 1, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, if (success) CHANNEL_INSTALLS else CHANNEL_JOBS)
            .setSmallIcon(R.drawable.ic_stat_kimia)
            .setContentTitle(job.title)
            .setContentText(job.message ?: if (success) "Completed" else "Failed")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(job.id.hashCode(), n) }
    }

    companion object {
        const val CHANNEL_JOBS = "kimia_jobs"
        const val CHANNEL_INSTALLS = "kimia_installs"
        const val EXTRA_OPEN_PAGE = "kimia_open_page"
    }
}
