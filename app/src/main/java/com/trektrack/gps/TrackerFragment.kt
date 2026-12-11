package com.trektrack.gps

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.util.Locale

class TrackerFragment : Fragment(), SensorEventListener {

    private lateinit var layoutActiveCoachBanner: LinearLayout
    private lateinit var tvActiveCoachStatus: TextView
    private lateinit var btnClearActiveCoach: TextView
    private lateinit var progressActiveCoach: ProgressBar

    private lateinit var tvDistance: TextView
    private lateinit var tvSlopeVam: TextView
    private lateinit var tvStartCompass: TextView
    private lateinit var tvReturnEta: TextView
    private lateinit var tvInstSpeed: TextView
    private lateinit var tvAvgSpeed: TextView
    private lateinit var tvInstPace: TextView
    private lateinit var tvAvgPace: TextView
    private lateinit var tvGain: TextView
    private lateinit var tvLoss: TextView
    private lateinit var tvAltitude: TextView
    private lateinit var tvAccuracy: TextView
    private lateinit var tvCalP1Label: TextView
    private lateinit var tvCalP1: TextView
    private lateinit var cardCalP2: LinearLayout
    private lateinit var tvCalP2Label: TextView
    private lateinit var tvCalP2: TextView
    private lateinit var tvSteps: TextView
    private lateinit var tvWaypointsCount: TextView
    private lateinit var tvTime: TextView
    private lateinit var tvTotalTimeSub: TextView

    private lateinit var btnStart: Button
    private lateinit var layoutActiveControls: LinearLayout
    private lateinit var layoutMainActionButtons: LinearLayout
    private lateinit var btnAddWaypoint: Button
    private lateinit var btnPocketLock: Button
    private lateinit var btnPause: Button
    private lateinit var btnSaveWorkout: Button
    private lateinit var btnReset: Button

    private var isPocketLocked = false
    private var safetyDialogShowing = false

    private var sensorManager: SensorManager? = null
    private var accelSensor: Sensor? = null
    private var magnetSensor: Sensor? = null
    private val lastAccel = FloatArray(3)
    private val lastMagnet = FloatArray(3)
    private var hasAccel = false
    private var hasMagnet = false
    private var deviceAzimuthDeg = 0f

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_tracker, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        sensorManager = requireContext().getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        magnetSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        layoutActiveCoachBanner = view.findViewById(R.id.layoutActiveCoachBanner)
        tvActiveCoachStatus = view.findViewById(R.id.tvActiveCoachStatus)
        btnClearActiveCoach = view.findViewById(R.id.btnClearActiveCoach)
        progressActiveCoach = view.findViewById(R.id.progressActiveCoach)

        tvDistance = view.findViewById(R.id.tvDistance)
        tvSlopeVam = view.findViewById(R.id.tvSlopeVam)
        tvStartCompass = view.findViewById(R.id.tvStartCompass)
        tvReturnEta = view.findViewById(R.id.tvReturnEta)
        tvInstSpeed = view.findViewById(R.id.tvInstSpeed)
        tvAvgSpeed = view.findViewById(R.id.tvAvgSpeed)
        tvInstPace = view.findViewById(R.id.tvInstPace)
        tvAvgPace = view.findViewById(R.id.tvAvgPace)
        tvGain = view.findViewById(R.id.tvGain)
        tvLoss = view.findViewById(R.id.tvLoss)
        tvAltitude = view.findViewById(R.id.tvAltitude)
        tvAccuracy = view.findViewById(R.id.tvAccuracy)
        tvCalP1Label = view.findViewById(R.id.tvCalP1Label)
        tvCalP1 = view.findViewById(R.id.tvCalP1)
        cardCalP2 = view.findViewById(R.id.cardCalP2)
        tvCalP2Label = view.findViewById(R.id.tvCalP2Label)
        tvCalP2 = view.findViewById(R.id.tvCalP2)
        tvSteps = view.findViewById(R.id.tvSteps)
        tvWaypointsCount = view.findViewById(R.id.tvWaypointsCount)
        tvTime = view.findViewById(R.id.tvTime)
        tvTotalTimeSub = view.findViewById(R.id.tvTotalTimeSub)

        btnStart = view.findViewById(R.id.btnStart)
        layoutActiveControls = view.findViewById(R.id.layoutActiveControls)
        layoutMainActionButtons = view.findViewById(R.id.layoutMainActionButtons)
        btnAddWaypoint = view.findViewById(R.id.btnAddWaypoint)
        btnPocketLock = view.findViewById(R.id.btnPocketLock)
        btnPause = view.findViewById(R.id.btnPause)
        btnSaveWorkout = view.findViewById(R.id.btnSaveWorkout)
        btnReset = view.findViewById(R.id.btnReset)

        val host = activity as? MainActivity

        tvActiveCoachStatus.setOnClickListener {
            if (TrackingRepository.stats.value.isTracking && TrackingRepository.activeCoachSession != null) {
                host?.launchTrackingService(LocationTrackingService.ACTION_COACH_STATUS)
                Toast.makeText(requireContext(), "🔊 Aggiornamento vocale Coach...", Toast.LENGTH_SHORT).show()
            }
        }

        tvActiveCoachStatus.setOnLongClickListener {
            if (TrackingRepository.stats.value.isTracking) {
                host?.launchTrackingService(LocationTrackingService.ACTION_FIND_CLIMBS)
                Toast.makeText(requireContext(), "⛰️ Ricerca salite fattibili nelle vicinanze...", Toast.LENGTH_SHORT).show()
            }
            true
        }

        btnClearActiveCoach.setOnClickListener {
            TrackingRepository.activeCoachSession = null
            layoutActiveCoachBanner.visibility = View.GONE
        }

        tvStartCompass.setOnClickListener { host?.showTimeAndReturnEstimateDialog() }
        tvReturnEta.setOnClickListener { host?.showTimeAndReturnEstimateDialog() }
        btnStart.setOnClickListener { host?.requestPermissionsAndStartTracking() }
        btnAddWaypoint.setOnClickListener { promptAddWaypoint() }

        btnPocketLock.setOnClickListener {
            isPocketLocked = !isPocketLocked
            applyPocketLockState()
        }

        btnPause.setOnClickListener {
            val isPaused = TrackingRepository.stats.value.isPaused
            val action = if (isPaused) LocationTrackingService.ACTION_RESUME else LocationTrackingService.ACTION_PAUSE
            host?.launchTrackingService(action)
        }

        btnSaveWorkout.setOnClickListener {
            val saved = TrackingRepository.saveCurrentWorkout(requireContext())
            if (saved != null) {
                isPocketLocked = false
                layoutActiveCoachBanner.visibility = View.GONE
                Toast.makeText(requireContext(), "Uscita salvata nello Storico!", Toast.LENGTH_LONG).show()
                host?.launchTrackingService(LocationTrackingService.ACTION_STOP)
                host?.navigateToTab(R.id.nav_history)
            } else {
                Toast.makeText(requireContext(), "Percorso troppo breve per essere salvato.", Toast.LENGTH_SHORT).show()
            }
        }

        btnReset.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("Azzera senza salvare?")
                .setMessage("Vuoi cancellare i dati della camminata in corso senza salvarli?")
                .setPositiveButton("Sì, azzera") { _, _ ->
                    isPocketLocked = false
                    host?.launchTrackingService(LocationTrackingService.ACTION_STOP)
                }
                .setNegativeButton("Annulla", null)
                .show()
        }

        refreshCoupleCards()
        observeStats()
    }

    override fun onResume() {
        super.onResume()
        accelSensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        magnetSensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(this)
    }

    fun refreshCoupleCards() {
        if (!isAdded || view == null) return
        tvCalP1Label.text = "🔥 CALORIE ${TrackingRepository.profile1.name.uppercase(Locale.ITALY)}"
        tvCalP2Label.text = "🔥 CALORIE ${TrackingRepository.profile2.name.uppercase(Locale.ITALY)}"
        cardCalP2.visibility = if (TrackingRepository.isCoupleMode) View.VISIBLE else View.GONE
    }

    private fun applyPocketLockState() {
        if (isPocketLocked) {
            btnPocketLock.text = "🔒 Sblocca Tasti"
            layoutMainActionButtons.visibility = View.GONE
        } else {
            btnPocketLock.text = "🔓 Blocca Tasti"
            layoutMainActionButtons.visibility = View.VISIBLE
        }
    }

    private fun promptAddWaypoint() {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            hint = "Es. Fontana, Bivio, Rifugio..."
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(ctx)
            .setTitle("📍 Segna Punto GPX")
            .setMessage("Inserisci un nome per questo punto:")
            .setView(input)
            .setPositiveButton("Salva Punto") { _, _ ->
                val label = input.text.toString().trim().ifEmpty {
                    "Punto #${TrackingRepository.stats.value.waypointsCount + 1}"
                }
                if (TrackingRepository.addCustomWaypoint(label)) {
                    Toast.makeText(ctx, "Segnapunto '$label' registrato!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(ctx, "Attendi il fissaggio del GPS.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun observeStats() {
        viewLifecycleOwner.lifecycleScope.launch {
            TrackingRepository.stats.collect { st ->
                val distKm = st.distanceMeters / 1000.0
                tvDistance.text = String.format(Locale.ITALY, "%.2f", distKm)

                val slopeSign = if (st.currentSlopePercent > 0.5) "+" else ""
                tvSlopeVam.text = String.format(
                    Locale.ITALY,
                    "Pendenza: %s%.0f%%  •  VAM: %d m/h",
                    slopeSign, st.currentSlopePercent, st.vamMetersPerHour.toInt()
                )

                updateStartCompassLabel(st)
                updateReturnEtaLabel(st)

                val activeSec = st.movingSeconds
                val avgSpeed = if (activeSec > 0) distKm / (activeSec / 3600.0) else 0.0

                val activeCoach = TrackingRepository.activeCoachSession
                if (activeCoach != null) {
                    layoutActiveCoachBanner.visibility = View.VISIBLE
                    val fb = CoachEngine.evaluateLiveStatus(
                        session = activeCoach,
                        st = st,
                        activeSec = activeSec,
                        goalIdx = TrackingRepository.coachGoalIndex,
                        discomfortMode = TrackingRepository.coachDiscomfortMode,
                        cycleWeek = TrackingRepository.coachCycleWeek
                    )
                    tvActiveCoachStatus.setTextColor(ContextCompat.getColor(requireContext(), fb.colorRes))
                    tvActiveCoachStatus.text = fb.bannerSummary
                    progressActiveCoach.progress = fb.progressPct
                } else {
                    layoutActiveCoachBanner.visibility = View.GONE
                }

                tvInstSpeed.text = String.format(Locale.ITALY, "%.1f km/h", st.instantSpeedKmh)
                tvAvgSpeed.text = String.format(Locale.ITALY, "Media: %.1f km/h", avgSpeed)
                tvInstPace.text = formatPace(st.instantSpeedKmh)
                tvAvgPace.text = "Medio: ${formatPace(avgSpeed)}"

                tvGain.text = "${st.elevationGain.toInt()} m"
                tvLoss.text = "${st.elevationLoss.toInt()} m"
                tvAltitude.text = st.currentAltitude?.let { "Quota: ${it.toInt()} m" } ?: "Quota: -- m"
                tvAccuracy.text = st.accuracyMeters?.let { "GPS: ±${it.toInt()} m" } ?: "GPS: -- m"

                tvCalP1.text = "${st.caloriesP1} kcal"
                tvCalP2.text = "${st.caloriesP2} kcal"
                tvSteps.text = "${st.stepsCount}"
                tvWaypointsCount.text = "Segnapunti: ${st.waypointsCount}"

                tvTime.text = formatDuration(activeSec)
                tvTotalTimeSub.text = "Totale: ${formatDuration(st.elapsedSeconds)}"

                if (st.isTracking) {
                    btnStart.visibility = View.GONE
                    layoutActiveControls.visibility = View.VISIBLE
                    applyPocketLockState()
                    btnPause.text = if (st.isPaused) "▶ Riprendi" else "⏸ Pausa"
                } else {
                    btnStart.visibility = View.VISIBLE
                    layoutActiveControls.visibility = View.GONE
                }

                if (st.motionlessAlertTriggered && !safetyDialogShowing) {
                    safetyDialogShowing = true
                    showSafetyDialog(st)
                }
            }
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || !isAdded || view == null) return
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, lastAccel, 0, 3)
                hasAccel = true
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, lastMagnet, 0, 3)
                hasMagnet = true
            }
        }
        if (hasAccel && hasMagnet) {
            val r = FloatArray(9)
            val i = FloatArray(9)
            if (SensorManager.getRotationMatrix(r, i, lastAccel, lastMagnet)) {
                val orientation = FloatArray(3)
                SensorManager.getOrientation(r, orientation)
                deviceAzimuthDeg = ((Math.toDegrees(orientation[0].toDouble()) + 360.0) % 360.0).toFloat()
                updateStartCompassLabel(TrackingRepository.stats.value)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun updateStartCompassLabel(st: LiveStats) {
        if (!isAdded || view == null) return
        val sLat = st.startLat
        val sLon = st.startLon
        val cLat = st.currentLat
        val cLon = st.currentLon
        if (sLat == null || sLon == null || cLat == null || cLon == null) {
            tvStartCompass.text = "🧭 Start: in attesa posizione GPS"
            return
        }
        val results = FloatArray(2)
        Location.distanceBetween(cLat, cLon, sLat, sLon, results)
        val distToStartM = results[0]
        if (distToStartM < 15f) {
            tvStartCompass.text = "🧭 Sei al punto di partenza (${distToStartM.toInt()} m)"
            return
        }
        val bearingToStart = (results[1] + 360f) % 360f
        val relAngle = (bearingToStart - deviceAzimuthDeg + 360f) % 360f
        val arrow = when {
            relAngle < 22.5f || relAngle >= 337.5f -> "⬆️"
            relAngle < 67.5f -> "↗️"
            relAngle < 112.5f -> "➡️"
            relAngle < 157.5f -> "↘️"
            relAngle < 202.5f -> "⬇️"
            relAngle < 247.5f -> "↙️"
            relAngle < 292.5f -> "⬅️"
            else -> "↖️"
        }
        val distStr = if (distToStartM >= 1000f) String.format(Locale.ITALY, "%.2f km", distToStartM / 1000f) else "${distToStartM.toInt()} m"
        tvStartCompass.text = "🧭 Ritorno allo Start: $arrow $distStr"
    }

    private fun updateReturnEtaLabel(st: LiveStats) {
        if (!isAdded || view == null) return
        val firstEle = TrackingRepository.getTrackPointsSnapshot().firstOrNull()?.ele
        val est = ReturnEstimator.estimateReturn(st, firstEle)
        tvReturnEta.text = when {
            !est.hasValidRoute -> "🕒 ${est.nowTimeStr}  •  🏠 Tocca per orario e rientro"
            est.isAtStart -> "🕒 ${est.nowTimeStr}  •  🏠 Sei già allo Start"
            else -> "🕒 ${est.nowTimeStr}  •  🏠 Rientro Start: ~${est.etaTimeStr} (+${est.estimatedReturnMinutes}')"
        }
    }

    private fun showSafetyDialog(st: LiveStats) {
        val host = activity as? MainActivity
        AlertDialog.Builder(requireContext())
            .setTitle("🆘 Controllo Sicurezza")
            .setMessage("Nessun movimento rilevato da 15 minuti. È tutto ok?")
            .setCancelable(false)
            .setPositiveButton("Sì, tutto ok") { _, _ ->
                safetyDialogShowing = false
                host?.launchTrackingService(LocationTrackingService.ACTION_ACK_SAFETY)
            }
            .setNegativeButton("Invia SMS Posizione") { _, _ ->
                safetyDialogShowing = false
                host?.launchTrackingService(LocationTrackingService.ACTION_ACK_SAFETY)
                sendEmergencySms(st)
            }
            .show()
    }

    private fun sendEmergencySms(st: LiveStats) {
        val lat = st.currentLat ?: 0.0
        val lon = st.currentLon ?: 0.0
        val alt = st.currentAltitude?.toInt() ?: 0
        val body = "TrekTrack SOS: sono fermo a queste coordinate GPS: https://maps.google.com/?q=$lat,$lon (Quota ${alt}m)"
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${TrackingRepository.emergencyPhone}")).apply {
            putExtra("sms_body", body)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(requireContext(), "Impossibile aprire l'app SMS.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatPace(speedKmh: Double): String {
        if (speedKmh < 0.4) return "--'--\"/km"
        val secPerKm = (3600.0 / speedKmh).toInt()
        return String.format("%d'%02d\"/km", secPerKm / 60, secPerKm % 60)
    }

    private fun formatDuration(sec: Long): String {
        return String.format("%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)
    }
}
