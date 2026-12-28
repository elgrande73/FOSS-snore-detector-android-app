package com.aistudio.snoredetector.afkwd.service

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aistudio.snoredetector.afkwd.MainActivity
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.ui.formatDuration

/** Tells how the night was when monitoring ended without the user being in the app. */
object NightResult {
    const val NOTIFICATION_ID = 54324

    /** Shorter sessions are tests, not nights. */
    private const val MIN_MINUTES = 30.0

    /** On the quiet channel: it should be there in the morning, not wake anybody. */
    fun notify(context: Context, sessions: List<MonitoringSession>, isSafetyLimit: Boolean) {
        val night = NightStats.summarize(sessions).lastOrNull() ?: return
        if (night.monitoredMinutes < MIN_MINUTES) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val text = text(context, night, isSafetyLimit)
        val open = PendingIntent.getActivity(
            context, 3,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, SnoreDetectionService.CHANNEL_ID)
            .setContentTitle(context.getString(R.string.your_night))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(R.drawable.ic_notification)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification)
    }

    fun text(context: Context, night: NightSummary, isSafetyLimit: Boolean): String {
        val result = if (night.snoreEventCount == 0) {
            context.getString(R.string.night_without_snoring, formatDuration(night.monitoredMinutes * 60))
        } else {
            context.getString(
                R.string.night_with_snoring, formatDuration(night.totalSnoreMinutes * 60), formatDuration(night.monitoredMinutes * 60), night.score ?: 0
            )
        }
        return if (isSafetyLimit) context.getString(R.string.ended_at_limit, result) else result
    }
}
