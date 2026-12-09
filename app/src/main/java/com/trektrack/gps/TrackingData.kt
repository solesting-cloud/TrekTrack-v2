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

    var profile1 = UserProfile("Io", "M", 55, 78.0, 175, 0.0)
    var profile2 = UserProfile("Moglie", "F", 52, 62.0, 165, 0.0)
    var isCoupleMode: Boolean = true
    var voiceAlertsEnabled: Boolean = true
    var voiceIntervalMode: Int = 0
    var autoPauseEnabled: Boolean = true
    var safetyAlertEnabled: Boolean = false
    var emergencyPhone: String = ""

    var coachGoalIndex: Int = 0      // 0=Dimagrimento, 1=Resistenza Aerobica, 2=Salita/Trekking, 3=Camminata Veloce
    var coachDaysIndex: Int = 1      // 0=2gg, 1=3gg, 2=4gg, 3=5gg
    var coachDurationIndex: Int = 1  // 0=45m, 1=60m, 2=75m, 3=90m
    var coachTerrainIndex: Int = 1   // 0=Pianura, 1=Misto Collinare, 2=Salita Impegnativa
    var weeklyKcalTarget: Int = 1800
    val coachSessions = mutableListOf<CoachPlanSession>()
    var activeCoachSession: CoachPlanSession? = null

    private val trackPoints = mutableListOf<GpsTrackPoint>()
    private val waypoints = mutableListOf<GpsWaypoint>()
    private val historyList = mutableListOf<WorkoutRecord>()

    fun updateStats(newStats: LiveStats) {
        _stats.value = newStats
    }

    fun clearTrackData() {
        synchronized(trackPoints) { trackPoints.clear() }
        synchronized(waypoints) { waypoints.clear() }
    }

    fun addTrackPoint(pt: GpsTrackPoint) {
        synchronized(trackPoints) {
            trackPoints.add(pt)
        }
    }

    fun getTrackPointsSnapshot(): List<GpsTrackPoint> {
        synchronized(trackPoints) {
            return trackPoints.toList()
        }
    }

    fun getWaypointsSnapshot(): List<GpsWaypoint> {
        synchronized(waypoints) {
            return waypoints.toList()
        }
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
        val threeDaysAgo = System.currentTimeMillis() - (3L * 24L * 3600L * 1000L)
        val recent = historyList.filter { it.id >= threeDaysAgo }
        if (recent.isEmpty()) return Pair(0, "🟢 Recupero Ottimale: gambe fresche, pronto per qualsiasi seduta.")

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
                "🟢 Recupero Ottimale (${String.format(Locale.ITALY, "%.1f", recentKm)}km in 72h): condizione ideale."
            )
        }
    }

    fun formatCalendarDayLabel(timestampMs: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = timestampMs }
        val dayName = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "Lun"
            Calendar.TUESDAY -> "Mar"
            Calendar.WEDNESDAY -> "Mer"
            Calendar.THURSDAY -> "Gio"
            Calendar.FRIDAY -> "Ven"
            Calendar.SATURDAY -> "Sab"
            else -> "Dom"
        }
        val datePart = SimpleDateFormat("dd MMM", Locale.ITALY).format(Date(timestampMs))
        return "$dayName$datePart"
    }

    fun generateCoachPlan(
        context: Context,
        goalIdx: Int,
        daysIdx: Int,
        durIdx: Int,
        terrainIdx: Int,
        kcalTarget: Int = weeklyKcalTarget
    ) {
        coachGoalIndex = goalIdx
        coachDaysIndex = daysIdx
        coachDurationIndex = durIdx
        coachTerrainIndex = terrainIdx
        weeklyKcalTarget = kcalTarget.coerceIn(500, 10000)

        val twoWeeksAgo = System.currentTimeMillis() - (14L * 24L * 3600L * 1000L)
        val last14Days = historyList.filter { it.id >= twoWeeksAgo }
        val adaptationFactor = when {
            last14Days.size >= 6 -> 1.07
            last14Days.size in 3..5 -> 1.0
            else -> 0.92
        }

        val (fatigueLevel, _) = getJointFatigueLevel()
        val numSessions = daysIdx + 2
        val rawBaseMinutes = when (durIdx) {
            0 -> 45
            1 -> 60
            2 -> 75
            else -> 90
        }
        val baseMinutes = (rawBaseMinutes * adaptationFactor).toInt().coerceIn(35, 120)
        val baseGainPerHour = when (terrainIdx) {
            0 -> 40
            1 -> 180
            else -> 360
        }

        val dayOffsets = when (numSessions) {
            2 -> listOf(0, 3)
            3 -> listOf(0, 2, 5)
            4 -> listOf(0, 2, 4, 6)
            else -> listOf(0, 1, 3, 5, 6)
        }

        val baseCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 9)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        coachSessions.clear()
        for (i in 1..numSessions) {
            val offsetDays = dayOffsets.getOrElse(i - 1) { (i - 1) * 2 }
            val sessionCal = (baseCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offsetDays) }
            val ts = sessionCal.timeInMillis
            val dateLabel = formatCalendarDayLabel(ts)

            val isFirstAndTired = (i == 1 && fatigueLevel == 2)
            val isLongDay = (i == numSessions && numSessions >= 3 && !isFirstAndTired)
            val isSpeedOrHillDay = (i == 2 && numSessions >= 2 && !isFirstAndTired)

            val sessMin = when {
                isFirstAndTired -> 40
                isLongDay -> baseMinutes + 15
                isSpeedOrHillDay -> (baseMinutes - 5).coerceAtLeast(35)
                else -> baseMinutes
            }

            val warmMin = 10
            val coolMin = if (sessMin >= 50) 8 else 5
            val coreMin = (sessMin - warmMin - coolMin).coerceAtLeast(15)

            val (title, desc, phases, speedKmh, gainM) = if (isFirstAndTired) {
                Quint(
                    "Recupero Attivo Protettivo",
                    "Scarico ginocchia e quadricipiti in pianura.",
                    "10' Risc. → ${coreMin}' Pianura agile (4.8 km/h) →${coolMin}' Defat.",
                    4.9,
                    20
                )
            } else {
                when (goalIdx) {
                    0 -> {
                        val spd = if (isSpeedOrHillDay) 5.8 else 5.4
                        val g = ((sessMin / 60.0) * baseGainPerHour).toInt()
                        Quint(
                            if (isLongDay) "Fondo Brucia-Grassi Lungo" else if (isSpeedOrHillDay) "Passo Sostenuto Zona 2" else "Camminata Metabolica",
                            "Zona 2 lipidica (60-72% FC max) per consumo grassi.",
                            "${warmMin}' Risc. → ${coreMin}' Zona 2 (${spd} km/h) →${coolMin}' Defat.",
                            spd,
                            g
                        )
                    }
                    1 -> {
                        val spd = if (isLongDay) 5.5 else 5.8
                        val g = ((sessMin / 60.0) * baseGainPerHour * 1.1).toInt()
                        Quint(
                            if (isLongDay) "Lungo Aerobico Progressivo" else "Resistenza Cardiovascolare",
                            "Capacità aerobica con passo regolare.",
                            "${warmMin}' Risc. → ${coreMin}' Passo (${spd} km/h) →${coolMin}' Defat.",
                            spd,
                            g
                        )
                    }
                    2 -> {
                        val spd = if (isSpeedOrHillDay) 4.6 else 5.0
                        val g = ((sessMin / 60.0) * (baseGainPerHour + 180)).toInt()
                        Quint(
                            if (isSpeedOrHillDay) "Salita Continua & VAM" else "Trekking Dislivello D+",
                            "Spinta regolare in salita e controllo VAM.",
                            "${warmMin}' Pianura → ${coreMin}' Salita (D+ ${g}m) →${coolMin}' Scarico",
                            spd,
                            g
                        )
                    }
                    else -> {
                        val spd = if (isSpeedOrHillDay) 6.4 else 6.0
                        val g = ((sessMin / 60.0) * (baseGainPerHour * 0.7)).toInt()
                        Quint(
                            if (isSpeedOrHillDay) "Fartlek: 4' Veloci + 2' Rec." else "Camminata Sportiva Veloce",
                            "Passo rapido per stimolare la soglia aerobica.",
                            "${warmMin}' Risc. → ${coreMin}' Ritmo (${spd} km/h) →${coolMin}' Defat.",
                            spd,
                            g
                        )
                    }
                }
            }

            val estDistKm = speedKmh * (sessMin / 60.0)
            val estKcal = calculateCalories(profile1, estDistKm, gainM.toDouble(), gainM.toDouble(), sessMin * 60L)

            coachSessions.add(
                CoachPlanSession(
                    dateTimestampMs = ts,
                    dayTitle = dateLabel,
                    sessionTitle = title,
                    description = desc,
                    phasesSummary = phases,
                    targetMinutes = sessMin,
                    targetSpeedKmh = speedKmh,
                    targetKcal = estKcal,
                    targetGainM = gainM,
                    status = 0,
                    isRecoverySession = false
                )
            )
        }
        persistCoachPlan(context)
    }

    fun markCoachSessionDone(context: Context, index: Int) {
        if (index !in coachSessions.indices) return
        val current = coachSessions[index]
        current.status = if (current.status == 1) 0 else 1
        persistCoachPlan(context)
    }

    fun toggleCoachSessionSkipped(context: Context, index: Int): Pair<Boolean, String?> {
        if (index !in coachSessions.indices) return Pair(false, null)
        val target = coachSessions[index]

        // Se era già saltata, ANNULLA lo stato saltato e rimuove l'eventuale seduta di recupero collegata
        if (target.status == 2) {
            target.status = 0
            val recIdx = coachSessions.indexOfLast {
                it.isRecoverySession && it.sessionTitle == target.sessionTitle && it.status == 0
            }
            if (recIdx >= 0) {
                coachSessions.removeAt(recIdx)
            }
            persistCoachPlan(context)
            return Pair(false, null)
        }

        // Altrimenti la segna come saltata e aggiunge la seduta di recupero nel primo giorno libero successivo
        target.status = 2
        val maxTs = coachSessions.maxOfOrNull { it.dateTimestampMs } ?: System.currentTimeMillis()
        val nextCal = Calendar.getInstance().apply {
            timeInMillis = maxTs
            add(Calendar.DAY_OF_YEAR, 1)
        }
        val newTs = nextCal.timeInMillis
        val newDayLabel = formatCalendarDayLabel(newTs)

        val recoverySession = target.copy(
            dateTimestampMs = newTs,
            dayTitle = newDayLabel,
            status = 0,
            isRecoverySession = true
        )
        coachSessions.add(recoverySession)
        persistCoachPlan(context)
        return Pair(true, newDayLabel)
    }

    private data class Quint(val a: String, val b: String, val c: String, val d: Double, val e: Int)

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
            putInt("coach_dur", coachDurationIndex)
            putInt("coach_terrain", coachTerrainIndex)
            putInt("coach_weekly_kcal", weeklyKcalTarget)
            putString("coach_plan_json", arr.toString())
            apply()
        }
    }

    fun loadSettingsAndHistory(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
        coachDurationIndex = prefs.getInt("coach_dur", 1)
        coachTerrainIndex = prefs.getInt("coach_terrain", 1)
        weeklyKcalTarget = prefs.getInt("coach_weekly_kcal", 1800)

        historyList.clear()
        val rawJson = prefs.getString("history_json", "[]") ?: "[]"
        try {
            val arr = JSONArray(rawJson)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val altArr = obj.optJSONArray("altProfile")
                val altList = mutableListOf<Float>()
                if (altArr != null) {
                    for (j in 0 until altArr.length()) {
                        altList.add(altArr.optDouble(j, 0.0).toFloat())
                    }
                }
                val coordsArr = obj.optJSONArray("routeCoords")
                val coordsList = mutableListOf<String>()
                if (coordsArr != null) {
                    for (j in 0 until coordsArr.length()) {
                        coordsList.add(coordsArr.optString(j, ""))
                    }
                }
                historyList.add(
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
                    val effectiveTs = if (savedTs > 0L) {
                        savedTs
                    } else {
                        Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, i * 2) }.timeInMillis
                    }
                    val rawDayTitle = o.optString("dayTitle", "")
                    val cleanDayTitle = if (rawDayTitle.startsWith("Seduta") || rawDayTitle.isEmpty()) {
                        formatCalendarDayLabel(effectiveTs)
                    } else {
                        rawDayTitle
                    }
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
            generateCoachPlan(context, coachGoalIndex, coachDaysIndex, coachDurationIndex, coachTerrainIndex, weeklyKcalTarget)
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

        val savedGpx = writeGpxFile(context, gpxName, dateStr, ptsSnapshot, wptSnapshot)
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

        historyList.add(0, record)
        persistHistory(context)
        return record
    }

    private fun sampleAltitudeProfile(pts: List<GpsTrackPoint>, maxSamples: Int): List<Float> {
        if (pts.size < 2) return emptyList()
        if (pts.size <= maxSamples) return pts.map { it.ele.toFloat() }
        val step = (pts.size - 1).toDouble() / (maxSamples - 1)
        return (0 until maxSamples).map { i ->
            pts[(i * step).toInt()].ele.toFloat()
        }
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

    private fun writeGpxFile(
        context: Context,
        fileName: String,
        title: String,
        pts: List<GpsTrackPoint>,
        wpts: List<GpsWaypoint>
    ): String? {
        if (pts.isEmpty() && wpts.isEmpty()) return null
        return try {
            val dir = File(context.filesDir, "gpx")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, fileName)
            val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            val sb = StringBuilder()
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            sb.append("<gpx version=\"1.1\" creator=\"TrekTrack 3.4.1\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
            for (w in wpts) {
                sb.append("  <wpt lat=\"${w.lat}\" lon=\"${w.lon}\">\n")
                sb.append("    <ele>${String.format(Locale.US, "%.1f", w.ele)}</ele>\n")
                sb.append("    <time>${isoFmt.format(Date(w.timestampMs))}</time>\n")
                sb.append("    <name>${w.name.replace("&", "&amp;").replace("<", "&lt;")}</name>\n")
                sb.append("  </wpt>\n")
            }
            if (pts.isNotEmpty()) {
                sb.append("  <trk>\n    <name>Camminata $title</name>\n    <trkseg>\n")
                for (p in pts) {
                    sb.append("      <trkpt lat=\"${p.lat}\" lon=\"${p.lon}\">")
                    sb.append("<ele>${String.format(Locale.US, "%.1f", p.ele)}</ele>")
                    sb.append("<time>${isoFmt.format(Date(p.timestampMs))}</time>")
                    sb.append("</trkpt>\n")
                }
                sb.append("    </trkseg>\n  </trk>\n")
            }
            sb.append("</gpx>")
            file.writeText(sb.toString())
            fileName
        } catch (_: Exception) {
            null
        }
    }

    fun deleteWorkout(context: Context, id: Long) {
        val target = historyList.find { it.id == id }
        if (target?.gpxFileName != null) {
            try {
                File(File(context.filesDir, "gpx"), target.gpxFileName).delete()
            } catch (_: Exception) {}
        }
        historyList.removeAll { it.id == id }
        persistHistory(context)
    }

    fun getHistory(): List<WorkoutRecord> = historyList.toList()

    private fun persistHistory(context: Context) {
        val arr = JSONArray()
        for (item in historyList) {
            val altArr = JSONArray()
            for (v in item.altitudeProfile) altArr.put(v.toDouble())
            val coordsArr = JSONArray()
            for (c in item.routeCoords) coordsArr.put(c)
            val obj = JSONObject().apply {
                put("id", item.id)
                put("dateLabel", item.dateLabel)
                put("distanceKm", item.distanceKm)
                put("gainMeters", item.gainMeters)
                put("lossMeters", item.lossMeters)
                put("durationSeconds", item.durationSeconds)
                put("movingSeconds", item.movingSeconds)
                put("steps", item.steps)
                put("p1Name", item.p1Name)
                put("p1Kcal", item.p1Kcal)
                put("coupleEnabled", item.coupleEnabled)
                put("p2Name", item.p2Name)
                put("p2Kcal", item.p2Kcal)
                put("gpxFileName", item.gpxFileName ?: JSONObject.NULL)
                put("altProfile", altArr)
                put("routeCoords", coordsArr)
            }
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("history_json", arr.toString())
            .apply()
    }
}
