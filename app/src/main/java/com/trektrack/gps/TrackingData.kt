package com.trektrack.gps

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class UserProfile(
    val name: String = "Io",
    val sex: String = "M",
    val age: Int = 55,
    val weightKg: Double = 78.0,
    val heightCm: Int = 175,
    val packKg: Double = 0.0
) {
    fun calculateBMR(): Double {
        return if (sex == "M") {
            (10.0 * weightKg) + (6.25 * heightCm) - (5.0 * age) + 5.0
        } else {
            (10.0 * weightKg) + (6.25 * heightCm) - (5.0 * age) - 161.0
        }
    }

    fun estimatedMaxHr(): Int = (208.0 - 0.7 * age).toInt()
}

// status: 0 = Da fare, 1 = Fatta, 2 = Saltata
data class CoachPlanSession(
    val dateTimestampMs: Long,
    val dayTitle: String,
    val sessionTitle: String,
    val description: String,
    val phasesSummary: String,
    val targetMinutes: Int,
    val targetSpeedKmh: Double,
    val targetKcal: Int,
    val targetGainM: Int,
    var status: Int = 0,
    val isRecoverySession: Boolean = false
)

data class GpsTrackPoint(
    val lat: Double,
    val lon: Double,
    val ele: Double,
    val timestampMs: Long
)

data class GpsWaypoint(
    val name: String,
    val lat: Double,
    val lon: Double,
    val ele: Double,
    val timestampMs: Long
)

data class LiveStats(
    val isTracking: Boolean = false,
    val isPaused: Boolean = false,
    val isAutoPaused: Boolean = false,
    val distanceMeters: Double = 0.0,
    val elevationGain: Double = 0.0,
    val elevationLoss: Double = 0.0,
    val currentAltitude: Double? = null,
    val accuracyMeters: Float? = null,
    val currentSlopePercent: Double = 0.0,
    val instantSpeedKmh: Double = 0.0,
    val vamMetersPerHour: Double = 0.0,
    val elapsedSeconds: Long = 0L,
    val movingSeconds: Long = 0L,
    val stepsCount: Int = 0,
    val caloriesP1: Int = 0,
    val caloriesP2: Int = 0,
    val startLat: Double? = null,
    val startLon: Double? = null,
    val currentLat: Double? = null,
    val currentLon: Double? = null,
    val waypointsCount: Int = 0,
    val motionlessAlertTriggered: Boolean = false
)

data class WorkoutRecord(
    val id: Long,
    val dateLabel: String,
    val distanceKm: Double,
    val gainMeters: Int,
    val lossMeters: Int,
    val durationSeconds: Long,
    val movingSeconds: Long,
    val steps: Int,
    val p1Name: String,
    val p1Kcal: Int,
    val coupleEnabled: Boolean,
    val p2Name: String,
    val p2Kcal: Int,
    val gpxFileName: String?,
    val altitudeProfile: List<Float> = emptyList(),
    val routeCoords: List<String> = emptyList()
)

object TrackingRepository {
    private const val PREFS_NAME = "trektrack_prefs"

    private val _stats = MutableStateFlow(LiveStats())
    val stats: StateFlow<LiveStats> = _stats.asStateFlow()

    private val _suggestedClimbs = MutableStateFlow<List<NearbyClimb>>(emptyList())
    val suggestedClimbs: StateFlow<List<NearbyClimb>> = _suggestedClimbs.asStateFlow()

    fun updateSuggestedClimbs(climbs: List<NearbyClimb>) {
        _suggestedClimbs.value = climbs
    }

    var profile1 = UserProfile("Io", "M", 55, 78.0, 175, 0.0)
    var profile2 = UserProfile("Moglie", "F", 52, 62.0, 165, 0.0)
    var isCoupleMode: Boolean = true
    var voiceAlertsEnabled: Boolean = true
    var voiceIntervalMode: Int = 0
    var autoPauseEnabled: Boolean = true
    var safetyAlertEnabled: Boolean = false
    var emergencyPhone: String = ""
    var isDarkTheme: Boolean = true

    var coachGoalIndex: Int = 0
    var coachDaysIndex: Int = 1
    var coachWeeklyHoursIndex: Int = 1
    var coachTerrainIndex: Int = 1
    var coachCycleWeek: Int = 1
    var coachDiscomfortMode: Int = 0
    var weeklyKcalTarget: Int = 1800

    val coachSessions = mutableListOf<CoachPlanSession>()
    private var lastSkippedBackup: List<CoachPlanSession>? = null
    var activeCoachSession: CoachPlanSession? = null

    private val trackPoints = mutableListOf<GpsTrackPoint>()
    private val waypoints = mutableListOf<GpsWaypoint>()
    private val historyList = mutableListOf<WorkoutRecord>()
    private var dbHelper: TrekTrackDatabase? = null
    private var loadedOnce = false

    private fun db(context: Context): TrekTrackDatabase {
        val current = dbHelper
        if (current != null) return current
        val created = TrekTrackDatabase(context.applicationContext)
        dbHelper = created
        return created
    }

    fun updateStats(newStats: LiveStats) {
        _stats.value = newStats
    }

    fun clearTrackData() {
        synchronized(trackPoints) { trackPoints.clear() }
        synchronized(waypoints) { waypoints.clear() }
    }

    fun addTrackPoint(pt: GpsTrackPoint) {
        synchronized(trackPoints) { trackPoints.add(pt) }
    }

    fun getTrackPointsSnapshot(): List<GpsTrackPoint> {
        synchronized(trackPoints) { return trackPoints.toList() }
    }

    fun getWaypointsSnapshot(): List<GpsWaypoint> {
        synchronized(waypoints) { return waypoints.toList() }
    }

    fun addCustomWaypoint(label: String): Boolean {
        val st = _stats.value
        val lat = st.currentLat ?: return false
        val lon = st.currentLon ?: return false
        val ele = st.currentAltitude ?: 0.0
        synchronized(waypoints) {
            waypoints.add(GpsWaypoint(label, lat, lon, ele, System.currentTimeMillis()))
            _stats.value = _stats.value.copy(waypointsCount = waypoints.size)
        }
        return true
    }

    fun calculateCalories(
        profile: UserProfile,
        distKm: Double,
        gainM: Double,
        lossM: Double,
        durationSec: Long
    ): Int {
        if (durationSec <= 0L && distKm <= 0.0) return 0
        val totalMassKg = profile.weightKg + profile.packKg
        val bmrHourly = profile.calculateBMR() / 24.0
        val hours = durationSec / 3600.0
        val baseKcal = bmrHourly * hours
        val flatKcal = 0.78 * totalMassKg * distKm
        val climbKcal = (gainM / 100.0) * 10.5 * (totalMassKg / 75.0)
        val descentKcal = (lossM / 100.0) * 2.2 * (totalMassKg / 75.0)
        return (baseKcal + flatKcal + climbKcal + descentKcal).toInt()
    }

    fun getJointFatigueLevel(): Pair<Int, String> {
        if (coachDiscomfortMode == 2) {
            return Pair(2, "🩹 Fastidio Articolare attivo: piano adattato in pianura blanda (max 40 min, zero discese).")
        }
        if (coachDiscomfortMode == 1) {
            return Pair(1, "🩹 Affaticamento Muscolare attivo: intensità e dislivelli ridotti del 35% per recupero.")
        }

        val threeDaysAgo = System.currentTimeMillis() - (3L * 24L * 3600L * 1000L)
        val recent = historyList.filter { it.id >= threeDaysAgo }
        if (recent.isEmpty()) return Pair(0, "🟢 Recupero Ottimale: condizione ideale per la progressione.")

        val recentLoss = recent.sumOf { it.lossMeters }
        val recentKm = recent.sumOf { it.distanceKm }
        val fatigueScore = (recentKm * 10.0) + (recentLoss / 8.0)

        return when {
            fatigueScore >= 140.0 || recentLoss >= 300 -> Pair(
                2,
                "🔴 Carico Articolare Alto (D- ${recentLoss}m / ${String.format(Locale.ITALY, "%.1f", recentKm)}km in 72h): scarico consigliato."
            )
            fatigueScore >= 75.0 || recentLoss >= 150 -> Pair(
                1,
                "🟡 Carico Moderato (${String.format(Locale.ITALY, "%.1f", recentKm)}km in 72h): evita discese ripide."
            )
            else -> Pair(
                0,
                "🟢 Recupero Ottimale (${String.format(Locale.ITALY, "%.1f", recentKm)}km in 72h): pronto per il piano."
            )
        }
    }

    fun readSavedDarkTheme(context: Context): Boolean {
        return try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean("dark_theme", true)
        } catch (_: Exception) {
            true
        }
    }

    fun setDarkTheme(context: Context, dark: Boolean) {
        isDarkTheme = dark
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("dark_theme", dark).apply()
    }

    fun generateCoachPlan(
        context: Context,
        goalIdx: Int,
        daysIdx: Int,
        hoursIdx: Int,
        terrainIdx: Int,
        cycleWeek: Int = coachCycleWeek,
        kcalTarget: Int = weeklyKcalTarget
    ) {
        coachGoalIndex = goalIdx
        coachDaysIndex = daysIdx
        coachWeeklyHoursIndex = hoursIdx
        coachTerrainIndex = terrainIdx
        coachCycleWeek = cycleWeek.coerceIn(1, 4)
        weeklyKcalTarget = kcalTarget.coerceIn(500, 12000)
        lastSkippedBackup = null

        coachSessions.clear()
        coachSessions.addAll(
            CoachEngine.generateSessions(
                profile = profile1,
                goalIdx = coachGoalIndex,
                daysIdx = coachDaysIndex,
                hoursIdx = coachWeeklyHoursIndex,
                terrainIdx = coachTerrainIndex,
                cycleWeek = coachCycleWeek,
                discomfortMode = coachDiscomfortMode
            )
        )
        persistCoachPlan(context)
    }

    fun replaceCoachSessions(context: Context, newSessions: List<CoachPlanSession>) {
        coachSessions.clear()
        coachSessions.addAll(newSessions)
        persistCoachPlan(context)
    }

    fun setDiscomfortModeAndRecalculate(context: Context, newDiscomfortMode: Int) {
        coachDiscomfortMode = newDiscomfortMode
        val baseGainPerHour = when (coachTerrainIndex) {
            0 -> 40
            1 -> 180
            else -> 350
        }
        for (i in coachSessions.indices) {
            val s = coachSessions[i]
            if (s.status == 0) {
                coachSessions[i] = CoachEngine.buildVariedSession(
                    profile = profile1,
                    sessionIndex = i + 1,
                    totalSessions = coachSessions.size,
                    dateTs = s.dateTimestampMs,
                    dayTitle = s.dayTitle,
                    sessMin = s.targetMinutes,
                    goalIdx = coachGoalIndex,
                    baseGainPerHour = baseGainPerHour,
                    isScaricoWeek = (coachCycleWeek == 4),
                    discomfort = coachDiscomfortMode
                )
            }
        }
        persistCoachPlan(context)
    }

    fun markCoachSessionDone(context: Context, index: Int) {
        if (index !in coachSessions.indices) return
        val current = coachSessions[index]
        current.status = if (current.status == 1) 0 else 1
        persistCoachPlan(context)
    }

    fun areAllCoachSessionsCompleted(): Boolean {
        return coachSessions.isNotEmpty() && coachSessions.all { it.status == 1 || it.status == 2 }
    }

    fun toggleCoachSessionSkipped(context: Context, index: Int): Pair<Boolean, String> {
        if (index !in coachSessions.indices) return Pair(false, "")
        val target = coachSessions[index]

        if (target.status == 2) {
            val backup = lastSkippedBackup
            if (backup != null) {
                coachSessions.clear()
                coachSessions.addAll(backup.map { it.copy() })
                lastSkippedBackup = null
            } else {
                target.status = 0
                val recIdx = coachSessions.indexOfLast {
                    it.isRecoverySession && it.sessionTitle == target.sessionTitle && it.status == 0
                }
                if (recIdx >= 0 && recIdx != index) {
                    coachSessions.removeAt(recIdx)
                }
            }
            persistCoachPlan(context)
            return Pair(false, "Salto annullato: sedute ripristinate.")
        }

        lastSkippedBackup = coachSessions.map { it.copy() }
        val lostMinutes = target.targetMinutes
        val lostGain = target.targetGainM
        target.status = 2

        val remainingIndices = coachSessions.indices.filter { coachSessions[it].status == 0 }
        if (remainingIndices.isNotEmpty()) {
            val extraMinPerSession = (lostMinutes / remainingIndices.size).coerceAtMost(20)
            val extraGainPerSession = (lostGain / remainingIndices.size).coerceAtMost(100)
            for (rIdx in remainingIndices) {
                val old = coachSessions[rIdx]
                val newMin = (old.targetMinutes + extraMinPerSession).coerceAtMost(125)
                val newGain = old.targetGainM + extraGainPerSession
                val estDist = old.targetSpeedKmh * (newMin / 60.0)
                val newKcal = calculateCalories(profile1, estDist, newGain.toDouble(), newGain.toDouble(), newMin * 60L)
                coachSessions[rIdx] = old.copy(
                    targetMinutes = newMin,
                    targetGainM = newGain,
                    targetKcal = newKcal,
                    isRecoverySession = true
                )
            }
            persistCoachPlan(context)
            return Pair(true, "Seduta saltata: +${extraMinPerSession}' ridistribuiti sulle ${remainingIndices.size} uscite restanti.")
        } else {
            val nextCal = Calendar.getInstance().apply {
                timeInMillis = target.dateTimestampMs
                add(Calendar.DAY_OF_YEAR, 1)
            }
            val newTs = nextCal.timeInMillis
            val newDayLabel = CoachEngine.formatCalendarDayLabel(newTs)
            coachSessions.add(
                target.copy(
                    dateTimestampMs = newTs,
                    dayTitle = newDayLabel,
                    status = 0,
                    isRecoverySession = true
                )
            )
            persistCoachPlan(context)
            return Pair(true, "Ultima seduta saltata: recupero fissato per $newDayLabel.")
        }
    }

    private fun persistCoachPlan(context: Context) {
        val arr = JSONArray()
        for (s in coachSessions) {
            arr.put(JSONObject().apply {
                put("dateTimestampMs", s.dateTimestampMs)
                put("dayTitle", s.dayTitle)
                put("sessionTitle", s.sessionTitle)
                put("description", s.description)
                put("phasesSummary", s.phasesSummary)
                put("targetMinutes", s.targetMinutes)
                put("targetSpeedKmh", s.targetSpeedKmh)
                put("targetKcal", s.targetKcal)
                put("targetGainM", s.targetGainM)
                put("status", s.status)
                put("isRecoverySession", s.isRecoverySession)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            putInt("coach_goal", coachGoalIndex)
            putInt("coach_days", coachDaysIndex)
            putInt("coach_hours", coachWeeklyHoursIndex)
            putInt("coach_terrain", coachTerrainIndex)
            putInt("coach_cycle_week", coachCycleWeek)
            putInt("coach_discomfort", coachDiscomfortMode)
            putInt("coach_weekly_kcal", weeklyKcalTarget)
            putString("coach_plan_json", arr.toString())
            apply()
        }
    }

    fun loadSettingsAndHistory(context: Context, forceReload: Boolean = false) {
        if (loadedOnce && !forceReload) return
        loadedOnce = true

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        isDarkTheme = prefs.getBoolean("dark_theme", true)

        profile1 = UserProfile(
            name = prefs.getString("p1_name", "Io") ?: "Io",
            sex = prefs.getString("p1_sex", "M") ?: "M",
            age = prefs.getInt("p1_age", 55),
            weightKg = prefs.getFloat("p1_weight", 78.0f).toDouble(),
            heightCm = prefs.getInt("p1_height", 175),
            packKg = prefs.getFloat("p1_pack", 0.0f).toDouble()
        )
        profile2 = UserProfile(
            name = prefs.getString("p2_name", "Moglie") ?: "Moglie",
            sex = prefs.getString("p2_sex", "F") ?: "F",
            age = prefs.getInt("p2_age", 52),
            weightKg = prefs.getFloat("p2_weight", 62.0f).toDouble(),
            heightCm = prefs.getInt("p2_height", 165),
            packKg = prefs.getFloat("p2_pack", 0.0f).toDouble()
        )
        isCoupleMode = prefs.getBoolean("couple_mode", true)
        voiceAlertsEnabled = prefs.getBoolean("voice_alerts", true)
        voiceIntervalMode = prefs.getInt("voice_interval_mode", 0)
        autoPauseEnabled = prefs.getBoolean("auto_pause", true)
        safetyAlertEnabled = prefs.getBoolean("safety_alert", false)
        emergencyPhone = prefs.getString("emergency_phone", "") ?: ""

        coachGoalIndex = prefs.getInt("coach_goal", 0)
        coachDaysIndex = prefs.getInt("coach_days", 1)
        coachWeeklyHoursIndex = prefs.getInt("coach_hours", 1)
        coachTerrainIndex = prefs.getInt("coach_terrain", 1)
        coachCycleWeek = prefs.getInt("coach_cycle_week", 1)
        coachDiscomfortMode = prefs.getInt("coach_discomfort", 0)
        weeklyKcalTarget = prefs.getInt("coach_weekly_kcal", 1800)

        // Migrazione automatica protetta dal vecchio history_json (v3.x) al database SQLite v4.0
        try {
            val database = db(context)
            val migrated = prefs.getBoolean("sqlite_migrated_v4", false)
            if (!migrated) {
                val legacyJson = prefs.getString("history_json", "[]") ?: "[]"
                val legacyRecords = mutableListOf<WorkoutRecord>()
                try {
                    val arr = JSONArray(legacyJson)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val altArr = obj.optJSONArray("altProfile")
                        val altList = mutableListOf<Float>()
                        if (altArr != null) for (j in 0 until altArr.length()) altList.add(altArr.optDouble(j, 0.0).toFloat())
                        val coordsArr = obj.optJSONArray("routeCoords")
                        val coordsList = mutableListOf<String>()
                        if (coordsArr != null) for (j in 0 until coordsArr.length()) coordsList.add(coordsArr.optString(j, ""))

                        legacyRecords.add(
                            WorkoutRecord(
                                id = obj.getLong("id"),
                                dateLabel = obj.getString("dateLabel"),
                                distanceKm = obj.getDouble("distanceKm"),
                                gainMeters = obj.getInt("gainMeters"),
                                lossMeters = obj.getInt("lossMeters"),
                                durationSeconds = obj.getLong("durationSeconds"),
                                movingSeconds = obj.optLong("movingSeconds", obj.getLong("durationSeconds")),
                                steps = obj.getInt("steps"),
                                p1Name = obj.optString("p1Name", "Io"),
                                p1Kcal = obj.optInt("p1Kcal", 0),
                                coupleEnabled = obj.optBoolean("coupleEnabled", false),
                                p2Name = obj.optString("p2Name", "Moglie"),
                                p2Kcal = obj.optInt("p2Kcal", 0),
                                gpxFileName = if (obj.has("gpxFileName") && !obj.isNull("gpxFileName")) obj.getString("gpxFileName") else null,
                                altitudeProfile = altList,
                                routeCoords = coordsList
                            )
                        )
                    }
                    if (legacyRecords.isNotEmpty()) {
                        for (r in legacyRecords) database.insertWorkout(r)
                    }
                } catch (_: Exception) {}
                prefs.edit().putBoolean("sqlite_migrated_v4", true).apply()
            }

            historyList.clear()
            historyList.addAll(database.getAllWorkouts())
        } catch (_: Exception) {}

        coachSessions.clear()
        val rawPlan = prefs.getString("coach_plan_json", "") ?: ""
        if (rawPlan.isNotEmpty()) {
            try {
                val pArr = JSONArray(rawPlan)
                for (i in 0 until pArr.length()) {
                    val o = pArr.getJSONObject(i)
                    val legacyCompleted = o.optBoolean("completed", false)
                    val parsedStatus = o.optInt("status", if (legacyCompleted) 1 else 0)
                    val savedTs = o.optLong("dateTimestampMs", 0L)
                    val effectiveTs = if (savedTs > 0L) savedTs else {
                        Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, i * 2) }.timeInMillis
                    }
                    val rawDayTitle = o.optString("dayTitle", "")
                    val cleanDayTitle = if (rawDayTitle.startsWith("Seduta") || rawDayTitle.isEmpty()) {
                        CoachEngine.formatCalendarDayLabel(effectiveTs)
                    } else rawDayTitle

                    coachSessions.add(
                        CoachPlanSession(
                            dateTimestampMs = effectiveTs,
                            dayTitle = cleanDayTitle,
                            sessionTitle = o.getString("sessionTitle"),
                            description = o.getString("description"),
                            phasesSummary = o.optString("phasesSummary", "10' Risc. → Fase Centrale → 8' Defat."),
                            targetMinutes = o.getInt("targetMinutes"),
                            targetSpeedKmh = o.getDouble("targetSpeedKmh"),
                            targetKcal = o.getInt("targetKcal"),
                            targetGainM = o.getInt("targetGainM"),
                            status = parsedStatus,
                            isRecoverySession = o.optBoolean("isRecoverySession", false)
                        )
                    )
                }
            } catch (_: Exception) {}
        }
        if (coachSessions.isEmpty()) {
            generateCoachPlan(context, coachGoalIndex, coachDaysIndex, coachWeeklyHoursIndex, coachTerrainIndex, coachCycleWeek, weeklyKcalTarget)
        }
    }

    fun saveProfiles(
        context: Context,
        p1: UserProfile,
        p2: UserProfile,
        couple: Boolean,
        voice: Boolean,
        voiceMode: Int,
        autoPause: Boolean,
        safety: Boolean,
        phone: String
    ) {
        profile1 = p1
        profile2 = p2
        isCoupleMode = couple
        voiceAlertsEnabled = voice
        voiceIntervalMode = voiceMode
        autoPauseEnabled = autoPause
        safetyAlertEnabled = safety
        emergencyPhone = phone

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            putString("p1_name", p1.name)
            putString("p1_sex", p1.sex)
            putInt("p1_age", p1.age)
            putFloat("p1_weight", p1.weightKg.toFloat())
            putInt("p1_height", p1.heightCm)
            putFloat("p1_pack", p1.packKg.toFloat())

            putString("p2_name", p2.name)
            putString("p2_sex", p2.sex)
            putInt("p2_age", p2.age)
            putFloat("p2_weight", p2.weightKg.toFloat())
            putInt("p2_height", p2.heightCm)
            putFloat("p2_pack", p2.packKg.toFloat())

            putBoolean("couple_mode", couple)
            putBoolean("voice_alerts", voice)
            putInt("voice_interval_mode", voiceMode)
            putBoolean("auto_pause", autoPause)
            putBoolean("safety_alert", safety)
            putString("emergency_phone", phone)
            apply()
        }

        val st = _stats.value
        val distKm = st.distanceMeters / 1000.0
        val activeSec = if (st.movingSeconds > 0) st.movingSeconds else st.elapsedSeconds
        val c1 = calculateCalories(profile1, distKm, st.elevationGain, st.elevationLoss, activeSec)
        val c2 = if (isCoupleMode) calculateCalories(profile2, distKm, st.elevationGain, st.elevationLoss, activeSec) else 0
        _stats.value = st.copy(caloriesP1 = c1, caloriesP2 = c2)
    }

    fun saveCurrentWorkout(context: Context): WorkoutRecord? {
        val st = _stats.value
        if (st.distanceMeters < 20.0 && st.elapsedSeconds < 30L) return null

        val now = System.currentTimeMillis()
        val dateStr = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY).format(Date(now))
        val fileStamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.ITALY).format(Date(now))
        val gpxName = "TrekTrack_$fileStamp.gpx"

        val ptsSnapshot = getTrackPointsSnapshot()
        val wptSnapshot = getWaypointsSnapshot()

        val savedGpx = GpxManager.writeGpxFile(context, gpxName, dateStr, ptsSnapshot, wptSnapshot)
        val sampledAlt = sampleAltitudeProfile(ptsSnapshot, 40)
        val sampledCoords = sampleRouteCoords(ptsSnapshot, 18)

        val record = WorkoutRecord(
            id = now,
            dateLabel = dateStr,
            distanceKm = st.distanceMeters / 1000.0,
            gainMeters = st.elevationGain.toInt(),
            lossMeters = st.elevationLoss.toInt(),
            durationSeconds = st.elapsedSeconds,
            movingSeconds = if (st.movingSeconds > 0) st.movingSeconds else st.elapsedSeconds,
            steps = st.stepsCount,
            p1Name = profile1.name,
            p1Kcal = st.caloriesP1,
            coupleEnabled = isCoupleMode,
            p2Name = profile2.name,
            p2Kcal = st.caloriesP2,
            gpxFileName = savedGpx,
            altitudeProfile = sampledAlt,
            routeCoords = sampledCoords
        )

        activeCoachSession?.let { active ->
            val idx = coachSessions.indexOf(active)
            if (idx >= 0) {
                coachSessions[idx].status = 1
                persistCoachPlan(context)
            }
            activeCoachSession = null
        }

        db(context).insertWorkout(record)
        historyList.add(0, record)
        return record
    }

    fun restoreAllWorkouts(context: Context, restored: List<WorkoutRecord>) {
        val sorted = restored.sortedByDescending { it.id }
        db(context).replaceAllWorkouts(sorted)
        historyList.clear()
        historyList.addAll(sorted)
    }

    fun deleteWorkout(context: Context, id: Long) {
        val target = historyList.find { it.id == id }
        if (target?.gpxFileName != null) {
            try {
                File(File(context.filesDir, "gpx"), target.gpxFileName).delete()
            } catch (_: Exception) {}
        }
        db(context).deleteWorkout(id)
        historyList.removeAll { it.id == id }
    }

    fun getHistory(): List<WorkoutRecord> = historyList.toList()

    private fun sampleAltitudeProfile(pts: List<GpsTrackPoint>, maxSamples: Int): List<Float> {
        if (pts.size < 2) return emptyList()
        if (pts.size <= maxSamples) return pts.map { it.ele.toFloat() }
        val step = (pts.size - 1).toDouble() / (maxSamples - 1)
        return (0 until maxSamples).map { i -> pts[(i * step).toInt()].ele.toFloat() }
    }

    private fun sampleRouteCoords(pts: List<GpsTrackPoint>, maxWaypoints: Int): List<String> {
        if (pts.isEmpty()) return emptyList()
        if (pts.size <= maxWaypoints) {
            return pts.map { String.format(Locale.US, "%.5f,%.5f", it.lat, it.lon) }
        }
        val step = (pts.size - 1).toDouble() / (maxWaypoints - 1)
        return (0 until maxWaypoints).map { i ->
            val p = pts[(i * step).toInt()]
            String.format(Locale.US, "%.5f,%.5f", p.lat, p.lon)
        }
    }
}
