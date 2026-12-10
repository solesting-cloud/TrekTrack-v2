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
    private var distSinceElevationAnchorM = 0.0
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

    // Motore altimetrico preciso: Barometro puro (se presente) o Filtro Mediano GPS
    private var smoothedPressureHpa: Float? = null
    private var baroRawAltitudeM: Double? = null
    private var baroCalibrationOffsetM: Double? = null
    private val gpsAltWindow = ArrayDeque<Double>()
    private var smoothedGpsAltM: Double? = null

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

        if (!coachWarmupDoneAnnounced && movingSeconds >= 600L && targetSec > 900L) {
            coachWarmupDoneAnnounced = true
            speakCoachCue("Riscaldamento completato. Inizia la fase centrale: mantieni il ritmo target di ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari.")
            return
        }

        if (!coachHalfwayAnnounced && movingSeconds >= targetSec / 2) {
            coachHalfwayAnnounced = true
            speakCoachCue("Sei a metà seduta, giro di boa! Hai completato ${movingSeconds / 60} minuti su ${sess.targetMinutes}.")
            return
        }

        if (!coachCooldownAnnounced && movingSeconds >= coolStartSec && targetSec >= 1800L) {
            coachCooldownAnnounced = true
            speakCoachCue("Ultime fasi della seduta: inizia il defaticamento riducendo gradualmente il passo.")
            return
        }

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
        distSinceElevationAnchorM = 0.0
        lastMovementTimestampMs = System.currentTimeMillis() - 8_000L
        lastVoiceKmAnnounced = 0
        lastVoiceTimeAnnouncedSec = 0L
        coachWarmupDoneAnnounced = false
        coachHalfwayAnnounced = false
        coachCooldownAnnounced = false
        lastCoachPaceCheckSec = 0L
        recentSamples.clear()

        smoothedPressureHpa = null
        baroRawAltitudeM = null
        baroCalibrationOffsetM = null
        gpsAltWindow.clear()
        smoothedGpsAltM = null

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

    private fun computeReliableAltitude(loc: Location): Pair<Double?, Boolean> {
        val rawGpsAlt = if (loc.hasAltitude()) loc.altitude else null
        val gpsVerticalReliable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && loc.hasVerticalAccuracy()) {
            loc.verticalAccuracyMeters <= 22f
        } else {
            !loc.hasAccuracy() || loc.accuracy <= 18f
        }

        // 1. PRIORITÀ BAROMETRO: se disponibile, usa variazioni barometriche pure (immuni ai salti GPS)
        val baroRaw = baroRawAltitudeM
        if (baroRaw != null) {
            if (baroCalibrationOffsetM == null && rawGpsAlt != null && gpsVerticalReliable) {
                baroCalibrationOffsetM = rawGpsAlt - baroRaw
            }
            val calibratedAlt = baroRaw + (baroCalibrationOffsetM ?: 0.0)
            return Pair(calibratedAlt, true)
        }

        // 2. FALLBACK SOLO GPS: scarta letture con scarsa precisione verticale + filtro mediano a 5 punti
        if (rawGpsAlt != null && gpsVerticalReliable) {
            gpsAltWindow.addLast(rawGpsAlt)
            while (gpsAltWindow.size > 5) gpsAltWindow.removeFirst()

            val sorted = gpsAltWindow.sorted()
            val medianAlt = sorted[sorted.size / 2]

            val prevSmooth = smoothedGpsAltM
            val newSmooth = if (prevSmooth == null) {
                medianAlt
            } else {
                // Evita salti improvvisi da cambio costellazione satelliti
                val clamped = medianAlt.coerceIn(prevSmooth - 12.0, prevSmooth + 12.0)
                (0.82 * prevSmooth) + (0.18 * clamped)
            }
            smoothedGpsAltM = newSmooth
            return Pair(newSmooth, false)
        }

        return Pair(currentAlt, false)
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

        val (reliableAlt, usingBarometer) = computeReliableAltitude(loc)
        if (reliableAlt != null) currentAlt = reliableAlt

        val prevLoc = lastValidLocation
        if (prevLoc == null) {
            lastValidLocation = loc
            lastElevationAnchor = reliableAlt
            distSinceElevationAnchorM = 0.0
            recentSamples.addLast(SpeedSample(now, 0.0, 0.0))
            TrackingRepository.addTrackPoint(GpsTrackPoint(loc.latitude, loc.longitude, reliableAlt ?: 0.0, now))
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
        distSinceElevationAnchorM += stepDist

        // Calcolo D+ e D- con isteresi adattiva (3.0m per barometro, 6.0m per solo GPS)
        if (reliableAlt != null && lastElevationAnchor != null) {
            val deltaAlt = reliableAlt - lastElevationAnchor!!
            val deadbandM = if (usingBarometer) 3.0 else 6.0

            if (Math.abs(deltaAlt) >= deadbandM) {
                // Controllo plausibilità fisica: in camminata la variazione verticale non può superare il 55% della distanza percorsa
                val maxPlausibleDelta = (distSinceElevationAnchorM * 0.55) + 3.0
                val validDelta = deltaAlt.coerceIn(-maxPlausibleDelta, maxPlausibleDelta)

                if (validDelta > 0) {
                    elevGainM += validDelta
                } else {
                    elevLossM += Math.abs(validDelta)
                }

                if (distSinceElevationAnchorM >= 8.0) {
                    slopePct = ((validDelta / distSinceElevationAnchorM) * 100.0).coerceIn(-45.0, 45.0)
                }

                lastElevationAnchor = reliableAlt
                distSinceElevationAnchorM = 0.0
            } else if (distSinceElevationAnchorM > 60.0) {
                // Se hai camminato 60+ metri senza superare la soglia di dislivello, sei in pianura
                slopePct = 0.0
            }
        } else if (reliableAlt != null) {
            lastElevationAnchor = reliableAlt
            distSinceElevationAnchorM = 0.0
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
            GpsTrackPoint(loc.latitude, loc.longitude, reliableAlt ?: 0.0, now)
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
                if (hpa in 300f..1100f) {
                    val prev = smoothedPressureHpa
                    val smooth = if (prev == null) hpa else (0.90f * prev) + (0.10f * hpa)
                    smoothedPressureHpa = smooth
                    baroRawAltitudeM = SensorManager.getAltitude(
                        SensorManager.PRESSURE_STANDARD_ATMOSPHERE,
                        smooth
                    ).toDouble()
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
            .setContentTitle("TrekTrack 3.5.1")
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
