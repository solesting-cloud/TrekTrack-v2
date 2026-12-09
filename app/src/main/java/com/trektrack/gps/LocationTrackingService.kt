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
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.*
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*
import java.util.Locale

class LocationTrackingService : Service(), SensorEventListener, TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "trektrack_gps_channel"
        const val NOTIF_ID = 1001
        const val ACTION_START = "ACTION_START"
        const val ACTION_PAUSE = "ACTION_PAUSE"
        const val ACTION_RESUME = "ACTION_RESUME"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_ACK_SAFETY = "ACTION_ACK_SAFETY"
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private var sensorManager: SensorManager? = null
    private var stepSensor: Sensor? = null
    private var pressureSensor: Sensor? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var isTracking = false
    private var isPaused = false
    private var isAutoPaused = false

    private var totalDistanceM = 0.0
    private var elevGainM = 0.0
    private var elevLossM = 0.0
    private var currentAlt: Double? = null
    private var lastAccuracy: Float? = null
    private var slopePct = 0.0
    private var instantSpeedKmh = 0.0
    private var vamMetersPerHour = 0.0

    private var startLat: Double? = null
    private var startLon: Double? = null
    private var currentLat: Double? = null
    private var currentLon: Double? = null

    private var lastValidLocation: Location? = null
    private var lastElevationAnchor: Double? = null
    private var lastMovementTimestampMs = 0L
    private var lastVoiceKmAnnounced = 0
    private var lastVoiceTimeAnnouncedSec = 0L

    // Variabili avvisi vocali Coach live
    private var coachWarmupDoneAnnounced = false
    private var coachHalfwayAnnounced = false
    private var coachCooldownAnnounced = false
    private var lastCoachPaceCheckSec = 0L

    private data class SpeedSample(val timeMs: Long, val distM: Double, val gainM: Double)
    private val recentSamples = ArrayDeque<SpeedSample>()

    private var baroBasePressureHpa: Float? = null
    private var baroDeltaMeters: Double? = null

    private var elapsedSeconds = 0L
    private var movingSeconds = 0L
    private var motionlessSeconds = 0L
    private var safetyAlertTriggered = false

    private var initialStepCounter: Int? = null
    private var currentSteps = 0

    private val timerHandler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking && !isPaused) {
                elapsedSeconds++
                val now = System.currentTimeMillis()
                val idleMs = if (lastMovementTimestampMs > 0L) now - lastMovementTimestampMs else 0L

                // Auto-pausa attiva fin da subito dopo 8 secondi di sosta reale
                if (TrackingRepository.autoPauseEnabled && idleMs >= 8_000L) {
                    isAutoPaused = true
                    instantSpeedKmh = 0.0
                    vamMetersPerHour = 0.0
                } else {
                    isAutoPaused = false
                    movingSeconds++
                    checkCoachLiveCues()
                }

                if (TrackingRepository.safetyAlertEnabled && totalDistanceM > 30.0 && idleMs > 15_000L) {
                    motionlessSeconds++
                    if (motionlessSeconds >= 900L && !safetyAlertTriggered) {
                        safetyAlertTriggered = true
                        playAlarmTone()
                    }
                } else {
                    motionlessSeconds = 0L
                }

                val vMode = TrackingRepository.voiceIntervalMode
                if (TrackingRepository.voiceAlertsEnabled && (vMode == 1 || vMode == 2)) {
                    val intervalSec = if (vMode == 1) 900L else 1800L
                    if (movingSeconds > 0 && movingSeconds - lastVoiceTimeAnnouncedSec >= intervalSec) {
                        lastVoiceTimeAnnouncedSec = movingSeconds
                        announceVoiceSummary()
                    }
                }

                publishStats()
                updateNotification()
            }
            timerHandler.postDelayed(this, 1000L)
        }
    }

    private fun checkCoachLiveCues() {
        val sess = TrackingRepository.activeCoachSession ?: return
        if (!TrackingRepository.voiceAlertsEnabled || !ttsReady) return

        val targetSec = sess.targetMinutes * 60L
        val coolStartSec = (targetSec - 480L).coerceAtLeast(targetSec / 2)

        // 1. Fine Riscaldamento (10 minuti)
        if (!coachWarmupDoneAnnounced && movingSeconds >= 600L && targetSec > 900L) {
            coachWarmupDoneAnnounced = true
            speakCoachCue("Riscaldamento completato. Inizia la fase centrale: mantieni il ritmo target di ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari.")
            return
        }

        // 2. Giro di Boa (Metà obiettivo tempo)
        if (!coachHalfwayAnnounced && movingSeconds >= targetSec / 2) {
            coachHalfwayAnnounced = true
            speakCoachCue("Sei a metà seduta, giro di boa! Hai completato ${movingSeconds / 60} minuti su ${sess.targetMinutes}.")
            return
        }

        // 3. Inizio Defaticamento
        if (!coachCooldownAnnounced && movingSeconds >= coolStartSec && targetSec >= 1800L) {
            coachCooldownAnnounced = true
            speakCoachCue("Ultime fasi della seduta: inizia il defaticamento riducendo gradualmente il passo.")
            return
        }

        // 4. Controllo Ritmo Live ogni 4 minuti (240 secondi) nella fase centrale
        if (movingSeconds > 660L && movingSeconds < coolStartSec && movingSeconds - lastCoachPaceCheckSec >= 240L) {
            lastCoachPaceCheckSec = movingSeconds
            if (instantSpeedKmh > 1.5 && instantSpeedKmh < sess.targetSpeedKmh - 0.6) {
                speakCoachCue("Coach: passo attuale ${String.format(Locale.ITALY, "%.1f", instantSpeedKmh)} chilometri orari. Accelera leggermente per restare nella zona target.")
            } else if (instantSpeedKmh > sess.targetSpeedKmh + 0.9 && TrackingRepository.coachGoalIndex == 0) {
                speakCoachCue("Coach: ritmo molto elevato. Rallenta leggermente per restare nella zona brucia grassi.")
            }
        }
    }

    private fun speakCoachCue(text: String) {
        vibratePhone()
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "coach_cue")
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        stepSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        pressureSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE)
        tts = TextToSpeech(this, this)

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                if (!isTracking || isPaused) return
                for (loc in result.locations) {
                    processNewLocation(loc)
                }
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.ITALIAN
            ttsReady = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession()
            ACTION_PAUSE -> {
                isPaused = true
                instantSpeedKmh = 0.0
                vamMetersPerHour = 0.0
                publishStats()
                updateNotification()
            }
            ACTION_RESUME -> {
                isPaused = false
                lastMovementTimestampMs = System.currentTimeMillis()
                motionlessSeconds = 0L
                safetyAlertTriggered = false
                publishStats()
                updateNotification()
            }
            ACTION_ACK_SAFETY -> {
                motionlessSeconds = 0L
                safetyAlertTriggered = false
                lastMovementTimestampMs = System.currentTimeMillis()
                publishStats()
            }
            ACTION_STOP -> stopSession()
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startSession() {
        if (isTracking) return
        TrackingRepository.clearTrackData()

        isTracking = true
        isPaused = false
        isAutoPaused = false
        totalDistanceM = 0.0
        elevGainM = 0.0
        elevLossM = 0.0
        currentAlt = null
        lastAccuracy = null
        slopePct = 0.0
        instantSpeedKmh = 0.0
        vamMetersPerHour = 0.0
        startLat = null
        startLon = null
        currentLat = null
        currentLon = null
        lastValidLocation = null
        lastElevationAnchor = null
        lastMovementTimestampMs = System.currentTimeMillis() - 8_000L
        lastVoiceKmAnnounced = 0
        lastVoiceTimeAnnouncedSec = 0L
        coachWarmupDoneAnnounced = false
        coachHalfwayAnnounced = false
        coachCooldownAnnounced = false
        lastCoachPaceCheckSec = 0L
        recentSamples.clear()
        baroBasePressureHpa = null
        baroDeltaMeters = null
        elapsedSeconds = 0L
        movingSeconds = 0L
        motionlessSeconds = 0L
        safetyAlertTriggered = false
        initialStepCounter = null
        currentSteps = 0

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TrekTrack::GpsWakeLock").apply {
            acquire(12 * 60 * 60 * 1000L)
        }

        startForeground(NOTIF_ID, buildNotification("Avvio acquisizione GPS..."))

        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2500L)
            .setMinUpdateIntervalMillis(1500L)
            .setMinUpdateDistanceMeters(1.5f)
            .build()
        fusedLocationClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())

        stepSensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        pressureSensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }

        timerHandler.removeCallbacks(timerRunnable)
        timerHandler.postDelayed(timerRunnable, 1000L)
        publishStats()
    }

    private fun stopSession() {
        isTracking = false
        isPaused = false
        isAutoPaused = false
        timerHandler.removeCallbacks(timerRunnable)
        fusedLocationClient.removeLocationUpdates(locationCallback)
        sensorManager?.unregisterListener(this)
        if (wakeLock?.isHeld == true) wakeLock?.release()

        TrackingRepository.updateStats(LiveStats())
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun processNewLocation(loc: Location) {
        if (loc.hasAccuracy() && loc.accuracy > 28f) return
        lastAccuracy = if (loc.hasAccuracy()) loc.accuracy else null

        val now = System.currentTimeMillis()
        currentLat = loc.latitude
        currentLon = loc.longitude
        if (startLat == null) {
            startLat = loc.latitude
            startLon = loc.longitude
        }

        val rawGpsAlt = if (loc.hasAltitude()) loc.altitude else null
        val fusedAlt: Double? = when {
            rawGpsAlt != null && baroDeltaMeters != null -> {
                val baseAlt = currentAlt ?: rawGpsAlt
                (0.75 * (baseAlt + (baroDeltaMeters ?: 0.0))) + (0.25 * rawGpsAlt)
            }
            rawGpsAlt != null -> {
                val prev = currentAlt
                if (prev == null) rawGpsAlt else (0.7 * prev + 0.3 * rawGpsAlt)
            }
            else -> currentAlt
        }
        if (fusedAlt != null) currentAlt = fusedAlt

        val prevLoc = lastValidLocation
        if (prevLoc == null) {
            lastValidLocation = loc
            lastElevationAnchor = fusedAlt
            recentSamples.addLast(SpeedSample(now, 0.0, 0.0))
            TrackingRepository.addTrackPoint(GpsTrackPoint(loc.latitude, loc.longitude, fusedAlt ?: 0.0, now))
            publishStats()
            return
        }

        val stepDist = prevLoc.distanceTo(loc).toDouble()
        val minThreshold = maxOf(4.0, (loc.accuracy * 0.55).toDouble())
        val dopplerMoving = !loc.hasSpeed() || loc.speed >= 0.40f

        if (stepDist < minThreshold || stepDist > 120.0 || !dopplerMoving) {
            publishStats()
            return
        }

        lastMovementTimestampMs = now
        isAutoPaused = false
        motionlessSeconds = 0L
        safetyAlertTriggered = false
        totalDistanceM += stepDist

        if (fusedAlt != null && lastElevationAnchor != null) {
            val deltaAlt = fusedAlt - lastElevationAnchor!!
            if (Math.abs(deltaAlt) >= 2.2) {
                if (deltaAlt > 0) elevGainM += deltaAlt else elevLossM += Math.abs(deltaAlt)
                slopePct = ((deltaAlt / stepDist) * 100.0).coerceIn(-45.0, 45.0)
                lastElevationAnchor = fusedAlt
            }
        } else if (fusedAlt != null) {
            lastElevationAnchor = fusedAlt
        }

        recentSamples.addLast(SpeedSample(now, totalDistanceM, elevGainM))
        while (recentSamples.size > 2 && now - recentSamples.first().timeMs > 25_000L) {
            recentSamples.removeFirst()
        }
        if (recentSamples.size >= 2) {
            val oldest = recentSamples.first()
            val dtSec = (now - oldest.timeMs) / 1000.0
            if (dtSec >= 3.0) {
                val dDist = totalDistanceM - oldest.distM
                val dGain = elevGainM - oldest.gainM
                instantSpeedKmh = (dDist / 1000.0) / (dtSec / 3600.0)
                vamMetersPerHour = if (dGain > 0.5) (dGain / dtSec) * 3600.0 else 0.0
            }
        }

        lastValidLocation = loc
        TrackingRepository.addTrackPoint(
            GpsTrackPoint(loc.latitude, loc.longitude, fusedAlt ?: 0.0, now)
        )

        val currentKm = (totalDistanceM / 1000.0).toInt()
        if (TrackingRepository.voiceAlertsEnabled && TrackingRepository.voiceIntervalMode == 0 && currentKm > lastVoiceKmAnnounced) {
            lastVoiceKmAnnounced = currentKm
            announceVoiceSummary()
        }

        publishStats()
    }

    private fun announceVoiceSummary() {
        vibratePhone()
        if (!ttsReady) return
        val distKm = totalDistanceM / 1000.0
        val activeSec = movingSeconds
        val avgKmh = if (activeSec > 0) distKm / (activeSec / 3600.0) else 0.0
        val paceStr = if (distKm > 0.05) {
            val secKm = (activeSec / distKm).toInt()
            "${secKm / 60} minuti e ${secKm % 60} secondi al chilometro"
        } else ""
        val cal1 = TrackingRepository.calculateCalories(
            TrackingRepository.profile1, distKm, elevGainM, elevLossM, activeSec
        )

        val coachHint = TrackingRepository.activeCoachSession?.let { sess ->
            when {
                avgKmh < sess.targetSpeedKmh - 0.5 -> " Coach: accelera leggermente per raggiungere il target di ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari."
                cal1 >= sess.targetKcal -> " Coach: obiettivo calorico della seduta raggiunto!"
                else -> " Coach: ritmo perfetto per l'obiettivo."
            }
        } ?: ""

        val msg = String.format(
            Locale.ITALY,
            "Percorsi %.1f chilometri. Dislivello positivo %d metri. Passo medio %s. Calorie %d.%s",
            distKm, elevGainM.toInt(), paceStr, cal1, coachHint
        )
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "km_alert")
    }

    private fun playAlarmTone() {
        vibratePhone()
        try {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tone.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 1500)
        } catch (_: Exception) {}
    }

    private fun vibratePhone() {
        try {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(450, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(450)
            }
        } catch (_: Exception) {}
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || !isTracking || isPaused) return
        when (event.sensor.type) {
            Sensor.TYPE_STEP_COUNTER -> {
                val totalSinceBoot = event.values[0].toInt()
                if (initialStepCounter == null) {
                    initialStepCounter = totalSinceBoot
                } else {
                    val newSteps = (totalSinceBoot - (initialStepCounter ?: totalSinceBoot)).coerceAtLeast(0)
                    if (newSteps > currentSteps) {
                        currentSteps = newSteps
                        lastMovementTimestampMs = System.currentTimeMillis()
                        isAutoPaused = false
                    }
                }
                publishStats()
            }
            Sensor.TYPE_PRESSURE -> {
                val hpa = event.values[0]
                if (baroBasePressureHpa == null) {
                    baroBasePressureHpa = hpa
                    baroDeltaMeters = 0.0
                } else {
                    val prevP = baroBasePressureHpa!!
                    baroDeltaMeters = (prevP - hpa) * 8.43
                    baroBasePressureHpa = hpa
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun publishStats() {
        val distKm = totalDistanceM / 1000.0
        val activeSec = movingSeconds
        val cal1 = TrackingRepository.calculateCalories(
            TrackingRepository.profile1, distKm, elevGainM, elevLossM, activeSec
        )
        val cal2 = if (TrackingRepository.isCoupleMode) {
            TrackingRepository.calculateCalories(
                TrackingRepository.profile2, distKm, elevGainM, elevLossM, activeSec
            )
        } else 0

        TrackingRepository.updateStats(
            LiveStats(
                isTracking = isTracking,
                isPaused = isPaused,
                isAutoPaused = isAutoPaused,
                distanceMeters = totalDistanceM,
                elevationGain = elevGainM,
                elevationLoss = elevLossM,
                currentAltitude = currentAlt,
                accuracyMeters = lastAccuracy,
                currentSlopePercent = slopePct,
                instantSpeedKmh = instantSpeedKmh,
                vamMetersPerHour = vamMetersPerHour,
                elapsedSeconds = elapsedSeconds,
                movingSeconds = movingSeconds,
                stepsCount = currentSteps,
                caloriesP1 = cal1,
                caloriesP2 = cal2,
                startLat = startLat,
                startLon = startLon,
                currentLat = currentLat,
                currentLon = currentLon,
                waypointsCount = TrackingRepository.stats.value.waypointsCount,
                motionlessAlertTriggered = safetyAlertTriggered
            )
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Tracciamento GPS TrekTrack",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TrekTrack 3.2")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification() {
        val status = when {
            isPaused -> "In pausa"
            isAutoPaused -> "Auto-pausa (fermo)"
            else -> String.format(Locale.ITALY, "%.2f km • D+ %d m", totalDistanceM / 1000.0, elevGainM.toInt())
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(status))
    }

    override fun onDestroy() {
        timerHandler.removeCallbacks(timerRunnable)
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
