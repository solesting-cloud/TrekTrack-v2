package com.trektrack.gps

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.*
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*
import java.util.Locale
import kotlin.math.*

class LocationTrackingService : Service(), SensorEventListener, TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "trektrack_gps_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "ACTION_START"
        const val ACTION_PAUSE = "ACTION_PAUSE"
        const val ACTION_RESUME = "ACTION_RESUME"
        const val ACTION_STOP = "ACTION_STOP"
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private var wakeLock: PowerManager.WakeLock? = null

    private lateinit var sensorManager: SensorManager
    private var stepSensor: Sensor? = null
    private var initialHardwareSteps: Int? = null
    private var accumulatedSessionSteps: Int = 0
    private var lastRawSensorSteps: Int = 0

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var lastAnnouncedKm = 0

    private val timerHandler = Handler(Looper.getMainLooper())
    private var isRunning = false
    private var isPaused = false

    private var lastValidLocation: Location? = null
    private val altBuffer = ArrayDeque<Double>()
    private var lastAnchorAlt: Double? = null
    private var distSinceAnchor: Double = 0.0

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isRunning && !isPaused) {
                TrackingRepository.updateStats { current ->
                    current.copy(elapsedSeconds = current.elapsedSeconds + 1)
                }
                updateNotification()
            }
            timerHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        stepSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        tts = TextToSpeech(this, this)
        createNotificationChannel()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                if (!isRunning || isPaused) return
                for (location in result.locations) {
                    processNewLocation(location)
                }
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale.ITALIAN)
            ttsReady = (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startTracking()
            ACTION_PAUSE -> pauseTracking()
            ACTION_RESUME -> resumeTracking()
            ACTION_STOP -> stopTracking()
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startTracking() {
        if (isRunning) return
        isRunning = true
        isPaused = false
        lastAnnouncedKm = 0
        initialHardwareSteps = null
        accumulatedSessionSteps = 0

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "TrekTrack::GpsBackgroundWakeLock"
        ).apply {
            acquire(12 * 60 * 60 * 1000L)
        }

        stepSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }

        startForeground(NOTIFICATION_ID, buildNotification("Acquisizione satelliti GPS..."))

        TrackingRepository.updateStats {
            it.copy(isTracking = true, isPaused = false)
        }

        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000L)
            .setMinUpdateIntervalMillis(2000L)
            .setMinUpdateDistanceMeters(2.0f)
            .build()

        fusedLocationClient.requestLocationUpdates(
            locationRequest,
            locationCallback,
            Looper.getMainLooper()
        )

        timerHandler.postDelayed(timerRunnable, 1000L)
    }

    private fun pauseTracking() {
        isPaused = true
        lastValidLocation = null
        accumulatedSessionSteps += lastRawSensorSteps
        lastRawSensorSteps = 0
        initialHardwareSteps = null
        TrackingRepository.updateStats { it.copy(isPaused = true) }
        updateNotification()
    }

    private fun resumeTracking() {
        isPaused = false
        TrackingRepository.updateStats { it.copy(isPaused = false) }
        updateNotification()
    }

    private fun stopTracking() {
        isRunning = false
        isPaused = false
        timerHandler.removeCallbacks(timerRunnable)
        fusedLocationClient.removeLocationUpdates(locationCallback)
        sensorManager.unregisterListener(this)

        wakeLock?.let {
            if (it.isHeld) it.release()
        }
        wakeLock = null

        lastValidLocation = null
        altBuffer.clear()
        lastAnchorAlt = null
        distSinceAnchor = 0.0

        TrackingRepository.resetSession()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (!isRunning || isPaused || event == null) return
        if (event.sensor.type == Sensor.TYPE_STEP_COUNTER) {
            val totalBootSteps = event.values[0].toInt()
            if (initialHardwareSteps == null) {
                initialHardwareSteps = totalBootSteps
            }
            val delta = totalBootSteps - (initialHardwareSteps ?: totalBootSteps)
            if (delta >= 0) {
                lastRawSensorSteps = delta
                val totalStepsNow = accumulatedSessionSteps + lastRawSensorSteps
                TrackingRepository.updateStats { it.copy(stepsCount = totalStepsNow) }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun processNewLocation(loc: Location) {
        val acc = if (loc.hasAccuracy()) loc.accuracy else 999f
        TrackingRepository.updateStats { it.copy(accuracyMeters = acc) }

        if (acc > 25.0f) return

        val prev = lastValidLocation
        var addedDist = 0.0
        if (prev != null) {
            val d = haversineMeters(prev.latitude, prev.longitude, loc.latitude, loc.longitude)
            if (d >= 3.0 && d < 100.0) {
                addedDist = d
                lastValidLocation = loc
                TrackingRepository.addTrackPoint(
                    loc.latitude,
                    loc.longitude,
                    if (loc.hasAltitude()) loc.altitude else null
                )
            }
        } else {
            lastValidLocation = loc
            TrackingRepository.addTrackPoint(
                loc.latitude,
                loc.longitude,
                if (loc.hasAltitude()) loc.altitude else null
            )
        }

        distSinceAnchor += addedDist

        var addedGain = 0.0
        var addedLoss = 0.0
        var currentSmoothAlt: Double? = null
        var slopePct = TrackingRepository.stats.value.currentSlopePercent

        if (loc.hasAltitude()) {
            altBuffer.addLast(loc.altitude)
            if (altBuffer.size > 5) altBuffer.removeFirst()

            val smoothAlt = altBuffer.average()
            currentSmoothAlt = smoothAlt

            val anchor = lastAnchorAlt
            if (anchor == null) {
                lastAnchorAlt = smoothAlt
            } else {
                val diff = smoothAlt - anchor
                if (diff >= 2.5) {
                    addedGain = diff
                    if (distSinceAnchor > 10.0) {
                        slopePct = ((diff / distSinceAnchor) * 100.0).coerceIn(-45.0, 45.0)
                    }
                    lastAnchorAlt = smoothAlt
                    distSinceAnchor = 0.0
                } else if (diff <= -2.5) {
                    addedLoss = abs(diff)
                    if (distSinceAnchor > 10.0) {
                        slopePct = ((diff / distSinceAnchor) * 100.0).coerceIn(-45.0, 45.0)
                    }
                    lastAnchorAlt = smoothAlt
                    distSinceAnchor = 0.0
                } else if (distSinceAnchor > 40.0) {
                    slopePct = 0.0
                }
            }
        }

        TrackingRepository.updateStats { current ->
            current.copy(
                distanceMeters = current.distanceMeters + addedDist,
                elevationGain = current.elevationGain + addedGain,
                elevationLoss = current.elevationLoss + addedLoss,
                currentAltitude = currentSmoothAlt ?: current.currentAltitude,
                currentSlopePercent = slopePct
            )
        }

        checkKilometerMilestone()
    }

    private fun checkKilometerMilestone() {
        val st = TrackingRepository.stats.value
        val completedKm = (st.distanceMeters / 1000.0).toInt()
        if (completedKm > lastAnnouncedKm && completedKm >= 1) {
            lastAnnouncedKm = completedKm
            triggerMilestoneFeedback(completedKm, st)
        }
    }

    private fun triggerMilestoneFeedback(km: Int, st: TrekStats) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 250, 150, 250), -1))
        } catch (_: Exception) {}

        if (TrackingRepository.voiceAlertsEnabled && ttsReady) {
            val mins = (st.elapsedSeconds / 60).toInt()
            val msg = "Chilometro $km completato in $mins minuti. Dislivello positivo ${st.elevationGain.toInt()} metri. Calorie ${st.caloriesP1}."
            tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "km_$km")
        }
    }

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Tracciamento GPS Attivo",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantiene attivo GPS e contapassi a schermo spento"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TrekTrack GPS in corso")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification() {
        val st = TrackingRepository.stats.value
        val km = String.format("%.2f", st.distanceMeters / 1000.0)
        val status = if (st.isPaused) "[PAUSA] " else ""
        val calPart = if (TrackingRepository.isCoupleMode) {
            "${st.caloriesP1}/${st.caloriesP2} kcal"
        } else {
            "${st.caloriesP1} kcal"
        }
        val text = "${status}$km km | D+ ${st.elevationGain.toInt()}m | ${st.stepsCount} passi | $calPart"
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
