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
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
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
        const val ACTION_ANNOUNCE_NOW = "ACTION_ANNOUNCE_NOW"
        const val ACTION_FIND_CLIMBS = "ACTION_FIND_CLIMBS"
        const val ACTION_ANNOUNCE_RETURN = "ACTION_ANNOUNCE_RETURN"
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private var sensorManager: SensorManager? = null
    private var stepSensor: Sensor? = null
    private var pressureSensor: Sensor? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    // MediaSession per intercettare doppio clic tasto Volume / auricolari anche a schermo spento
    private var mediaSession: MediaSession? = null
    private var lastVolumePressMs = 0L
    private var lastVolumeDirection = 0

    private val altimetry = AltimetryEngine()

    private var isTracking = false
    private var isPaused = false
    private var isAutoPaused = false

    private var totalDistanceM = 0.0
    private var lastAccuracy: Float? = null
    private var instantSpeedKmh = 0.0
    private var vamMetersPerHour = 0.0

    private var startLat: Double? = null
    private var startLon: Double? = null
    private var startAlt: Double? = null
    private var currentLat: Double? = null
    private var currentLon: Double? = null
    private var lastValidLocation: Location? = null
    private var lastMovementTimestampMs = 0L
    private var lastVoiceKmAnnounced = 0
    private var lastVoiceTimeAnnouncedSec = 0L

    // Stato Guida Vocale Coach v4.1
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

                if (!coachBriefingAnnounced && ttsReady && TrackingRepository.voiceAlertsEnabled) {
                    TrackingRepository.activeCoachSession?.let { sess ->
                        coachBriefingAnnounced = true
                        val gainPart = if (sess.targetGainM >= 40) " e ${sess.targetGainM} metri di dislivello positivo" else " in pianura"
                        val warmPart = if (sess.targetMinutes >= 25) " Primi 10 minuti di riscaldamento dolce." else ""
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

    private fun setupHardwareVolumeSession() {
        releaseHardwareVolumeSession()
        try {
            val audioMgr = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val session = MediaSession(this, "TrekTrackVolumeControl")

            session.setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    announceFullLiveSummary()
                }

                override fun onPause() {
                    announceFullLiveSummary()
                }

                override fun onSkipToNext() {
                    announceFullLiveSummary()
                }

                override fun onSkipToPrevious() {
                    announceTimeAndReturnOnly()
                }

                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    announceFullLiveSummary()
                    return true
                }
            })

            val volumeProvider = object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
                override fun onAdjustVolume(direction: Int) {
                    if (direction == 0) return
                    // Mantiene il normale controllo volume al singolo clic
                    try {
                        audioMgr.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
                    } catch (_: Exception) {}

                    // Doppio clic rapido sullo stesso tasto (entro 650ms) anche a schermo spento:
                    // Volume SU (+) -> km, passo, dislivello, calorie, Coach
                    // Volume GIÙ (-) -> ora attuale e rientro previsto allo Start
                    val now = System.currentTimeMillis()
                    if (direction == lastVolumeDirection && now - lastVolumePressMs <= 650L) {
                        lastVolumePressMs = 0L
                        lastVolumeDirection = 0
                        if (direction > 0) {
                            timerHandler.post { announceFullLiveSummary() }
                        } else {
                            timerHandler.post { announceTimeAndReturnOnly() }
                        }
                    } else {
                        lastVolumePressMs = now
                        lastVolumeDirection = direction
                    }
                }
            }

            session.setPlaybackToRemote(volumeProvider)
            val state = PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT
                )
                .setState(PlaybackState.STATE_PLAYING, 0L, 1.0f)
                .build()
            session.setPlaybackState(state)
            session.isActive = true
            mediaSession = session

            primeAudioSessionForLockScreen()
        } catch (_: Exception) {}
    }

    private fun primeAudioSessionForLockScreen() {
        // Breve impulso silenzioso (80ms) per registrare la sessione attiva su Android 12-15 a schermo spento
        Thread {
            try {
                val sampleRate = 8000
                val numSamples = sampleRate / 12
                val silence = ShortArray(numSamples)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(silence.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(silence, 0, silence.size)
                track.play()
                Thread.sleep(100)
                track.stop()
                track.release()
            } catch (_: Exception) {}
        }.start()
    }

    private fun releaseHardwareVolumeSession() {
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {}
        mediaSession = null
    }

    /**
     * Riepilogo vocale completo su richiesta (doppio clic tasto Volume a schermo spento o attivo).
     */
    fun announceFullLiveSummary() {
        vibrateDoublePulse()
        if (!ttsReady) return

        val distKm = totalDistanceM / 1000.0
        val activeSec = movingSeconds
        val mins = activeSec / 60
        val gainM = altimetry.elevationGainM.toInt()
        val altPart = altimetry.currentAltitude?.let { " Quota attuale ${it.toInt()} metri." } ?: ""

        val paceStr = if (distKm > 0.05 && activeSec > 0) {
            val secKm = (activeSec / distKm).toInt()
            "Passo medio ${secKm / 60} minuti e ${secKm % 60} secondi al chilometro."
        } else {
            "Velocità attuale ${String.format(Locale.ITALY, "%.1f", instantSpeedKmh)} chilometri orari."
        }

        val cal1 = TrackingRepository.calculateCalories(
            TrackingRepository.profile1, distKm, altimetry.elevationGainM, altimetry.elevationLossM, activeSec
        )
        val calPart = if (TrackingRepository.isCoupleMode) {
            val cal2 = TrackingRepository.calculateCalories(
                TrackingRepository.profile2, distKm, altimetry.elevationGainM, altimetry.elevationLossM, activeSec
            )
            "Calorie bruciate: $cal1 per ${TrackingRepository.profile1.name} e $cal2 per ${TrackingRepository.profile2.name}."
        } else {
            "Calorie bruciate: $cal1."
        }

        val coachPart = TrackingRepository.activeCoachSession?.let { sess ->
            val remMin = ((sess.targetMinutes * 60L - activeSec) / 60L).coerceAtLeast(0L)
            val missingGain = (sess.targetGainM - gainM).coerceAtLeast(0)
            val gainCoach = if (sess.targetGainM >= 60 && missingGain > 20) {
                " Mancano $missingGain metri di salita."
            } else ""
            " Coach: mancano $remMin minuti.$gainCoach"
        } ?: ""

        val msg = String.format(
            Locale.ITALY,
            "Punto della camminata: percorsi %.2f chilometri in %d minuti. Dislivello positivo %d metri.%s %s %s%s",
            distKm, mins, gainM, altPart, paceStr, calPart, coachPart
        )
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "volume_summary")
    }

    /**
     * Lettura rapida solo orario attuale + rientro previsto allo Start (doppio clic Volume GIÙ).
     */
    fun announceTimeAndReturnOnly() {
        vibratePhone()
        if (!ttsReady) return
        val est = ReturnEstimator.estimateReturn(TrackingRepository.stats.value, startAlt)
        val spoken = ReturnEstimator.buildSpokenTimeAndReturn(est)
        tts?.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "return_eta")
    }

    private fun triggerClimbSearch(missingGainM: Int, remainingMinutes: Int, speakWhenDone: Boolean) {
        val lat = currentLat
        val lon = currentLon
        if (lat == null || lon == null) {
            if (speakWhenDone && ttsReady) {
                tts?.speak("Posizione GPS non ancora disponibile per cercare le salite vicine.", TextToSpeech.QUEUE_FLUSH, null, "climb_no_gps")
            }
            return
        }

        val altM = altimetry.currentAltitude
        Thread {
            val climbs = ClimbAdvisorEngine.findFeasibleClimbs(
                context = applicationContext,
                currentLat = lat,
                currentLon = lon,
                currentAltM = altM,
                missingGainM = missingGainM,
                remainingMinutes = remainingMinutes
            )
            TrackingRepository.updateSuggestedClimbs(climbs)

            if (speakWhenDone) {
                val spoken = ClimbAdvisorEngine.buildSpokenClimbList(climbs, missingGainM)
                timerHandler.post {
                    if (ttsReady) {
                        vibratePhone()
                        tts?.speak(spoken, TextToSpeech.QUEUE_ADD, null, "climb_advice")
                    }
                }
            }
        }.start()
    }

    private fun checkCoachLiveCues() {
        val sess = TrackingRepository.activeCoachSession ?: return
        if (!TrackingRepository.voiceAlertsEnabled || !ttsReady) return

        val targetSec = sess.targetMinutes * 60L
        val warmEndSec = if (targetSec > 1200L) 600L else (targetSec * 0.2).toLong().coerceAtLeast(300L)
        val coolDurSec = if (sess.targetMinutes >= 50) 480L else 300L
        val coolStartSec = (targetSec - coolDurSec).coerceAtLeast(targetSec / 2)
        val isProtective = sess.isRecoverySession || TrackingRepository.coachDiscomfortMode > 0 || TrackingRepository.coachCycleWeek == 4
        val gainM = altimetry.elevationGainM
        val lossM = altimetry.elevationLossM
        val slope = altimetry.currentSlopePct

        if (!coachGoalCompletedAnnounced && movingSeconds >= targetSec) {
            coachGoalCompletedAnnounced = true
            val distKm = totalDistanceM / 1000.0
            val cal1 = TrackingRepository.calculateCalories(TrackingRepository.profile1, distKm, gainM, lossM, movingSeconds)
            val gainVerdict = if (sess.targetGainM >= 80) " Dislivello positivo ${gainM.toInt()} metri sui ${sess.targetGainM} previsti." else ""
            speakCoachCue(
                "Seduta completata! Hai camminato ${movingSeconds / 60} minuti, percorso " +
                "${String.format(Locale.ITALY, "%.1f", distKm)} chilometri e bruciato $cal1 calorie.$gainVerdict Ottimo lavoro!"
            )
            return
        }

        if (!coachWarmupDoneAnnounced && movingSeconds >= warmEndSec && targetSec > 900L) {
            coachWarmupDoneAnnounced = true
            speakCoachCue("Riscaldamento completato. Inizia la fase centrale: porta il passo vicino a ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari.")
            return
        }

        if (!coachHalfwayAnnounced && movingSeconds >= targetSec / 2) {
            coachHalfwayAnnounced = true
            speakCoachCue("Sei a metà seduta, giro di boa! Completati ${movingSeconds / 60} minuti su ${sess.targetMinutes}, con ${gainM.toInt()} metri di dislivello positivo.")
            return
        }

        if (!coachCooldownAnnounced && movingSeconds >= coolStartSec && targetSec >= 1500L) {
            coachCooldownAnnounced = true
            speakCoachCue("Inizia il defaticamento: riduci gradualmente il passo negli ultimi minuti per sciogliere le gambe.")
            return
        }

        if (CoachEngine.isIntervalSession(sess) && movingSeconds in warmEndSec until coolStartSec) {
            val coreElapsed = movingSeconds - warmEndSec
            val cycleIdx = (coreElapsed / 480L).toInt()
            val isFastPhase = (coreElapsed % 480L) < 300L
            val phaseKey = cycleIdx * 2 + if (isFastPhase) 0 else 1
            if (phaseKey != lastFartlekBlockIndex) {
                lastFartlekBlockIndex = phaseKey
                if (isFastPhase) {
                    val isHill = sess.sessionTitle.contains("Salita", ignoreCase = true)
                    speakCoachCue(if (isHill) "Spinta in salita numero ${cycleIdx + 1}: 5 minuti a ritmo deciso!" else "Fase veloce numero ${cycleIdx + 1}: 5 minuti a passo sostenuto!")
                } else {
                    speakCoachCue("Recupero attivo: 3 minuti a passo facile per riprendere fiato.")
                }
                return
            }
        }

        if (isProtective && !coachDiscomfortElevWarned && (gainM >= 45.0 || lossM >= 45.0)) {
            coachDiscomfortElevWarned = true
            speakCoachCue("Attenzione: stai accumulando dislivello in una seduta di scarico o protezione. Rientra in pianura per proteggere le ginocchia.")
            return
        }

        if (!coachElevGoalReachedAnnounced && sess.targetGainM >= 80 && gainM >= sess.targetGainM) {
            coachElevGoalReachedAnnounced = true
            TrackingRepository.updateSuggestedClimbs(emptyList())
            speakCoachCue("Obiettivo dislivello di ${sess.targetGainM} metri raggiunto! Ottimo lavoro in salita.")
            return
        }

        // Controllo dislivello mancante + ricerca automatica delle salite fattibili nelle vicinanze
        val progress = movingSeconds.toDouble() / targetSec.coerceAtLeast(1L)
        if (!isProtective && sess.targetGainM >= 100) {
            val missing = (sess.targetGainM - gainM.toInt()).coerceAtLeast(30)
            val remMin = ((targetSec - movingSeconds) / 60L).toInt().coerceAtLeast(15)

            if (!coachElevLow1Announced && progress >= 0.35 && gainM < sess.targetGainM * 0.20) {
                coachElevLow1Announced = true
                triggerClimbSearch(missingGainM = missing, remainingMinutes = remMin, speakWhenDone = true)
                return
            }
            if (!coachElevLow2Announced && progress >= 0.65 && gainM < sess.targetGainM * 0.50) {
                coachElevLow2Announced = true
                triggerClimbSearch(missingGainM = missing, remainingMinutes = remMin, speakWhenDone = true)
                return
            }
        }

        if (movingSeconds >= 180L && movingSeconds - lastCoachPaceCheckSec >= 150L) {
            lastCoachPaceCheckSec = movingSeconds
            when {
                movingSeconds < warmEndSec -> {
                    if (instantSpeedKmh > sess.targetSpeedKmh + 0.5 && slope < 4.0) {
                        speakCoachCue("Calma, sei ancora in riscaldamento: tieni un passo facile per scaldare bene le articolazioni.")
                    }
                }
                movingSeconds in warmEndSec until coolStartSec -> {
                    if (slope >= 5.0) {
                        if (vamMetersPerHour > 650.0 && (TrackingRepository.coachGoalIndex == 0 || isProtective)) {
                            speakCoachCue("Salita ripida e ritmo molto alto: riduci leggermente lo sforzo per restare nella zona aerobica.")
                        }
                    } else {
                        if (instantSpeedKmh > 1.2 && instantSpeedKmh < sess.targetSpeedKmh - 0.5) {
                            speakCoachCue("Andatura leggermente bassa: sei a ${String.format(Locale.ITALY, "%.1f", instantSpeedKmh)} chilometri orari, accelera verso i ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)}.")
                        } else if (instantSpeedKmh > sess.targetSpeedKmh + 0.7 && (TrackingRepository.coachGoalIndex == 0 || isProtective)) {
                            speakCoachCue("Ritmo troppo alto per l'obiettivo: sei a ${String.format(Locale.ITALY, "%.1f", instantSpeedKmh)} chilometri orari, rallenta leggermente per restare nella zona brucia-grassi.")
                        }
                    }
                }
                else -> {
                    if (instantSpeedKmh > sess.targetSpeedKmh && slope < 4.0) {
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
        val slope = altimetry.currentSlopePct
        val gainM = altimetry.elevationGainM

        val phaseName = when {
            movingSeconds < warmEndSec -> "riscaldamento"
            movingSeconds >= coolStartSec -> "defaticamento"
            else -> "fase centrale"
        }

        val advice = when {
            isPaused || isAutoPaused -> "Sei attualmente fermo."
            slope >= 5.0 -> "Stai affrontando una salita al ${slope.toInt()} percento, gestisci bene il respiro."
            instantSpeedKmh > 1.2 && instantSpeedKmh < sess.targetSpeedKmh - 0.5 && movingSeconds in warmEndSec until coolStartSec ->
                "Accelera leggermente per avvicinarti ai ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari."
            instantSpeedKmh > sess.targetSpeedKmh + 0.7 && TrackingRepository.coachGoalIndex == 0 ->
                "Rallenta leggermente per restare in zona brucia-grassi."
            sess.targetGainM >= 100 && gainM < sess.targetGainM * 0.40 && movingSeconds > targetSec * 0.30 ->
                "Sto cercando le salite fattibili intorno a te."
            else -> "Ritmo perfetto, continua così."
        }

        val gainText = if (sess.targetGainM >= 50) " Dislivello ${gainM.toInt()} metri su ${sess.targetGainM}." else ""
        val msg = "Stato Coach: sei in $phaseName, mancano $remainingMin minuti. Velocità ${String.format(Locale.ITALY, "%.1f", instantSpeedKmh)} chilometri orari.$gainText $advice"

        vibratePhone()
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "coach_on_demand")

        // Se manca dislivello significativo, avvia anche la ricerca delle salite fattibili
        if (sess.targetGainM >= 100 && gainM < sess.targetGainM * 0.45 && movingSeconds > targetSec * 0.25) {
            val missing = (sess.targetGainM - gainM.toInt()).coerceAtLeast(40)
            triggerClimbSearch(missingGainM = missing, remainingMinutes = remainingMin.toInt().coerceAtLeast(15), speakWhenDone = true)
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
                for (loc in result.locations) processNewLocation(loc)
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
            ACTION_ANNOUNCE_NOW -> announceFullLiveSummary()
            ACTION_ANNOUNCE_RETURN -> announceTimeAndReturnOnly()
            ACTION_FIND_CLIMBS -> {
                val sess = TrackingRepository.activeCoachSession
                val missing = if (sess != null) (sess.targetGainM - altimetry.elevationGainM.toInt()).coerceAtLeast(50) else 120
                val remMin = if (sess != null) ((sess.targetMinutes * 60L - movingSeconds) / 60L).toInt().coerceAtLeast(20) else 45
                triggerClimbSearch(missingGainM = missing, remainingMinutes = remMin, speakWhenDone = TrackingRepository.voiceAlertsEnabled)
            }
            ACTION_STOP -> stopSession()
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startSession() {
        if (isTracking) return
        TrackingRepository.clearTrackData()
        TrackingRepository.updateSuggestedClimbs(emptyList())
        altimetry.reset()

        isTracking = true
        isPaused = false
        isAutoPaused = false
        totalDistanceM = 0.0
        lastAccuracy = null
        instantSpeedKmh = 0.0
        vamMetersPerHour = 0.0
        startLat = null
        startLon = null
        startAlt = null
        currentLat = null
        currentLon = null
        lastValidLocation = null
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

        setupHardwareVolumeSession()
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
        releaseHardwareVolumeSession()
        if (wakeLock?.isHeld == true) wakeLock?.release()

        TrackingRepository.updateStats(LiveStats())
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun processNewLocation(loc: Location) {
        if (loc.hasAccuracy() && loc.accuracy > 28f) return
        lastAccuracy = if (loc.hasAccuracy()) loc.accuracy else null

        val now = System.currentTimeMillis()
        val (reliableAlt, usingBarometer) = altimetry.computeReliableAltitude(loc)

        currentLat = loc.latitude
        currentLon = loc.longitude
        if (startLat == null) {
            startLat = loc.latitude
            startLon = loc.longitude
            startAlt = reliableAlt
        }

        val prevLoc = lastValidLocation
        if (prevLoc == null) {
            lastValidLocation = loc
            altimetry.setInitialAnchor(reliableAlt)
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

        altimetry.accumulateStep(reliableAlt, usingBarometer, stepDist)

        recentSamples.addLast(SpeedSample(now, totalDistanceM, altimetry.elevationGainM))
        while (recentSamples.size > 2 && now - recentSamples.first().timeMs > 25_000L) {
            recentSamples.removeFirst()
        }
        if (recentSamples.size >= 2) {
            val oldest = recentSamples.first()
            val dtSec = (now - oldest.timeMs) / 1000.0
            if (dtSec >= 3.0) {
                val dDist = totalDistanceM - oldest.distM
                val dGain = altimetry.elevationGainM - oldest.gainM
                instantSpeedKmh = (dDist / 1000.0) / (dtSec / 3600.0)
                vamMetersPerHour = if (dGain > 0.5) (dGain / dtSec) * 3600.0 else 0.0
            }
        }

        lastValidLocation = loc
        TrackingRepository.addTrackPoint(GpsTrackPoint(loc.latitude, loc.longitude, reliableAlt ?: 0.0, now))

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
            TrackingRepository.profile1, distKm, altimetry.elevationGainM, altimetry.elevationLossM, activeSec
        )

        val coachHint = TrackingRepository.activeCoachSession?.let { sess ->
            when {
                altimetry.currentSlopePct >= 5.0 -> " Coach: buona gestione in salita."
                avgKmh < sess.targetSpeedKmh - 0.5 -> " Coach: accelera leggermente verso i ${String.format(Locale.ITALY, "%.1f", sess.targetSpeedKmh)} chilometri orari."
                cal1 >= sess.targetKcal -> " Coach: obiettivo calorico della seduta raggiunto!"
                else -> " Coach: ritmo in linea con la tabella."
            }
        } ?: ""

        val msg = String.format(
            Locale.ITALY,
            "Percorsi %.1f chilometri. Dislivello positivo %d metri. Passo medio %s. Calorie %d.%s",
            distKm, altimetry.elevationGainM.toInt(), paceStr, cal1, coachHint
        )
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "km_alert")
    }

    private fun playAlarmTone() {
        vibratePhone()
        try {
            ToneGenerator(AudioManager.STREAM_ALARM, 100).startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 1500)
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

    private fun vibrateDoublePulse() {
        try {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 140, 90, 180), -1))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(350)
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
            Sensor.TYPE_PRESSURE -> altimetry.onPressureSample(event.values[0])
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun publishStats() {
        val distKm = totalDistanceM / 1000.0
        val activeSec = movingSeconds
        val cal1 = TrackingRepository.calculateCalories(
            TrackingRepository.profile1, distKm, altimetry.elevationGainM, altimetry.elevationLossM, activeSec
        )
        val cal2 = if (TrackingRepository.isCoupleMode) {
            TrackingRepository.calculateCalories(
                TrackingRepository.profile2, distKm, altimetry.elevationGainM, altimetry.elevationLossM, activeSec
            )
        } else 0

        TrackingRepository.updateStats(
            LiveStats(
                isTracking = isTracking,
                isPaused = isPaused,
                isAutoPaused = isAutoPaused,
                distanceMeters = totalDistanceM,
                elevationGain = altimetry.elevationGainM,
                elevationLoss = altimetry.elevationLossM,
                currentAltitude = altimetry.currentAltitude,
                accuracyMeters = lastAccuracy,
                currentSlopePercent = altimetry.currentSlopePct,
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
            val ch = NotificationChannel(CHANNEL_ID, "Tracciamento GPS TrekTrack", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TrekTrack 4.2.2")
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
            else -> String.format(Locale.ITALY, "%.2f km • D+ %d m", totalDistanceM / 1000.0, altimetry.elevationGainM.toInt())
        }
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(status))
    }

    override fun onDestroy() {
        timerHandler.removeCallbacks(timerRunnable)
        releaseHardwareVolumeSession()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
