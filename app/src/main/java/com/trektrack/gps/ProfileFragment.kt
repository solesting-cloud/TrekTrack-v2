package com.trektrack.gps

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat
import androidx.fragment.app.Fragment

class ProfileFragment : Fragment() {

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

    private val backupImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val (ok, msg) = BackupManager.importBackupFromUri(requireContext(), uri)
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
            if (ok) {
                populateFieldsFromRepo()
                (activity as? MainActivity)?.refreshAllTabsAfterRestore()
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_profile, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        switchAutoPause = view.findViewById(R.id.switchAutoPause)
        switchVoice = view.findViewById(R.id.switchVoice)
        spinnerVoiceInterval = view.findViewById(R.id.spinnerVoiceInterval)
        switchSafetyAlert = view.findViewById(R.id.switchSafetyAlert)
        etEmergencyPhone = view.findViewById(R.id.etEmergencyPhone)

        etP1Name = view.findViewById(R.id.etP1Name)
        spinnerP1Sex = view.findViewById(R.id.spinnerP1Sex)
        etP1Age = view.findViewById(R.id.etP1Age)
        etP1Weight = view.findViewById(R.id.etP1Weight)
        etP1Height = view.findViewById(R.id.etP1Height)
        etP1Pack = view.findViewById(R.id.etP1Pack)

        switchCouple = view.findViewById(R.id.switchCouple)
        layoutP2Fields = view.findViewById(R.id.layoutP2Fields)
        etP2Name = view.findViewById(R.id.etP2Name)
        spinnerP2Sex = view.findViewById(R.id.spinnerP2Sex)
        etP2Age = view.findViewById(R.id.etP2Age)
        etP2Weight = view.findViewById(R.id.etP2Weight)
        etP2Height = view.findViewById(R.id.etP2Height)
        etP2Pack = view.findViewById(R.id.etP2Pack)

        tvBmrInfo = view.findViewById(R.id.tvBmrInfo)

        val ctx = requireContext()
        val sexOptions = listOf("Uomo", "Donna")
        spinnerP1Sex.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, sexOptions)
        spinnerP2Sex.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, sexOptions)

        val voiceModes = listOf("Ogni 1 km", "Ogni 15 minuti", "Ogni 30 minuti")
        spinnerVoiceInterval.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, voiceModes)

        populateFieldsFromRepo()

        switchCouple.setOnCheckedChangeListener { _, isChecked ->
            layoutP2Fields.visibility = if (isChecked) View.VISIBLE else View.GONE
            saveProfileSilently()
            updateBmrLabel()
        }

        view.findViewById<Button>(R.id.btnSaveProfile).setOnClickListener {
            saveProfileSilently()
            updateBmrLabel()
            Toast.makeText(ctx, "Impostazioni e profili salvati!", Toast.LENGTH_SHORT).show()
        }

        view.findViewById<Button>(R.id.btnExportBackup).setOnClickListener {
            saveProfileSilently()
            BackupManager.exportAndShareBackup(ctx)
        }

        view.findViewById<Button>(R.id.btnImportBackup).setOnClickListener {
            backupImportLauncher.launch(arrayOf("application/json", "*/*"))
        }
    }

    fun refreshProfileView() {
        if (!isAdded || view == null) return
        updateBmrLabel()
    }

    private fun populateFieldsFromRepo() {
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
        updateBmrLabel()
    }

    fun saveProfileSilently() {
        if (!isAdded || view == null) return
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
            context = requireContext(),
            p1 = p1,
            p2 = p2,
            couple = switchCouple.isChecked,
            voice = switchVoice.isChecked,
            voiceMode = spinnerVoiceInterval.selectedItemPosition,
            autoPause = switchAutoPause.isChecked,
            safety = switchSafetyAlert.isChecked,
            phone = etEmergencyPhone.text.toString().trim()
        )
    }

    private fun updateBmrLabel() {
        val ctx = context ?: return
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val bmr1 = TrackingRepository.profile1.calculateBMR().toInt()
        val bmr2 = TrackingRepository.profile2.calculateBMR().toInt()
        val p2Str = if (TrackingRepository.isCoupleMode) " | ${TrackingRepository.profile2.name}: $bmr2 kcal/g" else ""
        val baroStr = if (sm.getDefaultSensor(Sensor.TYPE_PRESSURE) != null) {
            "Attivo (pressione filtrata)"
        } else {
            "Non presente sul dispositivo (GPS filtro mediano)"
        }
        tvBmrInfo.text = "Metabolismo Basale (Mifflin-St Jeor):\n" +
                "${TrackingRepository.profile1.name}: $bmr1 kcal/g$p2Str\n" +
                "Database Storico: SQLite v4.0 (attivo)\n" +
                "Barometro: $baroStr"
    }
}
