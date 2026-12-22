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
        private const val EXTRA_SPEED_KMH = "speed_kmh"
        private const val CHANNEL_ID = "spoofing"
        private const val NOTIFICATION_ID = 1
        private const val TICK_MS = 1000L
        private const val ALTITUDE_M = 1200.0 // roughly central Tehran
        private const val DEFAULT_SPEED_KMH = 40.0 // when there are no travel times and no speed typed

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

        /** [speedKmh] null means: move at Neshan's live-traffic speeds. */
        fun start(context: Context, from: Place, to: Place, speedKmh: Double?) {
            val intent = Intent(context, SpoofService::class.java)
            putPlace(intent, "from", from)
            putPlace(intent, "to", to)
            if (speedKmh != null) intent.putExtra(EXTRA_SPEED_KMH, speedKmh)
            context.startForegroundService(intent)
        }

        private fun putPlace(intent: Intent, key: String, place: Place) {
            intent.putExtra("${key}_name", place.name)
                .putExtra("${key}_lat", place.location.lat)
                .putExtra("${key}_lng", place.location.lng)
        }

        private fun getPlace(intent: Intent?, key: String): Place? {
            if (intent == null || !intent.hasExtra("${key}_lat")) return null
            val name = intent.getStringExtra("${key}_name") ?: return null
            return Place(name, LatLng(intent.getDoubleExtra("${key}_lat", 0.0), intent.getDoubleExtra("${key}_lng", 0.0)))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SpoofService::class.java))
        }
    }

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
    private var fixedSpeedMps: Double? = null // null: follow the route's travel times
    private var startedAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            val route = route ?: return
            val elapsed = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
            val fixed = fixedSpeedMps
            val now = if (fixed != null) Progress(fixed * elapsed, fixed) else route.progressAt(elapsed)
            val arrived = now.meters >= route.lengthMeters
            pushLocation(route.positionAt(now.meters), if (arrived) 0f else now.speedMps.toFloat())

            val progress = if (arrived) {
                "Arrived at ${destination?.name}. Holding position."
            } else {
                val secondsLeft = if (fixed != null) (route.lengthMeters - now.meters) / fixed
                else route.durationSeconds - elapsed
                "%.1f / %.1f km · %.0f km/h · %d min left".format(
                    now.meters / 1000, route.lengthMeters / 1000, now.speedMps * 3.6,
                    Math.ceil(secondsLeft / 60).toInt(),
                )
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

        val from = getPlace(intent, "from")
        val to = getPlace(intent, "to")
        val speedKmh = intent?.takeIf { it.hasExtra(EXTRA_SPEED_KMH) }?.getDoubleExtra(EXTRA_SPEED_KMH, 0.0)
        if (from == null || to == null || (speedKmh != null && speedKmh <= 0)) {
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
        val apiKey = Prefs(this).neshanApiKey
        publish("${from.name} → ${to.name}\nGetting the route…", true)
        network.execute {
            val (found, source) = findRoute(from, to, apiKey)
            handler.post {
                if (id != tripId) return@post // stopped or restarted meanwhile
                val (speed, speedNote) = when {
                    speedKmh != null -> speedKmh / 3.6 to "%.0f km/h (your speed)".format(speedKmh)
                    found.hasTravelTimes -> null to "Neshan's live-traffic speeds"
                    else -> DEFAULT_SPEED_KMH / 3.6 to "%.0f km/h (no travel times)".format(DEFAULT_SPEED_KMH)
                }
                route = found
                destination = to
                tripLabel = "${from.name} → ${to.name}"
                routeNote = "$source\n$speedNote"
                fixedSpeedMps = speed
                startedAt = SystemClock.elapsedRealtime()
                tick.run()
            }
        }
        return START_NOT_STICKY
    }

    /** Runs on the network thread. Falls back to a straight line, with the reason as the note. */
    private fun findRoute(from: Place, to: Place, apiKey: String): Pair<Route, String> {
        if (apiKey.isBlank()) return StraightLineRoutes.route(from, to) to "Straight line (no Neshan API key set)"
        return try {
            NeshanRoutes(apiKey).route(from, to) to "Road route from Neshan"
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
