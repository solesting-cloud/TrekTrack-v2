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
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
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
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.InputStream
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var viewTracker: View
    private lateinit var viewMap: LinearLayout
    private lateinit var viewCoach: LinearLayout
    private lateinit var viewHistory: ScrollView
    private lateinit var viewProfile: ScrollView

    private lateinit var tabTracker: Button
    private lateinit var tabMap: Button
    private lateinit var tabCoach: Button
    private lateinit var tabHistory: Button
    private lateinit var tabProfile: Button

    private lateinit var layoutActiveCoachBanner: LinearLayout
    private lateinit var tvActiveCoachStatus: TextView
    private lateinit var btnClearActiveCoach: TextView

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

    // Componenti Mappa CAI & Multi-Cartina
    private var osmMapView: MapView? = null
    private lateinit var btnToggleCaiLayer: Button
    private lateinit var btnDownloadOfflineMap: Button
    private lateinit var btnLoadGpxRoute: Button
    private lateinit var btnCenterGps: Button
    private lateinit var btnClearMapCache: Button
    private lateinit var tvMapStatus: TextView

    private var caiTilesOverlay: TilesOverlay? = null
    private var caiLayerActive = true
    private var followGpsOnMap = true
    private var liveTrackLine: Polyline? = null
    private var referenceGpxLine: Polyline? = null
    private var userMarker: Marker? = null
    private var hasCenteredMapOnce = false
    private val waypointMarkers = mutableListOf<Marker>()
    private val referenceMarkers = mutableListOf<Marker>()

    // Componenti Coach v3.6.1
    private lateinit var tvCoachGoalHeader: TextView
    private lateinit var btnCoachInjury: Button
    private lateinit var btnOpenCoachConfig: Button
    private lateinit var tvWeeklyCoachProgress: TextView
    private lateinit var tvRecoveryStatus: TextView
    private lateinit var coachSessionsContainer: LinearLayout

    // Componenti Storico & Statistiche Temporali
    private lateinit var btnStatWeek: Button
    private lateinit var btnStatMonth: Button
    private lateinit var btnStatYear: Button
    private lateinit var btnStatAll: Button
    private lateinit var tvTotalSummary: TextView
    private lateinit var tvPeriodAnalytics: TextView
    private lateinit var tvRecordsSummary: TextView
    private lateinit var historyContainer: LinearLayout
    private var historyPeriodIndex = 0 // 0 = Settimana, 1 = Mese, 2 = Anno, 3 = Tutto

    // Componenti Profili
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

    private var sensorManager: SensorManager? = null
    private var accelSensor: Sensor? = null
    private var magnetSensor: Sensor? = null
    private val lastAccel = FloatArray(3)
    private val lastMagnet = FloatArray(3)
    private var hasAccel = false
    private var hasMagnet = false
    private var deviceAzimuthDeg = 0f

    private data class ParsedGpxWaypoint(val point: GeoPoint, val name: String, val ele: Double?)
    private data class ParsedGpxData(val points: List<GeoPoint>, val waypoints: List<ParsedGpxWaypoint>)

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

    private val gpxPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            loadExternalGpxOntoMap(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            val osmPrefs = applicationContext.getSharedPreferences("osmdroid_prefs", Context.MODE_PRIVATE)
            val osmCfg = Configuration.getInstance()
            osmCfg.load(applicationContext, osmPrefs)
            osmCfg.userAgentValue = "TrekTrackGPS/3.6.1 (Android; PersonalHikingApp)"
            val basePath = File(filesDir, "osmdroid")
            if (!basePath.exists()) basePath.mkdirs()
            osmCfg.osmdroidBasePath = basePath
            val tileCache = File(basePath, "tiles")
            if (!tileCache.exists()) tileCache.mkdirs()
            osmCfg.osmdroidTileCache = tileCache
        } catch (_: Exception) {}

        setContentView(R.layout.activity_main)

        TrackingRepository.loadSettingsAndHistory(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        magnetSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        bindViews()
        try {
            setupOsmMap()
        } catch (e: Exception) {
            Toast.makeText(this, "Avviso mappa: ${e.message}", Toast.LENGTH_SHORT).show()
        }
        setupCoachInputs()
        setupHistoryFilters()
        setupProfileInputs()
        observeTrackingStats()
    }

    override fun onResume() {
        super.onResume()
        try { osmMapView?.onResume() } catch (_: Exception) {}
        accelSensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        magnetSensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun onPause() {
        super.onPause()
        try { osmMapView?.onPause() } catch (_: Exception) {}
        sensorManager?.unregisterListener(this)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun bindViews() {
        viewTracker = findViewById(R.id.viewTracker)
        viewMap = findViewById(R.id.viewMap)
        viewCoach = findViewById(R.id.viewCoach)
        viewHistory = findViewById(R.id.viewHistory)
        viewProfile = findViewById(R.id.viewProfile)

        tabTracker = findViewById(R.id.tabTracker)
        tabMap = findViewById(R.id.tabMap)
        tabCoach = findViewById(R.id.tabCoach)
        tabHistory = findViewById(R.id.tabHistory)
        tabProfile = findViewById(R.id.tabProfile)

        layoutActiveCoachBanner = findViewById(R.id.layoutActiveCoachBanner)
        tvActiveCoachStatus = findViewById(R.id.tvActiveCoachStatus)
        btnClearActiveCoach = findViewById(R.id.btnClearActiveCoach)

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

        osmMapView = findViewById(R.id.osmMapView)
        btnToggleCaiLayer = findViewById(R.id.btnToggleCaiLayer)
        btnDownloadOfflineMap = findViewById(R.id.btnDownloadOfflineMap)
        btnLoadGpxRoute = findViewById(R.id.btnLoadGpxRoute)
        btnCenterGps = findViewById(R.id.btnCenterGps)
        btnClearMapCache = findViewById(R.id.btnClearMapCache)
        tvMapStatus = findViewById(R.id.tvMapStatus)

        tvCoachGoalHeader = findViewById(R.id.tvCoachGoalHeader)
        btnCoachInjury = findViewById(R.id.btnCoachInjury)
        btnOpenCoachConfig = findViewById(R.id.btnOpenCoachConfig)
        tvWeeklyCoachProgress = findViewById(R.id.tvWeeklyCoachProgress)
        tvRecoveryStatus = findViewById(R.id.tvRecoveryStatus)
        coachSessionsContainer = findViewById(R.id.coachSessionsContainer)

        btnStatWeek = findViewById(R.id.btnStatWeek)
        btnStatMonth = findViewById(R.id.btnStatMonth)
        btnStatYear = findViewById(R.id.btnStatYear)
        btnStatAll = findViewById(R.id.btnStatAll)
        tvTotalSummary = findViewById(R.id.tvTotalSummary)
        tvPeriodAnalytics = findViewById(R.id.tvPeriodAnalytics)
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
        tabMap.setOnClickListener { switchTab(1) }
        tabCoach.setOnClickListener { switchTab(2) }
        tabHistory.setOnClickListener { switchTab(3) }
        tabProfile.setOnClickListener { switchTab(4) }

        tvActiveCoachStatus.setOnClickListener {
            if (TrackingRepository.stats.value.isTracking && TrackingRepository.activeCoachSession != null) {
                launchTrackingService(LocationTrackingService.ACTION_COACH_STATUS)
                Toast.makeText(this, "🔊 Aggiornamento vocale Coach...", Toast.LENGTH_SHORT).show()
            }
        }

        btnClearActiveCoach.setOnClickListener {
            TrackingRepository.activeCoachSession = null
            layoutActiveCoachBanner.visibility = View.GONE
        }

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
                layoutActiveCoachBanner.visibility = View.GONE
                Toast.makeText(this, "Uscita salvata nello Storico!", Toast.LENGTH_LONG).show()
                launchTrackingService(LocationTrackingService.ACTION_STOP)
                switchTab(3)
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

    private fun setupHistoryFilters() {
        btnStatWeek.setOnClickListener { selectHistoryPeriod(0) }
        btnStatMonth.setOnClickListener { selectHistoryPeriod(1) }
        btnStatYear.setOnClickListener { selectHistoryPeriod(2) }
        btnStatAll.setOnClickListener { selectHistoryPeriod(3) }
    }

    private fun selectHistoryPeriod(periodIdx: Int) {
        historyPeriodIndex = periodIdx
        val btns = listOf(btnStatWeek, btnStatMonth, btnStatYear, btnStatAll)
        btns.forEachIndexed { idx, b ->
            if (idx == periodIdx) {
                b.backgroundTintList = ContextCompat.getColorStateList(this, R.color.primary)
                b.setTextColor(Color.parseColor("#064E3B"))
            } else {
                b.backgroundTintList = ContextCompat.getColorStateList(this, R.color.surface_light)
                b.setTextColor(getColor(R.color.text_white))
            }
        }
        renderHistoryList()
    }

    private fun setupCoachInputs() {
        btnOpenCoachConfig.setOnClickListener { showCoachConfigDialog() }
        btnCoachInjury.setOnClickListener { showDiscomfortDialog() }
    }

    private fun showDiscomfortDialog() {
        val options = arrayOf(
            "🟢 Nessun fastidio (Piano normale)",
            "🟡 Affaticamento muscolare (Riduci intensità -35%)",
            "🔴 Fastidio ginocchio / articolare (Solo pianura blanda max 40')"
        )
        AlertDialog.Builder(this)
            .setTitle("🩹 Stato Fisico & Adattamento in Corsa")
            .setSingleChoiceItems(options, TrackingRepository.coachDiscomfortMode) { dialog, which ->
                TrackingRepository.setDiscomfortModeAndRecalculate(this, which)
                renderCoachTab()
                dialog.dismiss()
                val msg = when (which) {
                    2 -> "Sedute rimanenti ricalcolate in scarico articolare protettivo."
                    1 -> "Sedute rimanenti alleggerite per recupero muscolare."
                    else -> "Condizione ottimale: sedute ripristinate al piano regolare."
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Chiudi", null)
            .show()
    }

    private fun showCoachConfigDialog() {
        val p1 = TrackingRepository.profile1
        val maxHr = p1.estimatedMaxHr()
        val z2Low = (maxHr * 0.60).toInt()
        val z2High = (maxHr * 0.72).toInt()
        val bmr = p1.calculateBMR().toInt()

        val goals = listOf(
            "🔥 Dimagrimento / Brucia-Grassi (Zona 2)",
            "❤️ Resistenza Aerobica & Fiato",
            "⛰️ Forza & Potenza in Salita (VAM)",
            "🎯 Misto Variato (Cardio + Salita + Ritmo)"
        )
        val days = listOf("2 uscite / sett.", "3 uscite / sett.", "4 uscite / sett.", "5 uscite / sett.")
        val weeklyTimes = listOf("2h 00m a settimana", "3h 00m a settimana", "4h 30m a settimana", "6h 00m a settimana")
        val terrains = listOf("Pianura / Lungomare", "Misto Collinare", "Salita / Montagna")
        val cycles = listOf(
            "Settimana 1: Base Aerobica",
            "Settimana 2: Carico Progressivo (+8%)",
            "Settimana 3: Picco Allenante (+15%)",
            "Settimana 4: Scarico Rigenerante (-25%)"
        )

        val scrollWrapper = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(6))
        }
        scrollWrapper.addView(container)

        container.addView(TextView(this).apply {
            text = "👤 Dati prelevati dal tuo Profilo (${p1.name}):\n" +
                   "${p1.age} anni • ${p1.weightKg.toInt()} kg (+${p1.packKg.toInt()}kg zaino) • BMR $bmr kcal/g\n" +
                   "FC Max stimata: $maxHr bpm • Zona 2: $z2Low–$z2High bpm"
            textSize = 11f
            setTextColor(getColor(R.color.accent_blue))
            setBackgroundColor(getColor(R.color.surface_dark))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        })

        fun addLabel(txt: String) {
            container.addView(TextView(this).apply {
                text = txt
                textSize = 12f
                setPadding(0, dp(6), 0, dp(2))
            })
        }

        addLabel("Obiettivo allenamento:")
        val spGoal = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, goals)
            setSelection(TrackingRepository.coachGoalIndex.coerceIn(0, 3))
        }
        container.addView(spGoal)

        addLabel("Tempo totale disponibile a settimana:")
        val spHours = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, weeklyTimes)
            setSelection(TrackingRepository.coachWeeklyHoursIndex.coerceIn(0, 3))
        }
        container.addView(spHours)

        addLabel("Ripartizione uscite settimanali:")
        val spDays = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, days)
            setSelection(TrackingRepository.coachDaysIndex.coerceIn(0, 3))
        }
        container.addView(spDays)

        addLabel("Terreno prevalente:")
        val spTerrain = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, terrains)
            setSelection(TrackingRepository.coachTerrainIndex.coerceIn(0, 2))
        }
        container.addView(spTerrain)

        addLabel("Fase progressione (Mesociclo 4 settimane):")
        val spCycle = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, cycles)
            setSelection((TrackingRepository.coachCycleWeek - 1).coerceIn(0, 3))
        }
        container.addView(spCycle)

        addLabel("Target calorie settimanali (kcal):")
        val etKcal = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(TrackingRepository.weeklyKcalTarget.toString())
        }
        container.addView(etKcal)

        AlertDialog.Builder(this)
            .setTitle("🎯 Configura Piano Coach")
            .setView(scrollWrapper)
            .setPositiveButton("Genera Piano") { _, _ ->
                val kcalTarget = etKcal.text.toString().toIntOrNull() ?: 1800
                TrackingRepository.generateCoachPlan(
                    context = this,
                    goalIdx = spGoal.selectedItemPosition,
                    daysIdx = spDays.selectedItemPosition,
                    hoursIdx = spHours.selectedItemPosition,
                    terrainIdx = spTerrain.selectedItemPosition,
                    cycleWeek = spCycle.selectedItemPosition + 1,
                    kcalTarget = kcalTarget
                )
                renderCoachTab()
                Toast.makeText(this, "Piano Coach aggiornato sui tuoi parametri!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun renderCoachTab() {
        val goalNames = listOf("Dimagrimento", "Resistenza", "Forza/Salita", "Misto Variato")
        val currentGoalName = goalNames.getOrElse(TrackingRepository.coachGoalIndex) { "Piano" }
        val cycleTag = when (TrackingRepository.coachCycleWeek) {
            1 -> "Sett.1 Base"
            2 -> "Sett.2 Carico"
            3 -> "Sett.3 Picco"
            else -> "Sett.4 Scarico"
        }
        tvCoachGoalHeader.text = "📅 $currentGoalName ($cycleTag)"

        if (TrackingRepository.coachDiscomfortMode > 0) {
            btnCoachInjury.text = "🩹 Adattato!"
            btnCoachInjury.setTextColor(getColor(R.color.down_red))
        } else {
            btnCoachInjury.text = "🩹 Fastidio"
            btnCoachInjury.setTextColor(getColor(R.color.cal_amber))
        }

        val sevenDaysAgoMs = System.currentTimeMillis() - (7L * 24L * 3600L * 1000L)
        val recentWorkouts = TrackingRepository.getHistory().filter { it.id >= sevenDaysAgoMs }
        val weekKm = recentWorkouts.sumOf { it.distanceKm }
        val weekKcal = recentWorkouts.sumOf { it.p1Kcal }
        val weekMin = recentWorkouts.sumOf { (if (it.movingSeconds > 0) it.movingSeconds else it.durationSeconds) / 60 }

        val targetKcal = TrackingRepository.weeklyKcalTarget
        val remainingKcal = (targetKcal - weekKcal).coerceAtLeast(0)
        val pctKcal = ((weekKcal.toDouble() / targetKcal.coerceAtLeast(1)) * 100.0).toInt().coerceAtMost(100)

        tvWeeklyCoachProgress.text = String.format(
            Locale.ITALY,
            "7gg: %.1f km (%d min) • Kcal: %d / %d (%d%%) • Mancano %d kcal",
            weekKm, weekMin, weekKcal, targetKcal, pctKcal, remainingKcal
        )

        val (fatigueLevel, fatigueMsg) = TrackingRepository.getJointFatigueLevel()
        tvRecoveryStatus.text = fatigueMsg
        tvRecoveryStatus.setTextColor(
            getColor(
                when (fatigueLevel) {
                    2 -> R.color.down_red
                    1 -> R.color.cal_amber
                    else -> R.color.up_green
                }
            )
        )

        coachSessionsContainer.removeAllViews()
        val sessions = TrackingRepository.coachSessions
        val compactMode = sessions.size >= 4

        for ((index, session) in sessions.withIndex()) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(getColor(R.color.surface_dark))
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                ).apply { bottomMargin = dp(5) }
                gravity = Gravity.CENTER_VERTICAL
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val dateLabelText = session.dayTitle.ifEmpty {
                TrackingRepository.formatCalendarDayLabel(session.dateTimestampMs)
            }

            val dateBadge = TextView(this).apply {
                text = "📅 $dateLabelText"
                setBackgroundColor(getColor(R.color.surface_light))
                setTextColor(getColor(R.color.accent_blue))
                setTypeface(null, Typeface.BOLD)
                textSize = 11f
                setPadding(dp(6), dp(2), dp(6), dp(2))
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            }

            val titleTv = TextView(this).apply {
                text = session.sessionTitle
                setTextColor(getColor(R.color.text_white))
                setTypeface(null, Typeface.BOLD)
                textSize = if (compactMode) 12f else 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val statusText = when (session.status) {
                1 -> "✅ FATTA"
                2 -> "⏭️ SALTATA"
                else -> if (session.isRecoverySession) "🔄 ADATTATA" else "DA FARE"
            }
            val statusColor = when (session.status) {
                1 -> R.color.up_green
                2 -> R.color.down_red
                else -> if (session.isRecoverySession) R.color.cal_amber else R.color.primary
            }

            val statusTv = TextView(this).apply {
                text = statusText
                setTextColor(getColor(statusColor))
                setTypeface(null, Typeface.BOLD)
                textSize = 10f
                maxLines = 1
                setPadding(dp(4), 0, 0, 0)
            }

            topRow.addView(dateBadge)
            topRow.addView(titleTv)
            topRow.addView(statusTv)

            val targets = TextView(this).apply {
                text = String.format(
                    Locale.ITALY,
                    "⏱️ %d' • ⚡ %.1f km/h • ⛰️ D+ %dm • 🔥 ~%d kcal",
                    session.targetMinutes, session.targetSpeedKmh, session.targetGainM, session.targetKcal
                )
                setTextColor(getColor(R.color.primary))
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, dp(2))
            }

            val phasesTv = TextView(this).apply {
                text = session.phasesSummary
                setTextColor(getColor(R.color.text_muted))
                textSize = 10f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                visibility = if (compactMode) View.GONE else View.VISIBLE
            }

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, 0)
            }

            fun makeActionBtn(label: String, bgColorRes: Int, txtColor: Int, weight: Float): Button {
                return Button(this).apply {
                    text = label
                    backgroundTintList = ContextCompat.getColorStateList(this@MainActivity, bgColorRes)
                    setTextColor(txtColor)
                    setTypeface(null, Typeface.BOLD)
                    textSize = 11f
                    maxLines = 1
                    isAllCaps = false
                    setPadding(dp(4), 0, dp(4), 0)
                    minHeight = 0
                    minimumHeight = 0
                    layoutParams = LinearLayout.LayoutParams(0, dp(34), weight).apply {
                        marginEnd = dp(4)
                    }
                }
            }

            val btnStartSession = makeActionBtn(
                "▶ Avvia",
                R.color.primary,
                Color.parseColor("#064E3B"),
                1.05f
            ).apply {
                setOnClickListener {
                    TrackingRepository.activeCoachSession = session
                    switchTab(0)
                    if (!TrackingRepository.stats.value.isTracking) {
                        requestPermissionsAndStart()
                    } else {
                        launchTrackingService(LocationTrackingService.ACTION_COACH_STATUS)
                    }
                }
            }

            val btnDone = makeActionBtn(
                if (session.status == 1) "↩ Riapri" else "✓ Fatta",
                R.color.surface_light,
                getColor(R.color.up_green),
                0.95f
            ).apply {
                setOnClickListener {
                    TrackingRepository.markCoachSessionDone(this@MainActivity, index)
                    renderCoachTab()
                }
            }

            val isSkipped = (session.status == 2)
            val btnSkip = makeActionBtn(
                if (isSkipped) "↩ Annulla" else "⏭️ Salta",
                R.color.surface_light,
                getColor(if (isSkipped) R.color.down_red else R.color.cal_amber),
                1.0f
            ).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
                setOnClickListener {
                    val (_, feedbackMsg) = TrackingRepository.toggleCoachSessionSkipped(this@MainActivity, index)
                    renderCoachTab()
                    if (feedbackMsg.isNotEmpty()) {
                        Toast.makeText(this@MainActivity, feedbackMsg, Toast.LENGTH_LONG).show()
                    }
                }
            }

            btnRow.addView(btnStartSession)
            btnRow.addView(btnDone)
            btnRow.addView(btnSkip)

            card.addView(topRow)
            card.addView(targets)
            card.addView(phasesTv)
            card.addView(btnRow)
            coachSessionsContainer.addView(card)
        }
    }

    private fun applyMapTileSource(index: Int) {
        val map = osmMapView ?: return
        when (index) {
            0 -> {
                val openTopo: OnlineTileSourceBase = object : XYTileSource(
                    "OpenTopoMap", 1, 17, 256, ".png",
                    arrayOf("https://a.tile.opentopomap.org/", "https://b.tile.opentopomap.org/", "https://c.tile.opentopomap.org/")
                ) {
                    override fun getTileURLString(pMapTileIndex: Long): String {
                        return "$baseUrl${MapTileIndex.getZoom(pMapTileIndex)}/${MapTileIndex.getX(pMapTileIndex)}/${MapTileIndex.getY(pMapTileIndex)}$mImageFilenameEnding"
                    }
                }
                map.setTileSource(openTopo)
                tvMapStatus.text = "🗺️ Carta: Topografica (Curve di livello) • Traccia live attiva"
            }
            1 -> {
                val cyclOsm: OnlineTileSourceBase = object : XYTileSource(
                    "CyclOSM", 1, 18, 256, ".png",
                    arrayOf("https://a.tile-cyclosm.openstreetmap.fr/cyclosm/", "https://b.tile-cyclosm.openstreetmap.fr/cyclosm/")
                ) {
                    override fun getTileURLString(pMapTileIndex: Long): String {
                        return "$baseUrl${MapTileIndex.getZoom(pMapTileIndex)}/${MapTileIndex.getX(pMapTileIndex)}/${MapTileIndex.getY(pMapTileIndex)}$mImageFilenameEnding"
                    }
                }
                map.setTileSource(cyclOsm)
                tvMapStatus.text = "🗺️ Carta: CyclOSM (Sentieri, sterrate e fontane) • Traccia live attiva"
            }
            2 -> {
                map.setTileSource(TileSourceFactory.MAPNIK)
                tvMapStatus.text = "🗺️ Carta: Stradale & Parchi (OpenStreetMap) • Traccia live attiva"
            }
            3 -> {
                val esriSat: OnlineTileSourceBase = object : XYTileSource(
                    "EsriWorldImagery", 1, 18, 256, "",
                    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/")
                ) {
                    override fun getTileURLString(pMapTileIndex: Long): String {
                        val z = MapTileIndex.getZoom(pMapTileIndex)
                        val x = MapTileIndex.getX(pMapTileIndex)
                        val y = MapTileIndex.getY(pMapTileIndex)
                        return "$baseUrl$z/$y/$x"
                    }
                }
                map.setTileSource(esriSat)
                tvMapStatus.text = "🗺️ Carta: Satellite Reale + Sentieri CAI • Traccia live attiva"
            }
        }
        map.invalidate()
    }

    private fun setupOsmMap() {
        val map = osmMapView ?: return
        applyMapTileSource(0)
        map.setMultiTouchControls(true)
        map.controller.setZoom(15.0)
        map.controller.setCenter(GeoPoint(43.9430, 10.3050))

        val caiHikingSource: OnlineTileSourceBase = object : XYTileSource(
            "WaymarkedTrailsHiking", 1, 17, 256, ".png",
            arrayOf("https://tile.waymarkedtrails.org/hiking/")
        ) {
            override fun getTileURLString(pMapTileIndex: Long): String {
                val z = MapTileIndex.getZoom(pMapTileIndex)
                val x = MapTileIndex.getX(pMapTileIndex)
                val y = MapTileIndex.getY(pMapTileIndex)
                return "$baseUrl$z/$x/$y$mImageFilenameEnding"
            }
        }
        val caiProvider = org.osmdroid.tileprovider.MapTileProviderBasic(applicationContext, caiHikingSource)
        caiTilesOverlay = TilesOverlay(caiProvider, applicationContext).apply {
            loadingBackgroundColor = Color.TRANSPARENT
            loadingLineColor = Color.TRANSPARENT
        }
        map.overlays.add(caiTilesOverlay)

        liveTrackLine = Polyline(map).apply {
            outlinePaint.color = Color.parseColor("#10B981")
            outlinePaint.strokeWidth = 11f
        }
        map.overlays.add(liveTrackLine)

        userMarker = Marker(map).apply {
            title = "La tua posizione"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        map.overlays.add(userMarker)

        btnToggleCaiLayer.setOnClickListener {
            caiLayerActive = !caiLayerActive
            val overlay = caiTilesOverlay ?: return@setOnClickListener
            if (caiLayerActive) {
                if (!map.overlays.contains(overlay)) {
                    map.overlays.add(0, overlay)
                }
                btnToggleCaiLayer.text = "🥾 CAI: ON"
                btnToggleCaiLayer.backgroundTintList = ContextCompat.getColorStateList(this, R.color.primary)
            } else {
                map.overlays.remove(overlay)
                btnToggleCaiLayer.text = "🥾 CAI: OFF"
                btnToggleCaiLayer.backgroundTintList = ContextCompat.getColorStateList(this, R.color.surface_light)
            }
            map.invalidate()
        }

        btnDownloadOfflineMap.setOnClickListener {
            downloadVisibleAreaOffline()
        }

        btnLoadGpxRoute.setOnClickListener {
            gpxPickerLauncher.launch(arrayOf("*/*"))
        }

        btnCenterGps.setOnClickListener {
            followGpsOnMap = true
            val st = TrackingRepository.stats.value
            val lat = st.currentLat
            val lon = st.currentLon
            if (lat != null && lon != null) {
                map.controller.animateTo(GeoPoint(lat, lon))
                map.controller.setZoom(15.5)
                Toast.makeText(this, "Centrato su GPS (inseguimento attivo)", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Posizione GPS non ancora disponibile.", Toast.LENGTH_SHORT).show()
            }
        }

        btnClearMapCache.setOnClickListener {
            val options = arrayOf(
                "1. Carta Topografica (Curve di livello)",
                "2. Carta Escursionismo / Bici (CyclOSM)",
                "3. Carta Stradale & Parchi (OpenStreetMap)",
                "4. Carta Satellite Reale (Foto Aerea)",
                "❌ Rimuovi traccia GPX dalla mappa",
                "🧹 Svuota Cache Mappe Offline"
            )
            AlertDialog.Builder(this)
                .setTitle("🗺️ Scegli Cartina o Gestisci Mappa")
                .setItems(options) { _, which ->
                    when (which) {
                        in 0..3 -> applyMapTileSource(which)
                        4 -> {
                            clearReferenceGpxFromMap()
                            tvMapStatus.text = "Traccia GPX rimossa dalla mappa."
                            Toast.makeText(this, "Traccia GPX rimossa.", Toast.LENGTH_SHORT).show()
                        }
                        else -> {
                            try {
                                val cacheDir = Configuration.getInstance().osmdroidTileCache
                                cacheDir?.deleteRecursively()
                                cacheDir?.mkdirs()
                                map.tileProvider.clearTileCache()
                                map.invalidate()
                                tvMapStatus.text = "Cache mappe offline svuotata."
                                Toast.makeText(this, "Mappe offline rimosse.", Toast.LENGTH_SHORT).show()
                            } catch (_: Exception) {}
                        }
                    }
                }
                .show()
        }
    }

    private fun clearReferenceGpxFromMap() {
        val map = osmMapView ?: return
        referenceGpxLine?.let { map.overlays.remove(it) }
        referenceGpxLine = null
        for (m in referenceMarkers) map.overlays.remove(m)
        referenceMarkers.clear()
        map.invalidate()
    }

    private fun parseGpxStream(stream: InputStream): ParsedGpxData {
        val geoPoints = mutableListOf<GeoPoint>()
        val wpts = mutableListOf<ParsedGpxWaypoint>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(stream, "UTF-8")

        var inWpt = false
        var wptLat: Double? = null
        var wptLon: Double? = null
        var wptName = ""
        var wptEle: Double? = null
        var currentTag = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name ?: ""
                    if (currentTag == "trkpt" || currentTag == "rtept") {
                        val lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                        val lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                        if (lat != null && lon != null) {
                            geoPoints.add(GeoPoint(lat, lon))
                        }
                    } else if (currentTag == "wpt") {
                        inWpt = true
                        wptLat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                        wptLon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                        wptName = ""
                        wptEle = null
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inWpt) {
                        val txt = parser.text?.trim() ?: ""
                        if (currentTag == "name" && txt.isNotEmpty()) {
                            wptName = txt
                        } else if (currentTag == "ele" && txt.isNotEmpty()) {
                            wptEle = txt.toDoubleOrNull()
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "wpt" && inWpt) {
                        val la = wptLat
                        val lo = wptLon
                        if (la != null && lo != null) {
                            wpts.add(ParsedGpxWaypoint(GeoPoint(la, lo), wptName.ifEmpty { "Segnapunto" }, wptEle))
                        }
                        inWpt = false
                    }
                    currentTag = ""
                }
            }
            eventType = parser.next()
        }
        return ParsedGpxData(geoPoints, wpts)
    }

    private fun displayRouteOnCaiMap(
        geoPoints: List<GeoPoint>,
        waypoints: List<ParsedGpxWaypoint>,
        statusText: String
    ) {
        val map = osmMapView ?: return
        if (geoPoints.isEmpty()) {
            Toast.makeText(this, "Nessuna coordinata GPS trovata nel percorso.", Toast.LENGTH_SHORT).show()
            return
        }

        followGpsOnMap = false
        hasCenteredMapOnce = true

        // Apri subito la scheda MAPPA CAI mantenendo la cartina e il layer CAI caricati
        if (viewMap.visibility != View.VISIBLE) {
            switchTab(1)
        }

        clearReferenceGpxFromMap()

        if (geoPoints.size >= 2) {
            referenceGpxLine = Polyline(map).apply {
                outlinePaint.color = Color.parseColor("#38BDF8")
                outlinePaint.strokeWidth = 10f
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
                setPoints(geoPoints)
            }
            map.overlays.add(referenceGpxLine)
        }

        val startMk = Marker(map).apply {
            position = geoPoints.first()
            title = "🚩 Partenza"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        referenceMarkers.add(startMk)
        map.overlays.add(startMk)

        if (geoPoints.size >= 2) {
            val endMk = Marker(map).apply {
                position = geoPoints.last()
                title = "🏁 Arrivo"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            referenceMarkers.add(endMk)
            map.overlays.add(endMk)
        }

        for (w in waypoints) {
            val eleStr = w.ele?.let { " (${it.toInt()}m)" } ?: ""
            val mk = Marker(map).apply {
                position = w.point
                title = "📍 ${w.name}$eleStr"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            referenceMarkers.add(mk)
            map.overlays.add(mk)
        }

        map.controller.setCenter(geoPoints.first())
        map.controller.setZoom(15.0)
        map.invalidate()

        if (geoPoints.size >= 2) {
            val bbox = BoundingBox.fromGeoPoints(geoPoints)
            val hasSpan = (bbox.latNorth - bbox.latSouth) > 0.0002 || (bbox.lonEast - bbox.lonWest) > 0.0002
            map.postDelayed({
                try {
                    if (hasSpan && map.width > 0 && map.height > 0) {
                        map.zoomToBoundingBox(bbox, true, dp(48))
                    } else {
                        map.controller.animateTo(geoPoints.first())
                        map.controller.setZoom(15.5)
                    }
                    map.invalidate()
                } catch (_: Exception) {}
            }, 250L)
        }

        tvMapStatus.text = statusText
    }

    private fun showWorkoutOnCaiMap(item: WorkoutRecord) {
        var parsed: ParsedGpxData? = null
        if (item.gpxFileName != null) {
            try {
                val file = File(File(filesDir, "gpx"), item.gpxFileName)
                if (file.exists()) {
                    file.inputStream().use { stream ->
                        parsed = parseGpxStream(stream)
                    }
                }
            } catch (_: Exception) {}
        }

        val points = if (parsed != null && parsed!!.points.isNotEmpty()) {
            parsed!!.points
        } else {
            item.routeCoords.mapNotNull { coordStr ->
                val parts = coordStr.split(",")
                val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
                val lon = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
                if (lat != null && lon != null) GeoPoint(lat, lon) else null
            }
        }

        val waypoints = parsed?.waypoints ?: emptyList()

        if (points.isEmpty()) {
            Toast.makeText(this, "Nessuna traccia GPX valida salvata per questa uscita.", Toast.LENGTH_SHORT).show()
            return
        }

        val status = String.format(
            Locale.ITALY,
            "📍 Storico %s • %.2f km • D+ %dm (%d punti in blu)",
            item.dateLabel, item.distanceKm, item.gainMeters, points.size
        )
        displayRouteOnCaiMap(points, waypoints, status)
        Toast.makeText(this, "Percorso caricato su Mappa CAI! (Tieni premuto su GPX per condividere)", Toast.LENGTH_SHORT).show()
    }

    private fun downloadVisibleAreaOffline() {
        val map = osmMapView ?: return
        val bbox = map.boundingBox
        val currentZoom = map.zoomLevelDouble.toInt().coerceIn(11, 15)
        val minZ = currentZoom
        val maxZ = (currentZoom + 2).coerceAtMost(16)

        AlertDialog.Builder(this)
            .setTitle("⬇️ Scarica Mappa & Sentieri CAI Offline")
            .setMessage(
                "Verrà salvata nella memoria del telefono l'area attualmente inquadrata sullo schermo " +
                "(livelli zoom $minZ–$maxZ, inclusi sentieri CAI) per usarla senza rete dati in montagna.\n\nProcedere?"
            )
            .setPositiveButton("Scarica ora") { _, _ ->
                try {
                    val cacheManager = CacheManager(map)
                    val tileCount = cacheManager.possibleTilesInArea(bbox, minZ, maxZ)
                    if (tileCount > 900) {
                        Toast.makeText(
                            this,
                            "Area troppo vasta ($tileCount riquadri). Fai un po' più di zoom prima di scaricare.",
                            Toast.LENGTH_LONG
                        ).show()
                        return@setPositiveButton
                    }
                    tvMapStatus.text = "Download offline in corso ($tileCount riquadri)..."
                    cacheManager.downloadAreaAsync(
                        this,
                        bbox,
                        minZ,
                        maxZ,
                        object : CacheManager.CacheManagerCallback {
                            override fun onTaskComplete() {
                                runOnUiThread {
                                    tvMapStatus.text = "✅ Zona salvata offline ($tileCount riquadri)"
                                    Toast.makeText(this@MainActivity, "Mappa offline pronta per l'uso senza campo!", Toast.LENGTH_LONG).show()
                                }
                            }
                            override fun onTaskFailed(errors: Int) {
                                runOnUiThread {
                                    tvMapStatus.text = "⚠️ Download completato con $errors errori (verifica Wi-Fi)"
                                }
                            }
                            override fun updateProgress(progress: Int, currentZoomLevel: Int, zoomMin: Int, zoomMax: Int) {
                                runOnUiThread {
                                    tvMapStatus.text = "Scaricamento offline: $progress / $tileCount riquadri..."
                                }
                            }
                            override fun downloadStarted() {}
                            override fun setPossibleTilesInArea(total: Int) {}
                        }
                    )
                } catch (e: Exception) {
                    Toast.makeText(this, "Errore download offline: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun loadExternalGpxOntoMap(uri: Uri) {
        try {
            val parsed = contentResolver.openInputStream(uri)?.use { stream ->
                parseGpxStream(stream)
            }
            if (parsed == null || parsed.points.size < 2) {
                Toast.makeText(this, "Nessuna traccia valida trovata nel file GPX.", Toast.LENGTH_SHORT).show()
                return
            }
            displayRouteOnCaiMap(
                parsed.points,
                parsed.waypoints,
                "📍 Traccia GPX caricata (${parsed.points.size} punti in blu)"
            )
            Toast.makeText(this, "Traccia GPX caricata sulla mappa!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Errore lettura GPX: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshLiveMapOverlay(st: LiveStats) {
        val map = osmMapView ?: return
        val pts = TrackingRepository.getTrackPointsSnapshot()
        if (pts.isNotEmpty()) {
            liveTrackLine?.setPoints(pts.map { GeoPoint(it.lat, it.lon) })
        }

        val wpts = TrackingRepository.getWaypointsSnapshot()
        if (wpts.size != waypointMarkers.size) {
            for (m in waypointMarkers) map.overlays.remove(m)
            waypointMarkers.clear()
            for (w in wpts) {
                val mk = Marker(map).apply {
                    position = GeoPoint(w.lat, w.lon)
                    title = "📍 ${w.name} (${w.ele.toInt()}m)"
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                }
                waypointMarkers.add(mk)
                map.overlays.add(mk)
            }
        }

        val cLat = st.currentLat
        val cLon = st.currentLon
        if (cLat != null && cLon != null) {
            val pos = GeoPoint(cLat, cLon)
            userMarker?.position = pos
            if (!hasCenteredMapOnce) {
                hasCenteredMapOnce = true
                map.controller.setCenter(pos)
            } else if (followGpsOnMap && viewMap.visibility == View.VISIBLE) {
                map.controller.animateTo(pos)
            }
        }
        if (viewMap.visibility == View.VISIBLE) {
            map.invalidate()
        }
    }

    private fun applyPocketLockState() {
        if (isPocketLocked) {
            btnPocketLock.text = "🔒 Sblocca Tasti"
            layoutMainActionButtons.visibility = View.GONE
            Toast.makeText(this, "Tasti bloccati (modalità tasca).", Toast.LENGTH_SHORT).show()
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
            .setMessage("Inserisci un nome per questo punto:")
            .setView(input)
            .setPositiveButton("Salva Punto") { _, _ ->
                val label = input.text.toString().trim().ifEmpty {
                    "Punto #${TrackingRepository.stats.value.waypointsCount + 1}"
                }
                if (TrackingRepository.addCustomWaypoint(label)) {
                    refreshLiveMapOverlay(TrackingRepository.stats.value)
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
        viewMap.visibility = if (index == 1) View.VISIBLE else View.GONE
        viewCoach.visibility = if (index == 2) View.VISIBLE else View.GONE
        viewHistory.visibility = if (index == 3) View.VISIBLE else View.GONE
        viewProfile.visibility = if (index == 4) View.VISIBLE else View.GONE

        tabTracker.setTextColor(getColor(if (index == 0) R.color.primary else R.color.text_muted))
        tabMap.setTextColor(getColor(if (index == 1) R.color.primary else R.color.text_muted))
        tabCoach.setTextColor(getColor(if (index == 2) R.color.primary else R.color.text_muted))
        tabHistory.setTextColor(getColor(if (index == 3) R.color.primary else R.color.text_muted))
        tabProfile.setTextColor(getColor(if (index == 4) R.color.primary else R.color.text_muted))

        if (index == 1) {
            try { osmMapView?.onResume() } catch (_: Exception) {}
            refreshLiveMapOverlay(TrackingRepository.stats.value)
        }
        if (index == 2) renderCoachTab()
        if (index == 3) selectHistoryPeriod(historyPeriodIndex)
        if (index == 4) updateBmrLabel()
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
        tvCalP1Label.text = "🔥 CALORIE ${TrackingRepository.profile1.name.uppercase(Locale.ITALY)}"
        tvCalP2Label.text = "🔥 CALORIE ${TrackingRepository.profile2.name.uppercase(Locale.ITALY)}"
        cardCalP2.visibility = if (TrackingRepository.isCoupleMode) View.VISIBLE else View.GONE
    }

    private fun updateBmrLabel() {
        val bmr1 = TrackingRepository.profile1.calculateBMR().toInt()
        val bmr2 = TrackingRepository.profile2.calculateBMR().toInt()
        val p2Str = if (TrackingRepository.isCoupleMode) " | ${TrackingRepository.profile2.name}: $bmr2 kcal/g" else ""
        tvBmrInfo.text = "Metabolismo Basale (Mifflin-St Jeor):\n" +
                "${TrackingRepository.profile1.name}: $bmr1 kcal/g$p2Str\n" +
                "Barometro: ${if (sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE) != null) "Attivo (pressione filtrata)" else "Non presente sul dispositivo (GPS filtro mediano)"}"
    }

    private fun getPeriodBounds(periodIdx: Int): Pair<Long, Long> {
        val cal = Calendar.getInstance()
        return when (periodIdx) {
            0 -> {
                cal.firstDayOfWeek = Calendar.MONDAY
                cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                val startCur = cal.timeInMillis
                val startPrev = startCur - (7L * 24L * 3600L * 1000L)
                Pair(startCur, startPrev)
            }
            1 -> {
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                val startCur = cal.timeInMillis
                cal.add(Calendar.MONTH, -1)
                val startPrev = cal.timeInMillis
                Pair(startCur, startPrev)
            }
            2 -> {
                cal.set(Calendar.DAY_OF_YEAR, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                val startCur = cal.timeInMillis
                cal.add(Calendar.YEAR, -1)
                val startPrev = cal.timeInMillis
                Pair(startCur, startPrev)
            }
            else -> Pair(0L, 0L)
        }
    }

    private fun renderHistoryList() {
        historyContainer.removeAllViews()
        val allList = TrackingRepository.getHistory()
        val (startCur, startPrev) = getPeriodBounds(historyPeriodIndex)

        val list = if (historyPeriodIndex == 3) {
            allList
        } else {
            allList.filter { it.id >= startCur }
        }

        val prevList = if (historyPeriodIndex == 3) {
            emptyList()
        } else {
            allList.filter { it.id in startPrev until startCur }
        }

        val periodLabel = when (historyPeriodIndex) {
            0 -> "QUESTA SETTIMANA"
            1 -> "QUESTO MESE"
            2 -> "QUEST'ANNO"
            else -> "TOTALE STORICO"
        }

        val totKm = list.sumOf { it.distanceKm }
        val totGain = list.sumOf { it.gainMeters }
        val totSteps = list.sumOf { it.steps }
        val totCal1 = list.sumOf { it.p1Kcal }
        val totSec = list.sumOf { if (it.movingSeconds > 0) it.movingSeconds else it.durationSeconds }
        val totHours = totSec / 3600
        val totMins = (totSec % 3600) / 60

        tvTotalSummary.text = String.format(
            Locale.ITALY,
            "📊 %s (%d uscite • %02dh %02dm)\n" +
            "Distanza: %.2f km  •  D+: %d m  •  Passi: %d\n" +
            "Calorie %s: %d kcal",
            periodLabel, list.size, totHours, totMins,
            totKm, totGain, totSteps, TrackingRepository.profile1.name, totCal1
        )

        if (list.isNotEmpty()) {
            val avgKmPerOuting = totKm / list.size
            val avgGainPerOuting = totGain / list.size
            val weightedSpeedKmh = if (totSec > 0) totKm / (totSec / 3600.0) else 0.0
            val weightedPace = formatPace(weightedSpeedKmh)

            val trendText = if (historyPeriodIndex in 0..2) {
                val prevKm = prevList.sumOf { it.distanceKm }
                val prevName = when (historyPeriodIndex) {
                    0 -> "sett. scorsa"
                    1 -> "mese scorso"
                    else -> "anno scorso"
                }
                if (prevKm > 0.1) {
                    val deltaPct = (((totKm - prevKm) / prevKm) * 100.0).toInt()
                    val sign = if (deltaPct >= 0) "+" else ""
                    String.format(Locale.ITALY, " • Trend vs %s: %s%d%% km (%.1f km)", prevName, sign, deltaPct, prevKm)
                } else {
                    " • Trend vs $prevName: nessuna uscita prec."
                }
            } else {
                val firstTs = allList.minOf { it.id }
                val weeksSpan = (((System.currentTimeMillis() - firstTs) / (7.0 * 24.0 * 3600.0 * 1000.0))).coerceAtLeast(1.0)
                String.format(Locale.ITALY, " • Media: %.1f uscite/sett.", list.size / weeksSpan)
            }

            tvPeriodAnalytics.visibility = View.VISIBLE
            tvPeriodAnalytics.text = String.format(
                Locale.ITALY,
                "📈 Medie: %.1f km/uscita  •  D+ %d m/uscita\n" +
                "⚡ Passo medio: %s (%.1f km/h)%s",
                avgKmPerOuting, avgGainPerOuting, weightedPace, weightedSpeedKmh, trendText
            )

            val maxDist = list.maxOf { it.distanceKm }
            val maxGain = list.maxOf { it.gainMeters }
            val maxCal = list.maxOf { it.p1Kcal }
            tvRecordsSummary.visibility = View.VISIBLE
            tvRecordsSummary.text = String.format(
                Locale.ITALY,
                "🏆 RECORD (%s): Dist. max: %.2f km  •  D+ max: %d m  •  Kcal max: %d",
                periodLabel, maxDist, maxGain, maxCal
            )
        } else {
            tvPeriodAnalytics.visibility = View.GONE
            tvRecordsSummary.visibility = View.GONE
        }

        if (list.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = if (allList.isEmpty()) {
                    "Nessuna camminata salvata.\nAl termine di un'uscita premi '💾 Salva'."
                } else {
                    "Nessuna camminata registrata in questo periodo.\nProva a selezionare 'Mese', 'Anno' o 'Tutto'."
                }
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

            val btnMaps = card.findViewById<Button>(R.id.btnOpenMaps)
            btnMaps.setOnClickListener { openWorkoutInGoogleMaps(item) }

            val btnGpx = card.findViewById<Button>(R.id.btnShareGpx)
            if (item.gpxFileName != null || item.routeCoords.isNotEmpty()) {
                btnGpx.visibility = View.VISIBLE
                btnGpx.text = "🗺️ GPX"
                btnGpx.setOnClickListener { showWorkoutOnCaiMap(item) }
                btnGpx.setOnLongClickListener {
                    if (item.gpxFileName != null) {
                        shareGpxFile(item.gpxFileName)
                    } else {
                        Toast.makeText(this, "Nessun file GPX esportabile.", Toast.LENGTH_SHORT).show()
                    }
                    true
                }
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

    private fun openWorkoutInGoogleMaps(item: WorkoutRecord) {
        var coords = item.routeCoords
        if (coords.isEmpty() && item.gpxFileName != null) {
            coords = extractCoordsFromGpx(item.gpxFileName)
        }
        if (coords.isEmpty()) {
            Toast.makeText(this, "Nessuna coordinata GPS salvata per questa uscita.", Toast.LENGTH_SHORT).show()
            return
        }

        val url = if (coords.size == 1) {
            "https://www.google.com/maps/search/?api=1&query=${coords.first()}"
        } else {
            val origin = coords.first()
            val destination = coords.last()
            val middle = if (coords.size > 2) {
                coords.subList(1, coords.size - 1).take(10).joinToString("|")
            } else ""
            if (middle.isNotEmpty()) {
                "https://www.google.com/maps/dir/?api=1&origin=$origin&destination=$destination&waypoints=$middle&travelmode=walking"
            } else {
                "https://www.google.com/maps/dir/?api=1&origin=$origin&destination=$destination&travelmode=walking"
            }
        }

        try {
            val mapIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(mapIntent)
        } catch (e: Exception) {
            Toast.makeText(this, "Impossibile aprire Google Maps: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun extractCoordsFromGpx(fileName: String): List<String> {
        val result = mutableListOf<String>()
        try {
            val file = File(File(filesDir, "gpx"), fileName)
            if (!file.exists()) return emptyList()
            val allPts = mutableListOf<String>()
            file.inputStream().use { stream ->
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(stream, "UTF-8")
                var ev = parser.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && parser.name == "trkpt") {
                        val lat = parser.getAttributeValue(null, "lat")
                        val lon = parser.getAttributeValue(null, "lon")
                        if (lat != null && lon != null) allPts.add("$lat,$lon")
                    }
                    ev = parser.next()
                }
            }
            if (allPts.size <= 12) return allPts
            val step = (allPts.size - 1).toDouble() / 11.0
            for (i in 0 until 12) result.add(allPts[(i * step).toInt()])
        } catch (_: Exception) {}
        return result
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

    private fun updateLiveCoachBanner(st: LiveStats, activeSec: Long) {
        val activeCoach = TrackingRepository.activeCoachSession
        if (activeCoach == null) {
            layoutActiveCoachBanner.visibility = View.GONE
            return
        }

        layoutActiveCoachBanner.visibility = View.VISIBLE
        val targetSec = activeCoach.targetMinutes * 60L
        val warmEndSec = if (targetSec > 1200L) 600L else (targetSec * 0.2).toLong().coerceAtLeast(300L)
        val coolDurSec = if (activeCoach.targetMinutes >= 50) 480L else 300L
        val coolStartSec = (targetSec - coolDurSec).coerceAtLeast(targetSec / 2)
        val doneMin = activeSec / 60
        val isProtective = activeCoach.isRecoverySession ||
            TrackingRepository.coachDiscomfortMode > 0 ||
            TrackingRepository.coachCycleWeek == 4

        val isIntervalSession = activeCoach.sessionTitle.contains("Variazioni", ignoreCase = true) ||
            activeCoach.sessionTitle.contains("Ripetute", ignoreCase = true) ||
            activeCoach.sessionTitle.contains("Fartlek", ignoreCase = true)

        val phaseTag = when {
            activeSec >= targetSec -> "FINE"
            activeSec < warmEndSec -> "Risc."
            activeSec >= coolStartSec -> "Defat."
            isIntervalSession -> {
                val inCycle = (activeSec - warmEndSec) % 480L
                if (inCycle < 300L) "VELOCE" else "RECUP."
            }
            else -> "Centrale"
        }

        val progress = activeSec.toDouble() / targetSec.coerceAtLeast(1L)

        val (cueText, cueColorRes) = when {
            activeSec >= targetSec -> Pair("🏁 FATTA!", R.color.up_green)
            st.isPaused || st.isAutoPaused -> Pair("⏸ FERMO", R.color.cal_amber)
            isProtective && (st.elevationGain >= 45.0 || st.elevationLoss >= 45.0) ->
                Pair("⚠️ PIANURA!", R.color.down_red)
            !isProtective && activeCoach.targetGainM >= 100 && progress >= 0.35 && st.elevationGain < activeCoach.targetGainM * 0.25 ->
                Pair("⛰️ CERCA SALITA", R.color.cal_amber)
            activeSec < warmEndSec && st.instantSpeedKmh > activeCoach.targetSpeedKmh + 0.5 && st.currentSlopePercent < 4.0 ->
                Pair("🔽 RALLENTA", R.color.cal_amber)
            activeSec in warmEndSec until coolStartSec && st.currentSlopePercent < 5.0 && st.instantSpeedKmh > 1.0 && st.instantSpeedKmh < activeCoach.targetSpeedKmh - 0.5 ->
                Pair("🔼 ACCELERA", R.color.cal_amber)
            activeSec in warmEndSec until coolStartSec && st.currentSlopePercent < 5.0 && st.instantSpeedKmh > activeCoach.targetSpeedKmh + 0.7 && (TrackingRepository.coachGoalIndex == 0 || isProtective) ->
                Pair("🔽 RALLENTA", R.color.cal_amber)
            activeSec >= coolStartSec && st.instantSpeedKmh > activeCoach.targetSpeedKmh && st.currentSlopePercent < 4.0 ->
                Pair("🔽 DEFATICA", R.color.cal_amber)
            st.currentSlopePercent >= 5.0 -> Pair("🟢 SALITA OK", R.color.up_green)
            else -> Pair("🟢 RITMO OK", R.color.up_green)
        }

        val gainPart = if (activeCoach.targetGainM >= 50) {
            " • D+ ${st.elevationGain.toInt()}/${activeCoach.targetGainM}m"
        } else ""

        tvActiveCoachStatus.setTextColor(getColor(cueColorRes))
        tvActiveCoachStatus.text = String.format(
            Locale.ITALY,
            "🔊 %s [%s] %d/%d'%s",
            cueText, phaseTag, doneMin, activeCoach.targetMinutes, gainPart
        )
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
                refreshLiveMapOverlay(st)

                val activeSec = st.movingSeconds
                val avgSpeed = if (activeSec > 0) distKm / (activeSec / 3600.0) else 0.0

                updateLiveCoachBanner(st, activeSec)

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
