package com.trektrack.gps

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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

class MainActivity : AppCompatActivity() {

    private lateinit var viewTracker: ScrollView
    private lateinit var viewHistory: ScrollView
    private lateinit var viewProfile: ScrollView

    private lateinit var tabTracker: Button
    private lateinit var tabHistory: Button
    private lateinit var tabProfile: Button

    private lateinit var tvDistance: TextView
    private lateinit var tvSlope: TextView
    private lateinit var tvAvgSpeed: TextView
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
    private lateinit var tvTime: TextView
    private lateinit var tvGpsBadge: TextView

    private lateinit var btnStart: Button
    private lateinit var layoutActiveControls: LinearLayout
    private lateinit var btnPause: Button
    private lateinit var btnSaveWorkout: Button
    private lateinit var btnReset: Button

    private lateinit var tvTotalSummary: TextView
    private lateinit var historyContainer: LinearLayout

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

    private lateinit var switchVoice: SwitchCompat
    private lateinit var tvBmrInfo: TextView

    private val foregroundPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        if (fineGranted) {
            checkBackgroundLocationAndBattery()
        } else {
            Toast.makeText(this, "Permesso GPS preciso necessario per tracciare il percorso.", Toast.LENGTH_LONG).show()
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
        bindViews()
        setupProfileInputs()
        observeTrackingStats()
    }

    private fun bindViews() {
        viewTracker = findViewById(R.id.viewTracker)
        viewHistory = findViewById(R.id.viewHistory)
        viewProfile = findViewById(R.id.viewProfile)

        tabTracker = findViewById(R.id.tabTracker)
        tabHistory = findViewById(R.id.tabHistory)
        tabProfile = findViewById(R.id.tabProfile)

        tvDistance = findViewById(R.id.tvDistance)
        tvSlope = findViewById(R.id.tvSlope)
        tvAvgSpeed = findViewById(R.id.tvAvgSpeed)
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
        tvTime = findViewById(R.id.tvTime)
        tvGpsBadge = findViewById(R.id.tvGpsBadge)

        btnStart = findViewById(R.id.btnStart)
        layoutActiveControls = findViewById(R.id.layoutActiveControls)
        btnPause = findViewById(R.id.btnPause)
        btnSaveWorkout = findViewById(R.id.btnSaveWorkout)
        btnReset = findViewById(R.id.btnReset)

        tvTotalSummary = findViewById(R.id.tvTotalSummary)
        historyContainer = findViewById(R.id.historyContainer)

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

        switchVoice = findViewById(R.id.switchVoice)
        tvBmrInfo = findViewById(R.id.tvBmrInfo)

        tabTracker.setOnClickListener { switchTab(0) }
        tabHistory.setOnClickListener { switchTab(1) }
        tabProfile.setOnClickListener { switchTab(2) }

        btnStart.setOnClickListener { requestPermissionsAndStart() }

        btnPause.setOnClickListener {
            val isPaused = TrackingRepository.stats.value.isPaused
            val action = if (isPaused) LocationTrackingService.ACTION_RESUME else LocationTrackingService.ACTION_PAUSE
            launchTrackingService(action)
        }

        btnSaveWorkout.setOnClickListener {
            val saved = TrackingRepository.saveCurrentWorkout(this)
            if (saved != null) {
                Toast.makeText(this, "Uscita salvata nello Storico (con traccia GPX)!", Toast.LENGTH_LONG).show()
                launchTrackingService(LocationTrackingService.ACTION_STOP)
                switchTab(1)
            } else {
                Toast.makeText(this, "Percorso troppo breve per essere salvato.", Toast.LENGTH_SHORT).show()
            }
        }

        btnReset.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Azzera senza salvare?")
                .setMessage("Vuoi cancellare i dati della camminata in corso senza salvarli nello storico?")
                .setPositiveButton("Sì, azzera") { _, _ ->
                    launchTrackingService(LocationTrackingService.ACTION_STOP)
                }
                .setNegativeButton("Annulla", null)
                .show()
        }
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

        switchVoice.isChecked = TrackingRepository.voiceAlertsEnabled
        updateBmrLabel()

        findViewById<Button>(R.id.btnSaveProfile).setOnClickListener {
            saveProfileFromUI()
            updateBmrLabel()
            Toast.makeText(this, "Profili salvati e calorie aggiornate", Toast.LENGTH_SHORT).show()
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
        TrackingRepository.saveProfiles(this, p1, p2, switchCouple.isChecked, switchVoice.isChecked)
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
                "Calcolo: BMR orario + piano (0.78 kcal/kg/km) + D+ (10.5 kcal/100m) + D- (2.2 kcal/100m)."
    }

    private fun renderHistoryList() {
        historyContainer.removeAllViews()
        val list = TrackingRepository.getHistory()

        val totKm = list.sumOf { it.distanceKm }
        val totGain = list.sumOf { it.gainMeters }
        val totSteps = list.sumOf { it.steps }
        val totCal1 = list.sumOf { it.p1Kcal }

        tvTotalSummary.text = String.format(
            "Uscite: %d  |  Totale: %.1f km  |  D+: %d m\nPassi totali: %d  |  Calorie %s: %d kcal",
            list.size, totKm, totGain, totSteps, TrackingRepository.profile1.name, totCal1
        )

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
                "%.2f km  •  D+ %d m / D- %d m  •  %d passi",
                item.distanceKm, item.gainMeters, item.lossMeters, item.steps
            )

            val h = item.durationSeconds / 3600
            val m = (item.durationSeconds % 3600) / 60
            val calText = if (item.coupleEnabled) {
                "${item.p1Name}: ${item.p1Kcal} kcal  |  ${item.p2Name}: ${item.p2Kcal} kcal"
            } else {
                "${item.p1Name}: ${item.p1Kcal} kcal"
            }
            card.findViewById<TextView>(R.id.tvHistSub).text = String.format("⏱️ %02dh %02dm  •  🔥 %s", h, m, calText)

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
                    .setMessage("Per garantire la registrazione continua anche quando spegni lo schermo e metti il telefono in tasca, seleziona 'Consenti sempre' nella schermata successiva.")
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

    private fun observeTrackingStats() {
        updateCoupleCardsVisibility()
        lifecycleScope.launch {
            TrackingRepository.stats.collect { st ->
                val distKm = st.distanceMeters / 1000.0
                tvDistance.text = String.format("%.2f", distKm)

                val slopeSign = if (st.currentSlopePercent > 0.5) "+" else ""
                tvSlope.text = String.format("Pendenza tratto: %s%.0f%%", slopeSign, st.currentSlopePercent)

                val avgSpeed = if (st.elapsedSeconds > 0) distKm / (st.elapsedSeconds / 3600.0) else 0.0
                tvAvgSpeed.text = String.format("%.1f km/h", avgSpeed)

                val paceStr = if (distKm > 0.02) {
                    val paceSecPerKm = (st.elapsedSeconds / distKm).toInt()
                    val pMin = paceSecPerKm / 60
                    val pSec = paceSecPerKm % 60
                    String.format("%d'%02d\"/km", pMin, pSec)
                } else {
                    "--'--\"/km"
                }
                tvAvgPace.text = paceStr

                tvGain.text = "${st.elevationGain.toInt()} m"
                tvLoss.text = "${st.elevationLoss.toInt()} m"
                tvAltitude.text = st.currentAltitude?.let { "Quota: ${it.toInt()} m" } ?: "Quota: -- m"
                tvAccuracy.text = st.accuracyMeters?.let { "Precisione: ±${it.toInt()} m" } ?: "Precisione: -- m"

                tvCalP1.text = "${st.caloriesP1} kcal"
                tvCalP2.text = "${st.caloriesP2} kcal"
                tvSteps.text = "${st.stepsCount}"

                val h = st.elapsedSeconds / 3600
                val m = (st.elapsedSeconds % 3600) / 60
                val s = st.elapsedSeconds % 60
                tvTime.text = String.format("%02d:%02d:%02d", h, m, s)

                if (st.isTracking) {
                    btnStart.visibility = View.GONE
                    layoutActiveControls.visibility = View.VISIBLE
                    btnPause.text = if (st.isPaused) "▶ Riprendi" else "⏸ Pausa"
                    tvGpsBadge.text = if (st.isPaused) "● IN PAUSA" else "● GPS ATTIVO"
                } else {
                    btnStart.visibility = View.VISIBLE
                    layoutActiveControls.visibility = View.GONE
                    tvGpsBadge.text = "● GPS PRONTO"
                }
            }
        }
    }
}
