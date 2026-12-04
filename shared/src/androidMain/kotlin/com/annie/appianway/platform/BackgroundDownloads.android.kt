package com.annie.appianway.platform

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.annie.appianway.AppGraph
import com.annie.appianway.offline.OfflineRegion
import com.annie.appianway.offline.OfflineState
import com.annie.appianway.ui.offline.statusOf
import com.annie.appianway.ui.offline.tilesOf
import com.annie.appianway.util.formatBytes
import com.annie.appianway.util.formatCount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val OUTCOME_NOTIFICATION_ID = 2

internal class ServiceBackedDownloads(private val context: Context) : BackgroundDownloads {

    override val unattended: Boolean get() = true

    override fun appInFront() {
        context.getSystemService(NotificationManager::class.java)?.cancel(OUTCOME_NOTIFICATION_ID)
    }

    override fun setActive(active: Boolean) {
        if (!active) return
        try {
            context.startForegroundService(Intent(context, OfflineDownloadService::class.java))
        } catch (_: RuntimeException) {
            // pass
        }
    }
}

class OfflineDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var attending: Job? = null
    private var lastStartId = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private val notifications: NotificationManager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val graph = appGraphFor(this)
        val offline = graph.offline
        if (intent?.action == ACTION_PAUSE) {
            intent.getStringExtra(EXTRA_REGION)?.let(offline::pause)
            if (current(offline.regions) == null) {
                attending?.cancel()
                keepAwake(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }

        ensureChannel()
        val regions = offline.regions
        val current = current(regions)
        try {
            startForeground(ONGOING_ID, ongoing(current, queuedBehind(regions, current)), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (_: RuntimeException) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (attending?.isActive != true) attending = scope.launch { attend(graph, startedAgain = intent == null) }
        return START_STICKY
    }

    private suspend fun attend(graph: AppGraph, startedAgain: Boolean) {
        val offline = graph.offline
        if (startedAgain) {
            graph.loadMapSources()
            offline.resumeInterrupted()
        }
        var shown: Pair<OfflineRegion, Int>? = null
        var lastId: String? = null
        try {
            while (true) {
                val regions = offline.regions
                val current = current(regions) ?: break
                lastId = current.id
                val look = current to queuedBehind(regions, current)
                if (look != shown) {
                    notifications.notify(ONGOING_ID, ongoing(look.first, look.second))
                    shown = look
                }
                keepAwake(current.state == OfflineState.Downloading)
                delay(UPDATE_EVERY_MILLIS)
            }
        } finally {
            keepAwake(false)
        }
        val outcome = lastId?.let { id -> offline.regions.firstOrNull { it.id == id } }
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (outcome != null && !appInFront()) outcomeOf(outcome)?.let { notifications.notify(OUTCOME_NOTIFICATION_ID, it) }
        stopSelf(lastStartId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        attending?.cancel()
        keepAwake(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (!appInFront()) {
            appGraphFor(this).offline.leftUnattended()
            notifications.notify(
                OUTCOME_NOTIFICATION_ID,
                finished(
                    "The download is on hold",
                    "Android limits how long an app may download out of sight. Open Appian Way to continue.",
                ),
            )
        }
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        keepAwake(false)
        super.onDestroy()
    }

    private fun current(regions: List<OfflineRegion>): OfflineRegion? =
        regions.firstOrNull { it.state == OfflineState.Downloading || it.state == OfflineState.Waiting }
            ?: regions.firstOrNull { it.state == OfflineState.Queued }

    private fun queuedBehind(regions: List<OfflineRegion>, current: OfflineRegion?): Int =
        regions.count { it.state == OfflineState.Queued && it.id != current?.id }

    private fun ongoing(region: OfflineRegion?, queued: Int): Notification {
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(openApp())
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (region == null) {
            return builder.setContentTitle("Downloading base map").setProgress(0, 0, true).build()
        }
        val name = "“${region.name}”"
        val more = if (queued > 0) " - $queued more to come" else ""
        when (region.state) {
            OfflineState.Waiting -> builder
                .setContentTitle("Waiting for the map server…")
                .setContentText("$name - ${tilesOf(region)}$more")
                .setProgress(0, 0, true)
            OfflineState.Queued -> builder
                .setContentTitle("Getting ready to download $name")
                .setContentText("${formatCount(region.tileCount)} tiles$more")
                .setProgress(0, 0, true)
            else -> builder
                .setContentTitle("Downloading $name")
                .setContentText("${tilesOf(region)} - ${formatBytes(region.bytes)}$more")
                .setProgress(PROGRESS_STEPS, (region.progress * PROGRESS_STEPS).toInt(), false)
        }
        val pause = PendingIntent.getService(
            this,
            region.id.hashCode(),
            Intent(this, OfflineDownloadService::class.java).setAction(ACTION_PAUSE).putExtra(EXTRA_REGION, region.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return builder.addAction(Notification.Action.Builder(null, "Pause", pause).build()).build()
    }

    private fun outcomeOf(region: OfflineRegion): Notification? {
        val name = "“${region.name}”"
        return when (region.state) {
            OfflineState.Complete -> finished("$name is ready to use offline", statusOf(region).text)
            OfflineState.Failed -> finished("The download of $name stopped", region.problem ?: "Open Appian Way to see more.")
            else -> null // paused by the user or deleted
        }
    }

    private fun finished(title: String, text: String): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()

    private fun openApp(): PendingIntent? {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun ensureChannel() {
        if (notifications.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "Offline base map downloads", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Progress of a download."
        notifications.createNotificationChannel(channel)
    }

    private fun appInFront(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun keepAwake(awake: Boolean) {
        if (awake) {
            val lock = wakeLock ?: getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "appianway:offline-download")
                .also {
                    it.setReferenceCounted(false)
                    wakeLock = it
                }
            lock.acquire(AWAKE_FOR_MILLIS)
        } else {
            wakeLock?.takeIf { it.isHeld }?.release()
        }
    }

    private companion object {
        const val CHANNEL_ID = "offline_downloads"
        const val ONGOING_ID = 1
        const val ACTION_PAUSE = "com.annie.appianway.action.PAUSE_DOWNLOAD"
        const val EXTRA_REGION = "region"
        const val UPDATE_EVERY_MILLIS = 1_000L
        const val AWAKE_FOR_MILLIS = 30_000L
        const val PROGRESS_STEPS = 1_000
    }
}

@Composable
actual fun rememberNotificationPermissionRequest(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return remember(context, launcher) {
        {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
