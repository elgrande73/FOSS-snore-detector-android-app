package com.aistudio.snoredetector.afkwd.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.content.edit
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.ErrorLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A monitoring session as last persisted by the service.
 *
 * It lives outside the process on purpose: when Android or a phone maker kills the process no code
 * runs, so a session that is still stored after the service is gone is the only evidence that
 * monitoring ended early. It is removed only by a clean stop.
 */
internal data class RunningSession(
    val startedAt: Long,
    val lastActiveAt: Long,
    /** Row in monitoring_sessions, so that a resumed night continues its row instead of adding one. */
    val rowId: Long? = null
)

/** What a first onStartCommand should do, given what was left behind by the previous process. */
internal sealed interface SessionStart {
    /** The user started monitoring. [abandoned] is an older session that never ended cleanly. */
    data class Fresh(val abandoned: RunningSession?) : SessionStart

    /** Android restarted the service in the middle of [session]. */
    data class Resume(val session: RunningSession) : SessionStart

    /** Android restarted the service but there is nothing left to resume, so it must not record. */
    data class Refuse(val expired: RunningSession?) : SessionStart
}

internal fun decideSessionStart(
    stored: RunningSession?,
    isSystemRestart: Boolean,
    now: Long,
    limitMs: Long
): SessionStart = when {
    !isSystemRestart -> SessionStart.Fresh(abandoned = stored)
    stored == null -> SessionStart.Refuse(expired = null)
    now - stored.startedAt >= limitMs -> SessionStart.Refuse(expired = stored)
    else -> SessionStart.Resume(stored)
}

/** The end of a gap: monitoring would have stopped by itself at the session limit anyway. */
internal fun interruptionEnd(session: RunningSession, now: Long, limitMs: Long): Long =
    minOf(now, session.startedAt + limitMs).coerceAtLeast(session.lastActiveAt)

/** SharedPreferences rather than Room: the record has to be a cheap write every heartbeat. */
internal class RunningSessionStore(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("snore_monitoring_session", Context.MODE_PRIVATE)

    fun activeSession(): RunningSession? {
        if (!prefs.contains(KEY_STARTED_AT)) return null
        val startedAt = prefs.getLong(KEY_STARTED_AT, 0L)
        return RunningSession(
            startedAt = startedAt,
            lastActiveAt = prefs.getLong(KEY_LAST_ACTIVE_AT, startedAt),
            rowId = if (prefs.contains(KEY_ROW_ID)) prefs.getLong(KEY_ROW_ID, 0L) else null
        )
    }

    fun begin(now: Long) {
        prefs.edit { remove(KEY_ROW_ID).putLong(KEY_STARTED_AT, now).putLong(KEY_LAST_ACTIVE_AT, now) }
    }

    fun linkRow(rowId: Long) {
        prefs.edit { putLong(KEY_ROW_ID, rowId) }
    }

    fun heartbeat(now: Long) {
        prefs.edit { putLong(KEY_LAST_ACTIVE_AT, now) }
    }

    fun clear() {
        prefs.edit { remove(KEY_STARTED_AT).remove(KEY_LAST_ACTIVE_AT).remove(KEY_ROW_ID) }
    }

    /** Latest interruption the user has not acknowledged on the dashboard yet. */
    var pendingNotice: String?
        get() = prefs.getString(KEY_PENDING_NOTICE, null)
        set(value) = prefs.edit { putString(KEY_PENDING_NOTICE, value) }

    var isBatteryHintDismissed: Boolean
        get() = prefs.getBoolean(KEY_BATTERY_HINT_DISMISSED, false)
        set(value) = prefs.edit { putBoolean(KEY_BATTERY_HINT_DISMISSED, value) }

    private companion object {
        const val KEY_STARTED_AT = "startedAt"
        const val KEY_LAST_ACTIVE_AT = "lastActiveAt"
        const val KEY_ROW_ID = "rowId"
        const val KEY_PENDING_NOTICE = "pendingNotice"
        const val KEY_BATTERY_HINT_DISMISSED = "batteryHintDismissed"
    }
}

internal object MonitoringInterruptions {
    const val ERROR_TYPE = "MONITORING_INTERRUPTED"

    /**
     * How long after the last heartbeat a session may still be picked up by a system restart.
     * Opening the app during that window must not close a session the service is about to resume.
     */
    private const val RESTART_GRACE_MS = 60_000L

    /** Whether the app ended last time because something in a native library went wrong. Before Android 11 there is no telling. */
    fun wasNativeCrash(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return manager.getHistoricalProcessExitReasons(null, 0, 1).firstOrNull()?.reason == ApplicationExitInfo.REASON_CRASH_NATIVE
    }

    private fun clock(millis: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

    fun gapMessage(context: Context, from: Long, to: Long): String = context.getString(R.string.interrupted, clock(from), clock(to))

    fun resumedMessage(context: Context, from: Long, to: Long): String =
        context.getString(R.string.interrupted_resumed, clock(from), clock(to))

    fun microphoneMessage(context: Context, from: Long, to: Long): String =
        context.getString(R.string.microphone_interrupted, clock(from), clock(to))

    fun restartRefusedMessage(context: Context, at: Long): String = context.getString(R.string.restart_refused, clock(at))

    fun silentRestartMessage(context: Context, at: Long): String = context.getString(R.string.silent_after_restart, clock(at))

    /** Shows [message] on the dashboard and keeps it in History under Problems. */
    fun record(context: Context, store: RunningSessionStore, message: String, session: RunningSession?) {
        store.pendingNotice = message
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        ErrorLogger.log(
            context = context,
            errorType = ERROR_TYPE,
            message = message,
            component = "Service",
            additionalDiagnostics = mapOf(
                "SessionStart" to (session?.startedAt?.toString() ?: "N/A"),
                "LastActive" to (session?.lastActiveAt?.toString() ?: "N/A"),
                "BatteryOptimizationDisabled" to
                    powerManager.isIgnoringBatteryOptimizations(context.packageName).toString()
            )
        )
    }

    /**
     * Reports a session whose process died without Android ever restarting it. Nothing can run at
     * the moment of such a kill, so this happens the next time the app is opened.
     * @return that session, if there is one
     */
    fun reportAbandonedSession(context: Context, now: Long = System.currentTimeMillis()): RunningSession? {
        if (SnoreDetectionService.isServiceRunning.value) return null
        val store = RunningSessionStore(context)
        val session = store.activeSession()?.takeIf { now - it.lastActiveAt >= RESTART_GRACE_MS } ?: return null
        val end = interruptionEnd(session, now, SnoreDetectionService.LIMIT_DURATION_MS)
        record(context, store, gapMessage(context, session.lastActiveAt, end), session)
        store.clear()
        return session
    }
}
