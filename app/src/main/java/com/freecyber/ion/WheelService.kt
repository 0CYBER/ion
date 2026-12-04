package com.freecyber.ion

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/** Keeps the process (and so the BLE session) alive while the screen is off, and owns the live notification.
 * It never talks to the wheel itself: actions are forwarded to the shared [IonGraph]. */
class WheelService : Service() {
    companion object {
        const val ACTION_START = "com.freecyber.ion.action.START"
        const val ACTION_CONNECT = "com.freecyber.ion.action.CONNECT"
        const val ACTION_DISCONNECT = "com.freecyber.ion.action.DISCONNECT"
        const val ACTION_TOGGLE_LIGHT = "com.freecyber.ion.action.TOGGLE_LIGHT"
        const val ACTION_TOGGLE_HIGH_BEAM = "com.freecyber.ion.action.TOGGLE_HIGH_BEAM"
        const val ACTION_DISMISS_LIVE = "com.freecyber.ion.action.DISMISS_LIVE"
        /** Minimum spacing of live-card refreshes; Android throttles faster updates anyway. */
        const val UPDATE_INTERVAL_MS = 1_000L
        /** Grace period before the service stops once the link is idle, so a quick reconnect keeps the card. */
        const val IDLE_STOP_MS = 4_000L
        /** Each renewal extends the lock this far; if the app dies the lock expires on its own. */
        const val WAKE_LOCK_MS = 120_000L
        @Volatile var running = false; private set

        fun ensureRunning(context: Context) {
            if (!running && context.ionGraph.companionWheel.usesForegroundService()) start(context, ACTION_START)
        }
        fun start(context: Context, action: String) {
            try { ContextCompat.startForegroundService(context, Intent(context, WheelService::class.java).setAction(action)) }
            catch (_: Exception) { /* background start not allowed: the UI path will start us next time */ }
        }

        fun dispatch(graph: IonGraph, action: String?) {
            when (action) {
                ACTION_DISCONNECT -> graph.monitor.userDisconnect()
                ACTION_CONNECT -> graph.saved.value?.let { if (graph.ble.hasPermissions()) graph.monitor.userConnect(it) }
                ACTION_TOGGLE_LIGHT, ACTION_TOGGLE_HIGH_BEAM -> graph.ble.state.value
                    .takeIf { it.verifiedV12 && it.phase == Phase.CONNECTED }?.telemetry?.let { t ->
                        val low = if (action == ACTION_TOGGLE_LIGHT) !t.lowBeam else t.lowBeam
                        val high = if (action == ACTION_TOGGLE_HIGH_BEAM) !t.highBeam else t.highBeam
                        graph.ble.apply(V12Protocol.Write(V12Protocol.Control.LIGHTS, if (low) 1 else 0, if (high) 1 else 0))
                    }
            }
        }
    }

    private var observer: Job? = null
    private var idleStop: Job? = null
    private var foregroundId: Int? = null
    private val liveCardSession by lazy { LiveCardSession(this) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); running = true }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISMISS_LIVE) {
            // A late PendingIntent must neither revive an ended session nor hide a new one.
            if (observer == null) { stopSelf(startId); return START_NOT_STICKY }
            if (!liveCardSession.dismiss(intent)) return START_NOT_STICKY
        }
        val graph = ionGraph
        if (!graph.companionWheel.usesForegroundService()) {
            dispatch(graph, intent?.action)
            shutdown()
            return START_NOT_STICKY
        }
        if (!promote(graph)) { stopSelf(); return START_NOT_STICKY }
        dispatch(graph, intent?.action)
        if (observer == null) observer = graph.scope.launch { observe(graph) }
        return START_NOT_STICKY
    }

    private fun notificationId(graph: IonGraph, background: BackgroundConfig) =
        if (graph.companionWheel.showsLiveCard(background)) IonNotifications.LIVE_ID else IonNotifications.GPS_ID

    private fun promote(graph: IonGraph): Boolean {
        val background = graph.prefs.background.value
        val id = notificationId(graph, background)
        val notification = if (id == IonNotifications.LIVE_ID) {
            liveCardSession.build(graph.ble.state.value, graph.trips.stats.value,
                graph.monitor.reconnecting.value, graph.monitor.attempt.value, background.liveCard)
        } else {
            IonNotifications.gpsRecording(this, graph.track.status.value)
        }
        val connectedDevice = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        // Request the location type while waiting for GPS too. Upgrading can require a resumed Activity.
        val location = Build.VERSION.SDK_INT >= 29 && graph.track.listening
        val type = connectedDevice or (if (location) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        try {
            ServiceCompat.startForeground(this, id, notification, type)
        } catch (_: SecurityException) {
            if (!location || id == IonNotifications.GPS_ID) return false
            try {
                ServiceCompat.startForeground(this, id, notification, connectedDevice)
            } catch (_: Exception) {
                return false
            }
        } catch (_: Exception) {
            return false
        }
        NotificationManagerCompat.from(this).cancel(if (id == IonNotifications.LIVE_ID) IonNotifications.GPS_ID else IonNotifications.LIVE_ID)
        foregroundId = id
        return true
    }

    private fun linkActive(state: WheelState, reconnecting: Boolean): Boolean =
        reconnecting || state.phase !in listOf(Phase.OFFLINE, Phase.ERROR, Phase.SCANNING)

    private suspend fun observe(graph: IonGraph) {
        var lastGpsStatus: GpsStatus? = null
        val retries = combine(graph.monitor.reconnecting, graph.monitor.attempt, ::Retry)
        val snapshots = combine(graph.ble.state, graph.trips.stats, retries, graph.prefs.background, graph.track.status, ::Snapshot)
        snapshots.conflate().collect { snap ->
            val background = snap.background
            if (!graph.companionWheel.usesForegroundService(background)) {
                shutdown()
                return@collect
            }
            if (linkActive(snap.state, snap.retry.active)) {
                idleStop?.cancel()
                idleStop = null
            } else if (idleStop == null) {
                idleStop = graph.scope.launch {
                    delay(IDLE_STOP_MS)
                    idleStop = null
                    if (!linkActive(graph.ble.state.value, graph.monitor.reconnecting.value)) shutdown()
                }
            }
            val id = notificationId(graph, background)
            if (foregroundId != id) {
                lastGpsStatus = null
                if (!promote(graph)) shutdown()
            } else if (id == IonNotifications.LIVE_ID) {
                refresh(snap)
            } else if (snap.gps != lastGpsStatus && IonNotifications.canPost(this)) {
                try {
                    NotificationManagerCompat.from(this).notify(id, IonNotifications.gpsRecording(this, snap.gps))
                    lastGpsStatus = snap.gps
                } catch (_: SecurityException) { }
            }
            delay(UPDATE_INTERVAL_MS)
        }
    }

    private fun refresh(snap: Snapshot) {
        if (!IonNotifications.canPostLive(this)) return
        // ColorOS reopens a user-hidden capsule on every notify(), even with silent/onlyAlertOnce.
        // Leave the existing capsule intact so its native reveal gesture still works.
        if (liveCardSession.shouldDeferUpdate(snap.state, snap.background.liveCard)) return
        val n = liveCardSession.build(snap.state, snap.trip, snap.retry.active, snap.retry.attempt, snap.background.liveCard)
        try { NotificationManagerCompat.from(this).notify(IonNotifications.LIVE_ID, n) } catch (_: SecurityException) { }
    }


    private fun shutdown() {
        observer?.cancel(); observer = null
        idleStop?.cancel(); idleStop = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        observer?.cancel(); observer = null
        idleStop?.cancel(); idleStop = null
        running = false
        super.onDestroy()
    }

    /** The app was swiped from recents: honour the keep-alive choice instead of dying with the task. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!ionGraph.prefs.background.value.keepAlive) { ionGraph.monitor.userDisconnect(); shutdown() }
        super.onTaskRemoved(rootIntent)
    }

    private data class Retry(val active: Boolean, val attempt: Int)
    private data class Snapshot(val state: WheelState, val trip: TripStats, val retry: Retry, val background: BackgroundConfig, val gps: GpsStatus)
}
