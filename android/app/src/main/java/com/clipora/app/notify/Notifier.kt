package com.clipora.app.notify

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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.clipora.app.MainActivity
import com.clipora.app.R
import com.clipora.app.data.local.JobEntity
import com.clipora.app.data.settings.SettingsStore
import com.clipora.core.jobs.JobKind

/** Posts "your video is ready" notifications, only if the user opted in and the app is in the background. */
class Notifier(private val context: Context, private val settings: SettingsStore) {

    fun createChannel() {
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.channel_jobs_name), NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = context.getString(R.string.channel_jobs_desc)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun jobFinished(job: JobEntity, success: Boolean) {
        if (!settings.settings.value.notificationsEnabled) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val foreground = runCatching {
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }.getOrDefault(false)
        if (foreground) return

        val what = when (JobKind.fromWire(job.kind)) {
            JobKind.SCENE_CLIP -> "Scene clip"
            JobKind.PHOTO_CLIP -> "Photo animation"
            JobKind.ASSEMBLE -> "Your video"
            JobKind.AVATAR -> "Your cartoon avatar"
        }
        val title = if (success) "$what is ready" else "$what couldn't be generated"
        val text = if (success) (if (job.isSample) "Demo sample output · tap to preview" else "Tap to preview and export")
            else (job.errorMessage ?: "Your draft is saved. Tap to retry.")
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_PROJECT_ID, job.projectId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(context, job.idempotencyKey.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(job.idempotencyKey.hashCode(), n)
        } catch (_: SecurityException) { /* permission revoked between check and post */ }
    }

    companion object { const val CHANNEL = "clipora_jobs" }
}
