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
        const val ACTION_COACH_STATUS = "ACTION_COACH_STATUS"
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

    // Stato Guida Vocale Interattiva Coach v3.6
    private var coachBriefingAnnounced = false
    private var coachWarmupDoneAnnounced = false
    private var coachHalfwayAnnounced = false
    private var coachCooldownAnnounced = false
    private var coachGoalCompletedAnnounced = false
    private var coachElevGoalReachedAnnounced = false
    private var coachElevLow1Announced = false
    private var coachElevLow2Announced = false
    private var coachDiscomfortElevWarned = false
    private var lastCoachPaceCheckSec = 0L
    private var lastFartlekBlockIndex = -1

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

                // Briefing vocale iniziale appena TTS è pronto
                if (!coachBriefingAnnounced && ttsReady && TrackingRepository.voiceAlertsEnabled) {
                    TrackingRepository.activeCoachSession?.let { sess ->
                        coachBriefingAnnounced = true
                        val gainPart = if (sess.targetGainM >= 40) {
                            " e ${sess.targetGainM} metri di dislivello positivo"
                        } else {
                            " in pianura"
                        }
                        val warmPart = if (sess.targetMinutes >= 25) {
                            " Primi 10 minuti di riscaldamento dolce."
                        } else ""
                        speakCoachCue(
                            "Inizia la seduta: ${sess.sessionTitle}. Obiettivo ${sess.targetMinutes} minuti, " +
                            "passo ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari$gainPart.$warmPart"
                        )
                    }
                }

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
        val warmEndSec = if (targetSec > 1200L) 600L else (targetSec * 0.2).toLong().coerceAtLeast(300L)
        val coolDurSec = if (sess.targetMinutes >= 50) 480L else 300L
        val coolStartSec = (targetSec - coolDurSec).coerceAtLeast(targetSec / 2)
        val isProtective = sess.isRecoverySession || TrackingRepository.coachDiscomfortMode > 0 || TrackingRepository.coachCycleWeek == 4

        // 1. Pagella Finale al 100% del tempo obiettivo
        if (!coachGoalCompletedAnnounced && movingSeconds >= targetSec) {
            coachGoalCompletedAnnounced = true
            val distKm = totalDistanceM / 1000.0
            val cal1 = TrackingRepository.calculateCalories(
                TrackingRepository.profile1, distKm, elevGainM, elevLossM, movingSeconds
            )
            val gainVerdict = if (sess.targetGainM >= 80) {
                " Dislivello positivo ${elevGainM.toInt()} metri sui ${sess.targetGainM} previsti."
            } else ""
            speakCoachCue(
                "Seduta completata! Hai camminato ${movingSeconds / 60} minuti, percorso " +
                "${String.format(Locale.ITALY, "%.1f", distKm)} chilometri e bruciato $cal1 calorie.$gainVerdict Ottimo lavoro!"
            )
            return
        }

        // 2. Fine Riscaldamento
        if (!coachWarmupDoneAnnounced && movingSeconds >= warmEndSec && targetSec > 900L) {
            coachWarmupDoneAnnounced = true
            speakCoachCue(
                "Riscaldamento completato. Inizia la fase centrale: porta il passo vicino a " +
                "${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari."
            )
            return
        }

        // 3. Giro di Boa (50%)
        if (!coachHalfwayAnnounced && movingSeconds >= targetSec / 2) {
            coachHalfwayAnnounced = true
            speakCoachCue(
                "Sei a metà seduta, giro di boa! Completati ${movingSeconds / 60} minuti su ${sess.targetMinutes}, " +
                "con ${elevGainM.toInt()} metri di dislivello positivo."
            )
            return
        }

        // 4. Inizio Defaticamento
        if (!coachCooldownAnnounced && movingSeconds >= coolStartSec && targetSec >= 1500L) {
            coachCooldownAnnounced = true
            speakCoachCue("Inizia il defaticamento: riduci gradualmente il passo negli ultimi minuti per sciogliere le gambe.")
            return
        }

        // 5. Scanditura automatica intervalli Fartlek / Variazioni / Ripetute (5' veloci + 3' recupero)
        val isIntervalSession = sess.sessionTitle.contains("Variazioni", ignoreCase = true) ||
            sess.sessionTitle.contains("Ripetute", ignoreCase = true) ||
            sess.sessionTitle.contains("Fartlek", ignoreCase = true)

        if (isIntervalSession && movingSeconds in warmEndSec until coolStartSec) {
            val coreElapsed = movingSeconds - warmEndSec
            val cycleIdx = (coreElapsed / 480L).toInt()
            val inCycleSec = coreElapsed % 480L
            val isFastPhase = inCycleSec < 300L
            val phaseKey = cycleIdx * 2 + if (isFastPhase) 0 else 1

            if (phaseKey != lastFartlekBlockIndex) {
                lastFartlekBlockIndex = phaseKey
                if (isFastPhase) {
                    val isHill = sess.sessionTitle.contains("Salita", ignoreCase = true)
                    val cue = if (isHill) {
                        "Spinta in salita numero ${cycleIdx + 1}: 5 minuti a ritmo deciso!"
                    } else {
                        "Fase veloce numero ${cycleIdx + 1}: 5 minuti a passo sostenuto!"
                    }
                    speakCoachCue(cue)
                } else {
                    speakCoachCue("Recupero attivo: 3 minuti a passo facile per riprendere fiato.")
                }
                return
            }
        }

        // 6. Controllo Dislivello (Protezione Scarico/Fastidio + Obiettivo D+ + Avviso Salita Mancante)
        if (isProtective && !coachDiscomfortElevWarned && (elevGainM >= 45.0 || elevLossM >= 45.0)) {
            coachDiscomfortElevWarned = true
            speakCoachCue("Attenzione: stai accumulando dislivello in una seduta di scarico o protezione. Rientra in pianura per proteggere le ginocchia.")
            return
        }

        if (!coachElevGoalReachedAnnounced && sess.targetGainM >= 80 && elevGainM >= sess.targetGainM) {
            coachElevGoalReachedAnnounced = true
            speakCoachCue("Obiettivo dislivello di ${sess.targetGainM} metri raggiunto! Ottimo lavoro in salita.")
            return
        }

        val progress = movingSeconds.toDouble() / targetSec.coerceAtLeast(1L)
        if (!isProtective && sess.targetGainM >= 100) {
            if (!coachElevLow1Announced && progress >= 0.35 && elevGainM < sess.targetGainM * 0.20) {
                coachElevLow1Announced = true
                speakCoachCue(
                    "Attenzione al dislivello: hai accumulato ${elevGainM.toInt()} metri positivi sui ${sess.targetGainM} previsti. " +
                    "Cerca una salita per rispettare la tabella."
                )
                return
            }
            if (!coachElevLow2Announced && progress >= 0.65 && elevGainM < sess.targetGainM * 0.50) {
                coachElevLow2Announced = true
                speakCoachCue(
                    "Sei oltre metà seduta con ${elevGainM.toInt()} metri di salita su ${sess.targetGainM} previsti. " +
                    "Inserisci un tratto in salita se vuoi centrare l'obiettivo."
                )
                return
            }
        }

        // 7. Controllo Intelligente dell'Andatura ogni 2 minuti e mezzo (150s)
        if (movingSeconds >= 180L && movingSeconds - lastCoachPaceCheckSec >= 150L) {
            lastCoachPaceCheckSec = movingSeconds
            when {
                // In riscaldamento: frena se parti troppo forte
                movingSeconds < warmEndSec -> {
                    if (instantSpeedKmh > sess.targetSpeedKmh + 0.5 && slopePct < 4.0) {
                        speakCoachCue("Calma, sei ancora in riscaldamento: tieni un passo facile per scaldare bene le articolazioni.")
                    }
                }
                // In fase centrale: guida ritmo con compensazione salita
                movingSeconds in warmEndSec until coolStartSec -> {
                    if (slopePct >= 5.0) {
                        if (vamMetersPerHour > 650.0 && (TrackingRepository.coachGoalIndex == 0 || isProtective)) {
                            speakCoachCue("Salita ripida e ritmo molto alto: riduci leggermente lo sforzo per restare nella zona aerobica.")
                        }
                    } else {
                        if (instantSpeedKmh > 1.2 && instantSpeedKmh < sess.targetSpeedKmh - 0.5) {
                            speakCoachCue(
                                "Andatura leggermente bassa: sei a ${String.format(Locale.ITALY, "%.1f", instantSpeedKmh)} chilometri orari, " +
                                "accelera verso i ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)}."
                            )
                        } else if (instantSpeedKmh > sess.targetSpeedKmh + 0.7 && (TrackingRepository.coachGoalIndex == 0 || isProtective)) {
                            speakCoachCue(
                                "Ritmo troppo alto per l'obiettivo: sei a ${String.format(Locale.ITALY, "%.1f", instantSpeedKmh)} chilometri orari, " +
                                "rallenta leggermente per restare nella zona brucia-grassi."
                            )
                        }
                    }
                }
                // In defaticamento: ricorda di rallentare
                else -> {
                    if (instantSpeedKmh > sess.targetSpeedKmh && slopePct < 4.0) {
                        speakCoachCue("Sei in defaticamento: rallenta progressivamente il passo prima di fermarti.")
                    }
                }
            }
        }
    }

    private fun announceCoachStatusOnDemand() {
        val sess = TrackingRepository.activeCoachSession ?: return
        if (!ttsReady) return

        val targetSec = sess.targetMinutes * 60L
        val warmEndSec = if (targetSec > 1200L) 600L else (targetSec * 0.2).toLong().coerceAtLeast(300L)
        val coolStartSec = (targetSec - if (sess.targetMinutes >= 50) 480L else 300L).coerceAtLeast(targetSec / 2)
        val remainingMin = ((targetSec - movingSeconds) / 60L).coerceAtLeast(0L)

        val phaseName = when {
            movingSeconds < warmEndSec -> "riscaldamento"
            movingSeconds >= coolStartSec -> "defaticamento"
            else -> "fase centrale"
        }

        val advice = when {
            isPaused || isAutoPaused -> "Sei attualmente fermo."
            slopePct >= 5.0 -> "Stai affrontando una salita al ${slopePct.toInt()} percento, gestisci bene il respiro."
            instantSpeedKmh > 1.2 && instantSpeedKmh < sess.targetSpeedKmh - 0.5 && movingSeconds in warmEndSec until coolStartSec ->
                "Accelera leggermente per avvicinarti ai ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari."
            instantSpeedKmh > sess.targetSpeedKmh + 0.7 && TrackingRepository.coachGoalIndex == 0 ->
                "Rallenta leggermente per restare in zona brucia-grassi."
            sess.targetGainM >= 100 && elevGainM < sess.targetGainM * 0.35 && movingSeconds > targetSec * 0.35 ->
                "Cerca un po' di salita per raggiungere i ${sess.targetGainM} metri di dislivello."
            else -> "Ritmo perfetto, continua così."
        }

        val gainText = if (sess.targetGainM >= 50) {
            " Dislivello ${elevGainM.toInt()} metri su ${sess.targetGainM}."
        } else ""

        val msg = "Stato Coach: sei in $phaseName, mancano $remainingMin minuti. " +
            "Velocità ${String.format(Locale.ITALY, "%.1f", instantSpeedKmh)} chilometri orari.$gainText $advice"

        vibratePhone()
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "coach_on_demand")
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
            ACTION_COACH_STATUS -> announceCoachStatusOnDemand()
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

        coachBriefingAnnounced = false
        coachWarmupDoneAnnounced = false
        coachHalfwayAnnounced = false
        coachCooldownAnnounced = false
        coachGoalCompletedAnnounced = false
        coachElevGoalReachedAnnounced = false
        coachElevLow1Announced = false
        coachElevLow2Announced = false
        coachDiscomfortElevWarned = false
        lastCoachPaceCheckSec = 0L
        lastFartlekBlockIndex = -1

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

        val baroRaw = baroRawAltitudeM
        if (baroRaw != null) {
            if (baroCalibrationOffsetM == null && rawGpsAlt != null && gpsVerticalReliable) {
                baroCalibrationOffsetM = rawGpsAlt - baroRaw
            }
            val calibratedAlt = baroRaw + (baroCalibrationOffsetM ?: 0.0)
            return Pair(calibratedAlt, true)
        }

        if (rawGpsAlt != null && gpsVerticalReliable) {
            gpsAltWindow.addLast(rawGpsAlt)
            while (gpsAltWindow.size > 5) gpsAltWindow.removeFirst()

            val sorted = gpsAltWindow.sorted()
            val medianAlt = sorted[sorted.size / 2]

            val prevSmooth = smoothedGpsAltM
            val newSmooth = if (prevSmooth == null) {
                medianAlt
            } else {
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

        if (reliableAlt != null && lastElevationAnchor != null) {
            val deltaAlt = reliableAlt - lastElevationAnchor!!
            val deadbandM = if (usingBarometer) 3.0 else 6.0

            if (Math.abs(deltaAlt) >= deadbandM) {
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
                slopePct >= 5.0 -> " Coach: buona gestione in salita."
                avgKmh < sess.targetSpeedKmh - 0.5 -> " Coach: accelera leggermente verso i ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari."
                cal1 >= sess.targetKcal -> " Coach: obiettivo calorico della seduta raggiunto!"
                else -> " Coach: ritmo in linea con la tabella."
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
            .setContentTitle("TrekTrack 3.6")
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
