package com.trektrack.gps

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var viewTracker: ScrollView
    private lateinit var viewHistory: ScrollView
    private lateinit var viewProfile: ScrollView

    private lateinit var tabTracker: Button
    private lateinit var tabHistory: Button
    private lateinit var tabProfile: Button

    private lateinit var tvDistance: TextView
    private lateinit var tvSlopeVam: TextView
    private lateinit var tvStartCompass: TextView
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
    private lateinit var tvGpsBadge: TextView

    private lateinit var btnStart: Button
    private lateinit var layoutActiveControls: LinearLayout
    private lateinit var layoutMainActionButtons: LinearLayout
    private lateinit var btnAddWaypoint: Button
    private lateinit var btnPocketLock: Button
    private lateinit var btnPause: Button
    private lateinit var btnSaveWorkout: Button
    private lateinit var btnReset: Button

    private lateinit var tvTotalSummary: TextView
    private lateinit var tvRecordsSummary: TextView
    private lateinit var historyContainer: LinearLayout

    private lateinit var switchAutoPause: SwitchCompat
    private lateinit var switchVoice: SwitchCompat
    private lateinit var spinnerVoiceInterval: Spinner
    private lateinit var switchSafetyAlert: SwitchCompat
    private lateinit var etEmergencyPhone: EditText

    private lateinit var etP1Name: EditText
    private lateinit var spinnerP1Sex: Spinner
    private lateinit var etP1Age: EditText
    private lateinit var etP1Weight: EditText
    private lateinit var etP1Height: EditText
    private lateinit var etP1Pack: EditText

    private lateinit var switchCouple: SwitchCompat
    private lateinit var layoutP2Fields: LinearLayout
    private lateinit var etP2Name: EditText
    private lateinit var spinnerP2Sex: Spinner
    private lateinit var etP2Age: EditText
    private lateinit var etP2Weight: EditText
    private lateinit var etP2Height: EditText
    private lateinit var etP2Pack: EditText

    private lateinit var tvBmrInfo: TextView

    private var isPocketLocked = false
    private var safetyDialogShowing = false

    // Sensori bussola per direzione Start
    private var sensorManager: SensorManager? = null
    private var accelSensor: Sensor? = null
    private var magnetSensor: Sensor? = null
    private val lastAccel = FloatArray(3)
    private val lastMagnet = FloatArray(3)
    private var hasAccel = false
    private var hasMagnet = false
    private var deviceAzimuthDeg = 0f

    private val foregroundPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        if (fineGranted) {
            checkBackgroundLocationAndBattery()
        } else {
            Toast.makeText(this, "Permesso GPS preciso necessario.", Toast.LENGTH_LONG).show()
        }
    }

    private val backgroundPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        launchTrackingService(LocationTrackingService.ACTION_START)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        TrackingRepository.loadSettingsAndHistory(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        magnetSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        bindViews()
        setupProfileInputs()
        observeTrackingStats()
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

    private fun bindViews() {
        viewTracker = findViewById(R.id.viewTracker)
        viewHistory = findViewById(R.id.viewHistory)
        viewProfile = findViewById(R.id.viewProfile)

        tabTracker = findViewById(R.id.tabTracker)
        tabHistory = findViewById(R.id.tabHistory)
        tabProfile = findViewById(R.id.tabProfile)

        tvDistance = findViewById(R.id.tvDistance)
        tvSlopeVam = findViewById(R.id.tvSlopeVam)
        tvStartCompass = findViewById(R.id.tvStartCompass)
        tvInstSpeed = findViewById(R.id.tvInstSpeed)
        tvAvgSpeed = findViewById(R.id.tvAvgSpeed)
        tvInstPace = findViewById(R.id.tvInstPace)
        tvAvgPace = findViewById(R.id.tvAvgPace)
        tvGain = findViewById(R.id.tvGain)
        tvLoss = findViewById(R.id.tvLoss)
        tvAltitude = findViewById(R.id.tvAltitude)
        tvAccuracy = findViewById(R.id.tvAccuracy)
        tvCalP1Label = findViewById(R.id.tvCalP1Label)
        tvCalP1 = findViewById(R.id.tvCalP1)
        cardCalP2 = findViewById(R.id.cardCalP2)
        tvCalP2Label = findViewById(R.id.tvCalP2Label)
        tvCalP2 = findViewById(R.id.tvCalP2)
        tvSteps = findViewById(R.id.tvSteps)
        tvWaypointsCount = findViewById(R.id.tvWaypointsCount)
        tvTime = findViewById(R.id.tvTime)
        tvTotalTimeSub = findViewById(R.id.tvTotalTimeSub)
        tvGpsBadge = findViewById(R.id.tvGpsBadge)

        btnStart = findViewById(R.id.btnStart)
        layoutActiveControls = findViewById(R.id.layoutActiveControls)
        layoutMainActionButtons = findViewById(R.id.layoutMainActionButtons)
        btnAddWaypoint = findViewById(R.id.btnAddWaypoint)
        btnPocketLock = findViewById(R.id.btnPocketLock)
        btnPause = findViewById(R.id.btnPause)
        btnSaveWorkout = findViewById(R.id.btnSaveWorkout)
        btnReset = findViewById(R.id.btnReset)

        tvTotalSummary = findViewById(R.id.tvTotalSummary)
        tvRecordsSummary = findViewById(R.id.tvRecordsSummary)
        historyContainer = findViewById(R.id.historyContainer)

        switchAutoPause = findViewById(R.id.switchAutoPause)
        switchVoice = findViewById(R.id.switchVoice)
        spinnerVoiceInterval = findViewById(R.id.spinnerVoiceInterval)
        switchSafetyAlert = findViewById(R.id.switchSafetyAlert)
        etEmergencyPhone = findViewById(R.id.etEmergencyPhone)

        etP1Name = findViewById(R.id.etP1Name)
        spinnerP1Sex = findViewById(R.id.spinnerP1Sex)
        etP1Age = findViewById(R.id.etP1Age)
        etP1Weight = findViewById(R.id.etP1Weight)
        etP1Height = findViewById(R.id.etP1Height)
        etP1Pack = findViewById(R.id.etP1Pack)

        switchCouple = findViewById(R.id.switchCouple)
        layoutP2Fields = findViewById(R.id.layoutP2Fields)
        etP2Name = findViewById(R.id.etP2Name)
        spinnerP2Sex = findViewById(R.id.spinnerP2Sex)
        etP2Age = findViewById(R.id.etP2Age)
        etP2Weight = findViewById(R.id.etP2Weight)
        etP2Height = findViewById(R.id.etP2Height)
        etP2Pack = findViewById(R.id.etP2Pack)

        tvBmrInfo = findViewById(R.id.tvBmrInfo)

        tabTracker.setOnClickListener { switchTab(0) }
        tabHistory.setOnClickListener { switchTab(1) }
        tabProfile.setOnClickListener { switchTab(2) }

        btnStart.setOnClickListener { requestPermissionsAndStart() }

        btnAddWaypoint.setOnClickListener { promptAddWaypoint() }

        btnPocketLock.setOnClickListener {
            isPocketLocked = !isPocketLocked
            applyPocketLockState()
        }

        btnPause.setOnClickListener {
            val isPaused = TrackingRepository.stats.value.isPaused
            val action = if (isPaused) LocationTrackingService.ACTION_RESUME else LocationTrackingService.ACTION_PAUSE
            launchTrackingService(action)
        }

        btnSaveWorkout.setOnClickListener {
            val saved = TrackingRepository.saveCurrentWorkout(this)
            if (saved != null) {
                isPocketLocked = false
                Toast.makeText(this, "Uscita salvata nello Storico con profilo altimetrico!", Toast.LENGTH_LONG).show()
                launchTrackingService(LocationTrackingService.ACTION_STOP)
                switchTab(1)
            } else {
                Toast.makeText(this, "Percorso troppo breve per essere salvato.", Toast.LENGTH_SHORT).show()
            }
        }

        btnReset.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Azzera senza salvare?")
                .setMessage("Vuoi cancellare i dati della camminata in corso senza salvarli?")
                .setPositiveButton("Sì, azzera") { _, _ ->
                    isPocketLocked = false
                    launchTrackingService(LocationTrackingService.ACTION_STOP)
                }
                .setNegativeButton("Annulla", null)
                .show()
        }
    }

    private fun applyPocketLockState() {
        if (isPocketLocked) {
            btnPocketLock.text = "🔒 Sblocca Tasti"
            layoutMainActionButtons.visibility = View.GONE
            Toast.makeText(this, "Tasti Pausa/Azzera bloccati (modalità tasca).", Toast.LENGTH_SHORT).show()
        } else {
            btnPocketLock.text = "🔓 Blocca Tasti"
            layoutMainActionButtons.visibility = View.VISIBLE
        }
    }

    private fun promptAddWaypoint() {
        val input = EditText(this).apply {
            hint = "Es. Fontana, Bivio, Rifugio..."
            setPadding(36, 24, 36, 24)
        }
        AlertDialog.Builder(this)
            .setTitle("📍 Segna Punto GPX")
            .setMessage("Inserisci un nome per questo punto sulla mappa GPX:")
            .setView(input)
            .setPositiveButton("Salva Punto") { _, _ ->
                val label = input.text.toString().trim().ifEmpty {
                    "Punto #${TrackingRepository.stats.value.waypointsCount + 1}"
                }
                if (TrackingRepository.addCustomWaypoint(label)) {
                    Toast.makeText(this, "Segnapunto '$label' registrato!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Attendi il fissaggio del GPS.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun switchTab(index: Int) {
        saveProfileFromUI()
        viewTracker.visibility = if (index == 0) View.VISIBLE else View.GONE
        viewHistory.visibility = if (index == 1) View.VISIBLE else View.GONE
        viewProfile.visibility = if (index == 2) View.VISIBLE else View.GONE

        tabTracker.setTextColor(getColor(if (index == 0) R.color.primary else R.color.text_muted))
        tabHistory.setTextColor(getColor(if (index == 1) R.color.primary else R.color.text_muted))
        tabProfile.setTextColor(getColor(if (index == 2) R.color.primary else R.color.text_muted))

        if (index == 1) renderHistoryList()
        if (index == 2) updateBmrLabel()
    }

    private fun setupProfileInputs() {
        val sexOptions = listOf("Uomo", "Donna")
        spinnerP1Sex.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, sexOptions)
        spinnerP2Sex.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, sexOptions)

        val voiceModes = listOf("Ogni 1 km", "Ogni 15 minuti", "Ogni 30 minuti")
        spinnerVoiceInterval.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voiceModes)

        switchAutoPause.isChecked = TrackingRepository.autoPauseEnabled
        switchVoice.isChecked = TrackingRepository.voiceAlertsEnabled
        spinnerVoiceInterval.setSelection(TrackingRepository.voiceIntervalMode.coerceIn(0, 2))
        switchSafetyAlert.isChecked = TrackingRepository.safetyAlertEnabled
        etEmergencyPhone.setText(TrackingRepository.emergencyPhone)

        val p1 = TrackingRepository.profile1
        etP1Name.setText(p1.name)
        spinnerP1Sex.setSelection(if (p1.sex == "M") 0 else 1)
        etP1Age.setText(p1.age.toString())
        etP1Weight.setText(p1.weightKg.toString())
        etP1Height.setText(p1.heightCm.toString())
        etP1Pack.setText(p1.packKg.toString())

        val p2 = TrackingRepository.profile2
        etP2Name.setText(p2.name)
        spinnerP2Sex.setSelection(if (p2.sex == "M") 0 else 1)
        etP2Age.setText(p2.age.toString())
        etP2Weight.setText(p2.weightKg.toString())
        etP2Height.setText(p2.heightCm.toString())
        etP2Pack.setText(p2.packKg.toString())

        switchCouple.isChecked = TrackingRepository.isCoupleMode
        layoutP2Fields.visibility = if (TrackingRepository.isCoupleMode) View.VISIBLE else View.GONE
        switchCouple.setOnCheckedChangeListener { _, isChecked ->
            layoutP2Fields.visibility = if (isChecked) View.VISIBLE else View.GONE
            saveProfileFromUI()
            updateBmrLabel()
        }

        updateBmrLabel()

        findViewById<Button>(R.id.btnSaveProfile).setOnClickListener {
            saveProfileFromUI()
            updateBmrLabel()
            Toast.makeText(this, "Impostazioni e profili salvati!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveProfileFromUI() {
        val p1 = UserProfile(
            name = etP1Name.text.toString().trim().ifEmpty { "Io" },
            sex = if (spinnerP1Sex.selectedItemPosition == 0) "M" else "F",
            age = etP1Age.text.toString().toIntOrNull() ?: 55,
            weightKg = etP1Weight.text.toString().toDoubleOrNull() ?: 78.0,
            heightCm = etP1Height.text.toString().toIntOrNull() ?: 175,
            packKg = etP1Pack.text.toString().toDoubleOrNull() ?: 0.0
        )
        val p2 = UserProfile(
            name = etP2Name.text.toString().trim().ifEmpty { "Moglie" },
            sex = if (spinnerP2Sex.selectedItemPosition == 0) "M" else "F",
            age = etP2Age.text.toString().toIntOrNull() ?: 52,
            weightKg = etP2Weight.text.toString().toDoubleOrNull() ?: 62.0,
            heightCm = etP2Height.text.toString().toIntOrNull() ?: 165,
            packKg = etP2Pack.text.toString().toDoubleOrNull() ?: 0.0
        )
        TrackingRepository.saveProfiles(
            context = this,
            p1 = p1,
            p2 = p2,
            couple = switchCouple.isChecked,
            voice = switchVoice.isChecked,
            voiceMode = spinnerVoiceInterval.selectedItemPosition,
            autoPause = switchAutoPause.isChecked,
            safety = switchSafetyAlert.isChecked,
            phone = etEmergencyPhone.text.toString().trim()
        )
        updateCoupleCardsVisibility()
    }

    private fun updateCoupleCardsVisibility() {
        tvCalP1Label.text = "🔥 Calorie ${TrackingRepository.profile1.name}"
        tvCalP2Label.text = "🔥 Calorie ${TrackingRepository.profile2.name}"
        cardCalP2.visibility = if (TrackingRepository.isCoupleMode) View.VISIBLE else View.GONE
    }

    private fun updateBmrLabel() {
        val bmr1 = TrackingRepository.profile1.calculateBMR().toInt()
        val bmr2 = TrackingRepository.profile2.calculateBMR().toInt()
        val p2Str = if (TrackingRepository.isCoupleMode) " | ${TrackingRepository.profile2.name}: $bmr2 kcal/g" else ""
        tvBmrInfo.text = "Metabolismo Basale (Mifflin-St Jeor):\n" +
                "${TrackingRepository.profile1.name}: $bmr1 kcal/g$p2Str\n" +
                "Barometro: ${if (sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE) != null) "Attivo (fusione GPS+Pressione)" else "Non presente sul dispositivo (solo GPS)"}"
    }

    private fun renderHistoryList() {
        historyContainer.removeAllViews()
        val list = TrackingRepository.getHistory()

        val totKm = list.sumOf { it.distanceKm }
        val totGain = list.sumOf { it.gainMeters }
        val totSteps = list.sumOf { it.steps }
        val totCal1 = list.sumOf { it.p1Kcal }

        tvTotalSummary.text = String.format(
            Locale.ITALY,
            "Uscite: %d  |  Totale: %.1f km  |  D+: %d m\nPassi: %d  |  Calorie %s: %d kcal",
            list.size, totKm, totGain, totSteps, TrackingRepository.profile1.name, totCal1
        )

        if (list.isNotEmpty()) {
            val maxDist = list.maxOf { it.distanceKm }
            val maxGain = list.maxOf { it.gainMeters }
            val maxCal = list.maxOf { it.p1Kcal }
            tvRecordsSummary.visibility = View.VISIBLE
            tvRecordsSummary.text = String.format(
                Locale.ITALY,
                "🏆 RECORD PERSONALI:  Dist. max: %.2f km  •  D+ max: %d m  •  Calorie max: %d kcal",
                maxDist, maxGain, maxCal
            )
        } else {
            tvRecordsSummary.visibility = View.GONE
        }

        if (list.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Nessuna camminata salvata.\nAl termine di un'uscita premi '💾 Salva Uscita'."
                setTextColor(getColor(R.color.text_muted))
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setPadding(0, 48, 0, 0)
            }
            historyContainer.addView(emptyTv)
            return
        }

        val inflater = LayoutInflater.from(this)
        for (item in list) {
            val card = inflater.inflate(R.layout.item_workout_history, historyContainer, false)
            card.findViewById<TextView>(R.id.tvHistDate).text = "📅 ${item.dateLabel}"
            card.findViewById<TextView>(R.id.tvHistMain).text = String.format(
                Locale.ITALY,
                "%.2f km  •  D+ %d m / D- %d m  •  %d passi",
                item.distanceKm, item.gainMeters, item.lossMeters, item.steps
            )

            val activeSec = if (item.movingSeconds > 0) item.movingSeconds else item.durationSeconds
            val h = activeSec / 3600
            val m = (activeSec % 3600) / 60
            val avgKmh = if (activeSec > 0) item.distanceKm / (activeSec / 3600.0) else 0.0
            val calText = if (item.coupleEnabled) {
                "${item.p1Name}: ${item.p1Kcal} kcal | ${item.p2Name}: ${item.p2Kcal} kcal"
            } else {
                "${item.p1Name}: ${item.p1Kcal} kcal"
            }
            card.findViewById<TextView>(R.id.tvHistSub).text = String.format(
                Locale.ITALY,
                "⏱️ %02dh %02dm (%.1f km/h)  •  🔥 %s",
                h, m, avgKmh, calText
            )

            // Profilo altimetrico vettoriale
            val chartLayout = card.findViewById<LinearLayout>(R.id.layoutElevationChart)
            val chartHolder = card.findViewById<FrameLayout>(R.id.chartHolder)
            val tvRange = card.findViewById<TextView>(R.id.tvChartRange)
            if (item.altitudeProfile.size >= 2) {
                chartLayout.visibility = View.VISIBLE
                val minEle = item.altitudeProfile.min().toInt()
                val maxEle = item.altitudeProfile.max().toInt()
                tvRange.text = "⛰️ Profilo Altimetrico: Min ${minEle}m  →  Max ${maxEle}m (Δ ${maxEle - minEle}m)"
                chartHolder.removeAllViews()
                chartHolder.addView(ElevationChartView(this, item.altitudeProfile))
            } else {
                chartLayout.visibility = View.GONE
            }

            val btnGpx = card.findViewById<Button>(R.id.btnShareGpx)
            if (item.gpxFileName != null) {
                btnGpx.visibility = View.VISIBLE
                btnGpx.setOnClickListener { shareGpxFile(item.gpxFileName) }
            } else {
                btnGpx.visibility = View.GONE
            }

            card.findViewById<Button>(R.id.btnDeleteHist).setOnClickListener {
                TrackingRepository.deleteWorkout(this, item.id)
                renderHistoryList()
            }

            historyContainer.addView(card)
        }
    }

    private fun shareGpxFile(fileName: String) {
        try {
            val file = File(File(filesDir, "gpx"), fileName)
            if (!file.exists()) {
                Toast.makeText(this, "File GPX non trovato.", Toast.LENGTH_SHORT).show()
                return
            }
            val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/gpx+xml"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Esporta tracciato GPX"))
        } catch (e: Exception) {
            Toast.makeText(this, "Errore condivisione GPX: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestPermissionsAndStart() {
        saveProfileFromUI()

        val permsToRequest = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            permsToRequest.add(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val allGranted = permsToRequest.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        if (allGranted) {
            checkBackgroundLocationAndBattery()
        } else {
            foregroundPermissionLauncher.launch(permsToRequest.toTypedArray())
        }
    }

    private fun checkBackgroundLocationAndBattery() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bgGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

            if (!bgGranted) {
                AlertDialog.Builder(this)
                    .setTitle("Tracciamento a schermo spento")
                    .setMessage("Seleziona 'Consenti sempre' nella schermata successiva per garantire il tracciamento continuo anche a schermo spento.")
                    .setPositiveButton("Continua") { _, _ ->
                        backgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                    .setNegativeButton("Salta") { _, _ ->
                        launchTrackingService(LocationTrackingService.ACTION_START)
                    }
                    .show()
                return
            }
        }
        askIgnoreBatteryOptimizationsIfNeeded()
        launchTrackingService(LocationTrackingService.ACTION_START)
    }

    private fun askIgnoreBatteryOptimizationsIfNeeded() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (_: Exception) {}
        }
    }

    private fun launchTrackingService(action: String) {
        val intent = Intent(this, LocationTrackingService::class.java).apply {
            this.action = action
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && action == LocationTrackingService.ACTION_START) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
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
        val distStr = if (distToStartM >= 1000f) {
            String.format(Locale.ITALY, "%.2f km", distToStartM / 1000f)
        } else {
            "${distToStartM.toInt()} m"
        }
        tvStartCompass.text = "🧭 Ritorno allo Start: $arrow $distStr"
    }

    private fun formatPace(speedKmh: Double): String {
        if (speedKmh < 0.4) return "--'--\"/km"
        val secPerKm = (3600.0 / speedKmh).toInt()
        val pMin = secPerKm / 60
        val pSec = secPerKm % 60
        return String.format("%d'%02d\"/km", pMin, pSec)
    }

    private fun observeTrackingStats() {
        updateCoupleCardsVisibility()
        lifecycleScope.launch {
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

                // Velocità e Passo (Istantaneo in grande + Medio sotto)
                val activeSec = if (st.movingSeconds > 0) st.movingSeconds else st.elapsedSeconds
                val avgSpeed = if (activeSec > 0) distKm / (activeSec / 3600.0) else 0.0

                tvInstSpeed.text = String.format(Locale.ITALY, "%.1f km/h", st.instantSpeedKmh)
                tvAvgSpeed.text = String.format(Locale.ITALY, "Media: %.1f km/h", avgSpeed)

                tvInstPace.text = formatPace(st.instantSpeedKmh)
                tvAvgPace.text = "Medio: ${formatPace(avgSpeed)}"

                tvGain.text = "${st.elevationGain.toInt()} m"
                tvLoss.text = "${st.elevationLoss.toInt()} m"
                tvAltitude.text = st.currentAltitude?.let { "Quota: ${it.toInt()} m" } ?: "Quota: -- m"
                tvAccuracy.text = st.accuracyMeters?.let { "Precisione: ±${it.toInt()} m" } ?: "Precisione: -- m"

                tvCalP1.text = "${st.caloriesP1} kcal"
                tvCalP2.text = "${st.caloriesP2} kcal"
                tvSteps.text = "${st.stepsCount}"
                tvWaypointsCount.text = "Segnapunti GPX: ${st.waypointsCount}"

                tvTime.text = formatDuration(activeSec)
                tvTotalTimeSub.text = "Totale: ${formatDuration(st.elapsedSeconds)}"

                if (st.isTracking) {
                    btnStart.visibility = View.GONE
                    layoutActiveControls.visibility = View.VISIBLE
                    applyPocketLockState()
                    btnPause.text = if (st.isPaused) "▶ Riprendi" else "⏸ Pausa"
                    tvGpsBadge.text = when {
                        st.isPaused -> "● IN PAUSA"
                        st.isAutoPaused -> "● AUTO-PAUSA"
                        else -> "● GPS ATTIVO"
                    }
                } else {
                    btnStart.visibility = View.VISIBLE
                    layoutActiveControls.visibility = View.GONE
                    tvGpsBadge.text = "● GPS PRONTO"
                }

                // Dialogo sicurezza sosta involontaria
                if (st.motionlessAlertTriggered && !safetyDialogShowing) {
                    safetyDialogShowing = true
                    showSafetyDialog(st)
                }
            }
        }
    }

    private fun showSafetyDialog(st: LiveStats) {
        AlertDialog.Builder(this)
            .setTitle("🆘 Controllo Sicurezza")
            .setMessage("Nessun movimento rilevato da 15 minuti. È tutto ok?")
            .setCancelable(false)
            .setPositiveButton("Sì, tutto ok") { _, _ ->
                safetyDialogShowing = false
                launchTrackingService(LocationTrackingService.ACTION_ACK_SAFETY)
            }
            .setNegativeButton("Invia SMS Posizione") { _, _ ->
                safetyDialogShowing = false
                launchTrackingService(LocationTrackingService.ACTION_ACK_SAFETY)
                sendEmergencySms(st)
            }
            .show()
    }

    private fun sendEmergencySms(st: LiveStats) {
        val lat = st.currentLat ?: 0.0
        val lon = st.currentLon ?: 0.0
        val alt = st.currentAltitude?.toInt() ?: 0
        val body = "TrekTrack SOS: sono fermo a queste coordinate GPS: https://maps.google.com/?q=$lat,$lon (Quota ${alt}m)"
        val smsUri = Uri.parse("smsto:${TrackingRepository.emergencyPhone}")
        val intent = Intent(Intent.ACTION_SENDTO, smsUri).apply {
            putExtra("sms_body", body)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Impossibile aprire l'app SMS.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatDuration(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return String.format("%02d:%02d:%02d", h, m, s)
    }

    // Grafico vettoriale nativo del profilo altimetrico
    private class ElevationChartView(context: Context, private val points: List<Float>) : View(context) {
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#10B981")
            strokeWidth = 5f
            style = Paint.Style.STROKE
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#3310B981")
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (points.size < 2) return
            val w = width.toFloat()
            val h = height.toFloat()
            val pad = 8f
            val minV = points.min()
            val maxV = points.max()
            val span = (maxV - minV).coerceAtLeast(1f)

            val strokePath = Path()
            val fillPath = Path()

            points.forEachIndexed { idx, ele ->
                val x = pad + (idx.toFloat() / (points.size - 1)) * (w - 2 * pad)
                val norm = (ele - minV) / span
                val y = (h - pad) - norm * (h - 2 * pad)
                if (idx == 0) {
                    strokePath.moveTo(x, y)
                    fillPath.moveTo(x, h - pad)
                    fillPath.lineTo(x, y)
                } else {
                    strokePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(w - pad, h - pad)
            fillPath.close()

            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(strokePath, linePaint)
        }
    }
}
