package com.trektrack.gps

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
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
    private lateinit var btnToggleTheme: ImageButton
    private lateinit var tvGpsBadge: TextView
    private lateinit var bottomNav: BottomNavigationView

    private lateinit var trackerFragment: TrackerFragment
    private lateinit var mapFragment: MapFragment
    private lateinit var coachFragment: CoachFragment
    private lateinit var historyFragment: HistoryFragment
    private lateinit var profileFragment: ProfileFragment
    private var activeFragment: Fragment? = null

    private var currentNavId: Int = R.id.nav_tracker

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
        TrackingRepository.loadSettingsAndHistory(this)
        val desiredNightMode = if (TrackingRepository.isDarkTheme) {
            AppCompatDelegate.MODE_NIGHT_YES
        } else {
            AppCompatDelegate.MODE_NIGHT_NO
        }
        if (AppCompatDelegate.getDefaultNightMode() != desiredNightMode) {
            AppCompatDelegate.setDefaultNightMode(desiredNightMode)
        }

        super.onCreate(savedInstanceState)

        // Inizializzazione sicura osmdroid PRIMA dell'inflate dei Fragment
        try {
            val osmPrefs = applicationContext.getSharedPreferences("osmdroid_prefs", Context.MODE_PRIVATE)
            val osmCfg = Configuration.getInstance()
            osmCfg.load(applicationContext, osmPrefs)
            osmCfg.userAgentValue = "TrekTrackGPS/4.0 (Android; PersonalHikingApp)"
            val basePath = File(filesDir, "osmdroid")
            if (!basePath.exists()) basePath.mkdirs()
            osmCfg.osmdroidBasePath = basePath
            val tileCache = File(basePath, "tiles")
            if (!tileCache.exists()) tileCache.mkdirs()
            osmCfg.osmdroidTileCache = tileCache
        } catch (_: Exception) {}

        setContentView(R.layout.activity_main)

        tvAppTitle = findViewById(R.id.tvAppTitle)
        btnToggleTheme = findViewById(R.id.btnToggleTheme)
        tvGpsBadge = findViewById(R.id.tvGpsBadge)
        bottomNav = findViewById(R.id.bottomNav)

        val versionLabel = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "4.0"
        } catch (_: Exception) { "4.0" }
        tvAppTitle.text = "🥾 TrekTrack $versionLabel"

        btnToggleTheme.setOnClickListener {
            val newDark = !TrackingRepository.isDarkTheme
            TrackingRepository.setDarkTheme(this, newDark)
            AppCompatDelegate.setDefaultNightMode(
                if (newDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
        }

        currentNavId = savedInstanceState?.getInt("active_nav_id", R.id.nav_tracker) ?: R.id.nav_tracker
        setupFragments(savedInstanceState)

        bottomNav.setOnItemSelectedListener { item ->
            switchToNavItem(item.itemId)
            true
        }
        bottomNav.selectedItemId = currentNavId

        observeTopBarGpsBadge()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("active_nav_id", currentNavId)
    }

    private fun setupFragments(savedInstanceState: Bundle?) {
        val fm = supportFragmentManager
        if (savedInstanceState == null) {
            trackerFragment = TrackerFragment()
            mapFragment = MapFragment()
            coachFragment = CoachFragment()
            historyFragment = HistoryFragment()
            profileFragment = ProfileFragment()

            fm.beginTransaction()
                .add(R.id.fragmentContainer, profileFragment, "profile").hide(profileFragment)
                .add(R.id.fragmentContainer, historyFragment, "history").hide(historyFragment)
                .add(R.id.fragmentContainer, coachFragment, "coach").hide(coachFragment)
                .add(R.id.fragmentContainer, mapFragment, "map").hide(mapFragment)
                .add(R.id.fragmentContainer, trackerFragment, "tracker")
                .commitNow()
            activeFragment = trackerFragment
        } else {
            trackerFragment = (fm.findFragmentByTag("tracker") as? TrackerFragment) ?: TrackerFragment()
            mapFragment = (fm.findFragmentByTag("map") as? MapFragment) ?: MapFragment()
            coachFragment = (fm.findFragmentByTag("coach") as? CoachFragment) ?: CoachFragment()
            historyFragment = (fm.findFragmentByTag("history") as? HistoryFragment) ?: HistoryFragment()
            profileFragment = (fm.findFragmentByTag("profile") as? ProfileFragment) ?: ProfileFragment()

            activeFragment = when (currentNavId) {
                R.id.nav_map -> mapFragment
                R.id.nav_coach -> coachFragment
                R.id.nav_history -> historyFragment
                R.id.nav_profile -> profileFragment
                else -> trackerFragment
            }
            fm.beginTransaction().apply {
                listOf(trackerFragment, mapFragment, coachFragment, historyFragment, profileFragment).forEach { f ->
                    if (f == activeFragment) show(f) else hide(f)
                }
            }.commitNow()
        }
    }

    fun navigateToTab(navId: Int) {
        if (bottomNav.selectedItemId != navId) {
            bottomNav.selectedItemId = navId
        } else {
            switchToNavItem(navId)
        }
    }

    private fun switchToNavItem(navId: Int) {
        if (currentNavId == R.id.nav_profile && navId != R.id.nav_profile) {
            profileFragment.saveProfileSilently()
        }
        currentNavId = navId
        val target: Fragment = when (navId) {
            R.id.nav_map -> mapFragment
            R.id.nav_coach -> coachFragment
            R.id.nav_history -> historyFragment
            R.id.nav_profile -> profileFragment
            else -> trackerFragment
        }
        val current = activeFragment
        if (current != target) {
            val tx = supportFragmentManager.beginTransaction()
            if (current != null) tx.hide(current)
            tx.show(target)
            tx.commit()
            activeFragment = target
        }

        when (target) {
            is TrackerFragment -> target.refreshCoupleCards()
            is MapFragment -> target.onTabSelected()
            is CoachFragment -> target.refreshCoachView()
            is HistoryFragment -> target.refreshHistoryView()
            is ProfileFragment -> target.refreshProfileView()
        }
    }

    fun openWorkoutOnCaiMap(record: WorkoutRecord) {
        navigateToTab(R.id.nav_map)
        mapFragment.showWorkoutRoute(record)
    }

    fun refreshAllTabsAfterRestore() {
        trackerFragment.refreshCoupleCards()
        coachFragment.refreshCoachView()
        historyFragment.refreshHistoryView()
        profileFragment.refreshProfileView()
    }

    fun requestPermissionsAndStartTracking() {
        profileFragment.saveProfileSilently()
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
