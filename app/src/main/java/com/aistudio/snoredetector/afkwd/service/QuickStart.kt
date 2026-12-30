package com.aistudio.snoredetector.afkwd.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.aistudio.snoredetector.afkwd.MainActivity
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.ui.pausedText

/**
 * Starts monitoring for the tile and the icon's shortcut. Not exported, so unlike
 * [MonitorControlActivity] it needs no opt-in: only the system can open it, on behalf of the user.
 */
class QuickStartActivity : MonitorControlActivity() {
    override val isAllowed: Boolean get() = true
}

/** Tile in Android's quick settings that starts and stops monitoring. */
class MonitorTileService : TileService() {
    override fun onStartListening() {
        val isRunning = SnoreDetectionService.isServiceRunning.value
        qsTile?.apply {
            state = if (isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = getString(R.string.app_name)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = getString(if (!isRunning) R.string.off else SnoreDetectionService.pausedFor.value?.pausedText ?: R.string.listening)
            updateTile()
        }
    }

    override fun onClick() {
        when {
            SnoreDetectionService.isServiceRunning.value -> MonitorControl.stopMonitoring(this)
            isLocked -> unlockAndRun(::start)
            else -> start()
        }
    }

    // The older way is only used where the newer one doesn't exist
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun start() {
        val intent = QuickStart.intent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 4, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

/** Ways to start monitoring without opening the app first. */
object QuickStart {
    private const val SHORTCUT_ID = "start_monitoring"

    /** The microphone has to be allowed in the app before anything else can start it. */
    fun intent(context: Context): Intent {
        val hasMicrophone = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        return if (hasMicrophone) {
            Intent(context, QuickStartActivity::class.java).setAction(MonitorControl.ACTION_START_MONITORING)
        } else {
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
        }
    }

    /** Shows up when the app icon is held. */
    fun publishShortcut(context: Context) {
        try {
            val shortcut = ShortcutInfoCompat.Builder(context, SHORTCUT_ID)
                .setShortLabel(context.getString(R.string.start_monitoring))
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(intent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                .build()
            ShortcutManagerCompat.setDynamicShortcuts(context, listOf(shortcut))
        } catch (e: RuntimeException) {
            Log.w("QuickStart", "The shortcut could not be published", e)
        }
    }

    /** Android asks the tile for its state only when it is told that there is news. */
    fun refreshTile(context: Context) {
        // Called when monitoring starts, which must not fail because a device has no quick settings
        try {
            TileService.requestListeningState(context, tile(context))
        } catch (e: RuntimeException) {
            Log.w("QuickStart", "The tile could not be refreshed", e)
        }
    }

    /** Whether Android lets the app offer its tile. Otherwise the user has to look for it. */
    val canOfferTile: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun offerTile(context: Context) {
        if (!canOfferTile) return
        context.getSystemService(android.app.StatusBarManager::class.java)?.requestAddTileService(
            tile(context), context.getString(R.string.app_name), Icon.createWithResource(context, R.drawable.ic_notification),
            ContextCompat.getMainExecutor(context)
        ) { }
    }

    private fun tile(context: Context) = ComponentName(context, MonitorTileService::class.java)
}
