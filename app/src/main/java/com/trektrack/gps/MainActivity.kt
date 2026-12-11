package com.trektrack.gps

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import java.util.Locale
import android.view.KeyEvent
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var tvAppTitle: TextView
    private lateinit var tvTopClock: TextView
    private lateinit var btnToggleTheme: ImageButton
    private lateinit var tvGpsBadge: TextView
    private lateinit var bottomNav: BottomNavigationView

    private var currentNavId: Int = R.id.nav_tracker
    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockRunnable = object : Runnable {
        override fun run() {
            if (::tvTopClock.isInitialized) {
                tvTopClock.text = "🕒 ${ReturnEstimator.formatClockHHmm(System.currentTimeMillis())}"
            }
            clockHandler.postDelayed(this, 5000L)
        }
    }
    private var lastForegroundVolumeKeyMs: Long = 0L
    private var lastForegroundVolumeKeyCode: Int = 0
    private var pendingWorkoutForMap: WorkoutRecord? = null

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
        // 1. Applica tema giorno/notte PRIMA di super.onCreate() in modo leggero e sicuro
        val savedDark = TrackingRepository.readSavedDarkTheme(this)
        val desiredNightMode = if (savedDark) {
            AppCompatDelegate.MODE_NIGHT_YES
        } else {
            AppCompatDelegate.MODE_NIGHT_NO
        }
        if (AppCompatDelegate.getDefaultNightMode() != desiredNightMode) {
            AppCompatDelegate.setDefaultNightMode(desiredNightMode)
        }

        // 2. Configura osmdroid PRIMA di super.onCreate() così anche in caso di ripristino di MapFragment non va mai in crash
        try {
            val osmPrefs = applicationContext.getSharedPreferences("osmdroid_prefs", Context.MODE_PRIVATE)
            val osmCfg = Configuration.getInstance()
            osmCfg.load(applicationContext, osmPrefs)
            osmCfg.userAgentValue = "TrekTrackGPS/4.2.2 (Android; PersonalHikingApp)"
            val basePath = File(filesDir, "osmdroid")
            if (!basePath.exists()) basePath.mkdirs()
            osmCfg.osmdroidBasePath = basePath
            val tileCache = File(basePath, "tiles")
            if (!tileCache.exists()) tileCache.mkdirs()
            osmCfg.osmdroidTileCache = tileCache
        } catch (_: Exception) {}

        super.onCreate(savedInstanceState)

        // 3. Carica profili, Coach e database SQLite dopo super.onCreate()
        try {
            TrackingRepository.loadSettingsAndHistory(applicationContext)
        } catch (e: Exception) {
            Toast.makeText(this, "Avviso caricamento dati: ${e.message}", Toast.LENGTH_LONG).show()
        }

        setContentView(R.layout.activity_main)

        tvAppTitle = findViewById(R.id.tvAppTitle)
        tvTopClock = findViewById(R.id.tvTopClock)
        btnToggleTheme = findViewById(R.id.btnToggleTheme)

        tvTopClock.setOnClickListener { showTimeAndReturnEstimateDialog() }
        tvGpsBadge = findViewById(R.id.tvGpsBadge)
        bottomNav = findViewById(R.id.bottomNav)

        val versionLabel = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "4.2.2"
        } catch (_: Exception) { "4.2.2" }
        tvAppTitle.text = "🥾 TrekTrack $versionLabel"

        btnToggleTheme.setOnClickListener {
            val newDark = !TrackingRepository.isDarkTheme
            TrackingRepository.setDarkTheme(this, newDark)
            AppCompatDelegate.setDefaultNightMode(
                if (newDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
        }

        currentNavId = savedInstanceState?.getInt("active_nav_id", R.id.nav_tracker) ?: R.id.nav_tracker

        // Imposta la tab selezionata PRIMA del listener per evitare chiamate premature durante onCreate
        bottomNav.selectedItemId = currentNavId
        showTabFragment(currentNavId, isInitialSetup = true)

        bottomNav.setOnItemSelectedListener { item ->
            if (item.itemId != currentNavId) {
                showTabFragment(item.itemId, isInitialSetup = false)
            }
            true
        }

        observeTopBarGpsBadge()
        clockHandler.removeCallbacks(clockRunnable)
        clockHandler.post(clockRunnable)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            TrackingRepository.stats.value.isTracking
        ) {
            val now = System.currentTimeMillis()
            if (keyCode == lastForegroundVolumeKeyCode && now - lastForegroundVolumeKeyMs <= 650L) {
                lastForegroundVolumeKeyMs = 0L
                lastForegroundVolumeKeyCode = 0
                if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                    launchTrackingService(LocationTrackingService.ACTION_ANNOUNCE_NOW)
                    Toast.makeText(this, "🔊 Riepilogo camminata (km, passo, calorie)...", Toast.LENGTH_SHORT).show()
                } else {
                    launchTrackingService(LocationTrackingService.ACTION_ANNOUNCE_RETURN)
                    Toast.makeText(this, "🕒 Ora attuale e rientro previsto...", Toast.LENGTH_SHORT).show()
                }
                return true
            }
            lastForegroundVolumeKeyMs = now
            lastForegroundVolumeKeyCode = keyCode
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        clockHandler.removeCallbacks(clockRunnable)
        super.onDestroy()
    }

    fun showTimeAndReturnEstimateDialog() {
        val st = TrackingRepository.stats.value
        val firstEle = TrackingRepository.getTrackPointsSnapshot().firstOrNull()?.ele
        val est = ReturnEstimator.estimateReturn(st, firstEle)

        if (st.isTracking) {
            launchTrackingService(LocationTrackingService.ACTION_ANNOUNCE_RETURN)
        }

        val message = if (!est.hasValidRoute) {
            "🕒 Ora attuale: ${est.nowTimeStr}\n\n" +
            "Avvia una camminata per calcolare automaticamente distanza, tempo e ora prevista di rientro al punto di partenza."
        } else if (est.isAtStart) {
            "🕒 Ora attuale: ${est.nowTimeStr}\n\n" +
            "🧭 Ti trovi già al punto di partenza (${est.directDistanceM} m)."
        } else {
            val retKmStr = String.format(Locale.ITALY, "%.2f km", est.estimatedReturnDistanceM / 1000.0)
            val dirKmStr = String.format(Locale.ITALY, "%.2f km", est.directDistanceM / 1000.0)
            val durStr = if (est.estimatedReturnMinutes >= 60) {
                val h = est.estimatedReturnMinutes / 60
                val m = est.estimatedReturnMinutes % 60
                String.format("%dh %02dmin", h, m)
            } else {
                "${est.estimatedReturnMinutes} min"
            }
            "🕒 Ora attuale:  ${est.nowTimeStr}\n" +
            "🏠 Rientro previsto allo Start:  ${est.etaTimeStr}\n\n" +
            "• Tempo stimato rientro:  $durStr\n" +
            "• Distanza stimata rientro:  $retKmStr (linea d'aria $dirKmStr)\n" +
            "• Dislivello salita rientro:  +${est.estimatedReturnClimbM} m\n" +
            "(Stima calcolata sul tuo passo medio e pendenza di ritorno)"
        }

        AlertDialog.Builder(this)
            .setTitle("🕒 Orario & Rientro Previsto")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("active_nav_id", currentNavId)
    }

    private fun tagForNav(navId: Int): String = when (navId) {
        R.id.nav_map -> "map"
        R.id.nav_coach -> "coach"
        R.id.nav_history -> "history"
        R.id.nav_profile -> "profile"
        else -> "tracker"
    }

    private fun createFragmentForNav(navId: Int): Fragment = when (navId) {
        R.id.nav_map -> MapFragment()
        R.id.nav_coach -> CoachFragment()
        R.id.nav_history -> HistoryFragment()
        R.id.nav_profile -> ProfileFragment()
        else -> TrackerFragment()
    }

    private fun showTabFragment(navId: Int, isInitialSetup: Boolean) {
        val fm = supportFragmentManager
        if (!isInitialSetup && currentNavId == R.id.nav_profile && navId != R.id.nav_profile) {
            (fm.findFragmentByTag("profile") as? ProfileFragment)?.saveProfileSilently()
        }

        currentNavId = navId
        val targetTag = tagForNav(navId)
        val existingTarget = fm.findFragmentByTag(targetTag)
        val target = existingTarget ?: createFragmentForNav(navId)

        val tx = fm.beginTransaction()
        for (f in fm.fragments) {
            if (f.tag != targetTag && f.isAdded && !f.isHidden) {
                tx.hide(f)
            }
        }
        if (existingTarget == null) {
            tx.add(R.id.fragmentContainer, target, targetTag)
        } else {
            tx.show(target)
        }
        tx.commitAllowingStateLoss()

        // Aggiorna la vista SOLO se il Fragment esiste già e ha la vista creata
        if (!isInitialSetup && target.isAdded && target.view != null) {
            when (target) {
                is TrackerFragment -> target.refreshCoupleCards()
                is MapFragment -> target.onTabSelected()
                is CoachFragment -> target.refreshCoachView()
                is HistoryFragment -> target.refreshHistoryView()
                is ProfileFragment -> target.refreshProfileView()
            }
        }
    }

    fun navigateToTab(navId: Int) {
        if (bottomNav.selectedItemId != navId) {
            bottomNav.selectedItemId = navId
        } else {
            showTabFragment(navId, isInitialSetup = false)
        }
    }

    fun consumePendingWorkoutForMap(): WorkoutRecord? {
        val w = pendingWorkoutForMap
        pendingWorkoutForMap = null
        return w
    }

    fun openWorkoutOnCaiMap(record: WorkoutRecord) {
        pendingWorkoutForMap = record
        navigateToTab(R.id.nav_map)
        val mapFrag = supportFragmentManager.findFragmentByTag("map") as? MapFragment
        if (mapFrag != null && mapFrag.isAdded && mapFrag.view != null) {
            pendingWorkoutForMap = null
            mapFrag.showWorkoutRoute(record)
        }
    }

    fun refreshAllTabsAfterRestore() {
        val fm = supportFragmentManager
        (fm.findFragmentByTag("tracker") as? TrackerFragment)?.refreshCoupleCards()
        (fm.findFragmentByTag("coach") as? CoachFragment)?.refreshCoachView()
        (fm.findFragmentByTag("history") as? HistoryFragment)?.refreshHistoryView()
        (fm.findFragmentByTag("profile") as? ProfileFragment)?.refreshProfileView()
    }

    fun requestPermissionsAndStartTracking() {
        (supportFragmentManager.findFragmentByTag("profile") as? ProfileFragment)?.saveProfileSilently()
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

    fun launchTrackingService(action: String) {
        val intent = Intent(this, LocationTrackingService::class.java).apply {
            this.action = action
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && action == LocationTrackingService.ACTION_START) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun observeTopBarGpsBadge() {
        lifecycleScope.launch {
            TrackingRepository.stats.collect { st ->
                tvGpsBadge.text = when {
                    !st.isTracking -> "● GPS PRONTO"
                    st.isPaused -> "● IN PAUSA"
                    st.isAutoPaused -> "● AUTO-PAUSA"
                    else -> "● GPS ATTIVO"
                }
            }
        }
    }
}
