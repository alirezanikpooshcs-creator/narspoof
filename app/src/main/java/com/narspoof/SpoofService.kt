package com.narspoof

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors

/**
 * Foreground service that moves the device's reported location along a route at a fixed speed.
 * It feeds the GPS and network providers (and "fused" on Android 12+) once a second, and keeps
 * reporting the destination after arrival until stopped, so the location does not jump back.
 */
class SpoofService : Service() {

    companion object {
        private const val TAG = "SpoofService"
        private const val EXTRA_FROM = "from"
        private const val EXTRA_TO = "to"
        private const val EXTRA_SPEED_KMH = "speed_kmh"
        private const val CHANNEL_ID = "spoofing"
        private const val NOTIFICATION_ID = 1
        private const val TICK_MS = 1000L
        private const val ALTITUDE_M = 1200.0 // roughly central Tehran

        /** What the screen shows. Read and written on the main thread only. */
        var status = "Idle. Pick two places and press Start."
            private set
        var running = false
            private set
        var listener: (() -> Unit)? = null

        private fun publish(text: String, isRunning: Boolean) {
            status = text
            running = isRunning
            listener?.invoke()
        }

        fun start(context: Context, from: Place, to: Place, speedKmh: Double) {
            val intent = Intent(context, SpoofService::class.java)
                .putExtra(EXTRA_FROM, from.id)
                .putExtra(EXTRA_TO, to.id)
                .putExtra(EXTRA_SPEED_KMH, speedKmh)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SpoofService::class.java))
        }
    }

    // Road routes need a Neshan API key (see README); without one, trips go in a straight line.
    private val roadRoutes: RouteProvider? =
        BuildConfig.NESHAN_API_KEY.takeIf { it.isNotBlank() }?.let { NeshanRoutes(it) }
    private val network = Executors.newSingleThreadExecutor()
    private var tripId = 0 // bumped on every start/stop so a late route reply is ignored

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var locationManager: LocationManager
    private lateinit var notificationManager: NotificationManager

    private val providers = buildList {
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
    }

    private var route: Route? = null
    private var destination: Place? = null
    private var tripLabel = ""
    private var routeNote = ""
    private var speedMps = 0.0
    private var startedAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            val route = route ?: return
            val travelled = speedMps * (SystemClock.elapsedRealtime() - startedAt) / 1000.0
            val arrived = travelled >= route.lengthMeters
            pushLocation(route.positionAt(travelled), if (arrived) 0f else speedMps.toFloat())

            val progress = if (arrived) {
                "Arrived at ${destination?.name}. Holding position."
            } else {
                "%.1f / %.1f km".format(travelled / 1000, route.lengthMeters / 1000)
            }
            publish("$tripLabel\n$routeNote\n$progress", true)
            notificationManager.notify(NOTIFICATION_ID, buildNotification("$progress · $tripLabel"))
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(LocationManager::class.java)
        notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Location spoofing", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must happen promptly after startForegroundService(), even if we stop right away.
        val notification = buildNotification("Starting…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val from = TEHRAN_PLACES.find { it.id == intent?.getStringExtra(EXTRA_FROM) }
        val to = TEHRAN_PLACES.find { it.id == intent?.getStringExtra(EXTRA_TO) }
        val speedKmh = intent?.getDoubleExtra(EXTRA_SPEED_KMH, 0.0) ?: 0.0
        if (from == null || to == null || speedKmh <= 0) {
            publish("Missing trip details.", false)
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            installTestProviders()
        } catch (e: SecurityException) {
            Log.w(TAG, "Mock location not allowed", e)
            publish("Not allowed to mock location. Select NarSpoof as the mock location app in Developer options.", false)
            stopSelf()
            return START_NOT_STICKY
        }

        handler.removeCallbacks(tick)
        route = null
        val id = ++tripId
        publish("${from.name} → ${to.name}\nGetting the route…", true)
        network.execute {
            val (found, note) = findRoute(from, to)
            handler.post {
                if (id != tripId) return@post // stopped or restarted meanwhile
                route = found
                destination = to
                tripLabel = "${from.name} → ${to.name}"
                routeNote = note
                speedMps = speedKmh / 3.6
                startedAt = SystemClock.elapsedRealtime()
                tick.run()
            }
        }
        return START_NOT_STICKY
    }

    /** Runs on the network thread. Falls back to a straight line, with the reason as the note. */
    private fun findRoute(from: Place, to: Place): Pair<Route, String> {
        val roads = roadRoutes
            ?: return StraightLineRoutes.route(from, to) to "Straight line (no Neshan API key set)"
        return try {
            roads.route(from, to) to "Road route from Neshan"
        } catch (e: Exception) {
            Log.w(TAG, "Neshan route failed", e)
            StraightLineRoutes.route(from, to) to "Straight line (Neshan failed: ${e.message ?: e.javaClass.simpleName})"
        }
    }

    override fun onDestroy() {
        tripId++
        network.shutdownNow()
        handler.removeCallbacks(tick)
        removeTestProviders()
        // Keep an error message on screen; otherwise report the stop.
        if (running) publish("Stopped.", false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Throws SecurityException if this app is not the selected mock location app. */
    private fun installTestProviders() {
        for (provider in providers) {
            runCatching { locationManager.removeTestProvider(provider) }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val properties = ProviderProperties.Builder()
                        .setHasAltitudeSupport(true)
                        .setHasSpeedSupport(true)
                        .setHasBearingSupport(true)
                        .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                        .setAccuracy(ProviderProperties.ACCURACY_FINE)
                        .build()
                    locationManager.addTestProvider(provider, properties)
                } else {
                    @Suppress("DEPRECATION")
                    locationManager.addTestProvider(
                        provider, false, false, false, false, true, true, true,
                        Criteria.POWER_LOW, Criteria.ACCURACY_FINE,
                    )
                }
                locationManager.setTestProviderEnabled(provider, true)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Could not add test provider $provider", e)
            }
        }
    }

    private fun removeTestProviders() {
        for (provider in providers) {
            runCatching { locationManager.setTestProviderEnabled(provider, false) }
            runCatching { locationManager.removeTestProvider(provider) }
        }
    }

    private fun pushLocation(point: RoutePoint, speed: Float) {
        for (provider in providers) {
            val location = Location(provider).apply {
                latitude = point.position.lat
                longitude = point.position.lng
                altitude = ALTITUDE_M
                bearing = point.bearingDegrees
                this.speed = speed
                accuracy = 3f
                verticalAccuracyMeters = 5f
                bearingAccuracyDegrees = 5f
                speedAccuracyMetersPerSecond = 0.5f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            try {
                locationManager.setTestProviderLocation(provider, location)
            } catch (e: Exception) {
                Log.w(TAG, "Could not set location on $provider", e)
            }
        }
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }
}
