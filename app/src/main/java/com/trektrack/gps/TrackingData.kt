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

    // Preferenze e stato Coach v3.5
    var coachGoalIndex: Int = 0         // 0=Dimagrimento, 1=Resistenza Aerobica, 2=Forza & Salita, 3=Misto Variato
    var coachDaysIndex: Int = 1         // 0=2 uscite, 1=3 uscite, 2=4 uscite, 3=5 uscite
    var coachWeeklyHoursIndex: Int = 1  // 0=2h 00m, 1=3h 00m, 2=4h 30m, 3=6h 00m
    var coachTerrainIndex: Int = 1      // 0=Pianura, 1=Misto Collinare, 2=Salita / Montagna
    var coachCycleWeek: Int = 1         // 1=Base, 2=Carico (+8%), 3=Picco (+15%), 4=Scarico (-25%)
    var coachDiscomfortMode: Int = 0    // 0=Nessuno (OK), 1=Affaticamento muscolare, 2=Fastidio articolare / ginocchio
    var weeklyKcalTarget: Int = 1800

    val coachSessions = mutableListOf<CoachPlanSession>()
    private var lastSkippedBackup: List<CoachPlanSession>? = null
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
        return "$dayName $datePart"
    }

    private fun getWeeklyBudgetMinutes(hoursIdx: Int): Int {
        return when (hoursIdx) {
            0 -> 120 // 2h 00m
            1 -> 180 // 3h 00m
            2 -> 270 // 4h 30m
            else -> 360 // 6h 00m
        }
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

        // Progressione mesociclo 4 settimane: Base (1.0), Carico (1.08), Picco (1.15), Scarico (0.75)
        val cycleMultiplier = when (coachCycleWeek) {
            1 -> 1.00
            2 -> 1.08
            3 -> 1.15
            else -> 0.75
        }

        val numSessions = daysIdx + 2 // 2, 3, 4 o 5 uscite
        val totalWeekMin = (getWeeklyBudgetMinutes(hoursIdx) * cycleMultiplier).toInt()
        val avgSessionMin = (totalWeekMin / numSessions).coerceIn(30, 120)

        val baseGainPerHour = when (terrainIdx) {
            0 -> 40
            1 -> 180
            else -> 350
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

            val sessMin = when {
                numSessions >= 3 && i == numSessions -> (avgSessionMin * 1.20).toInt().coerceAtMost(130)
                numSessions >= 3 && i == 2 -> (avgSessionMin * 0.85).toInt().coerceAtLeast(30)
                else -> avgSessionMin
            }

            val sessionBuilt = buildVariedSession(
                sessionIndex = i,
                totalSessions = numSessions,
                dateTs = ts,
                dayTitle = dateLabel,
                sessMin = sessMin,
                goalIdx = goalIdx,
                baseGainPerHour = baseGainPerHour,
                isScaricoWeek = (coachCycleWeek == 4),
                discomfort = coachDiscomfortMode
            )
            coachSessions.add(sessionBuilt)
        }
        persistCoachPlan(context)
    }

    private fun buildVariedSession(
        sessionIndex: Int,
        totalSessions: Int,
        dateTs: Long,
        dayTitle: String,
        sessMin: Int,
        goalIdx: Int,
        baseGainPerHour: Int,
        isScaricoWeek: Boolean,
        discomfort: Int
    ): CoachPlanSession {
        val warmMin = 10
        val coolMin = if (sessMin >= 50) 8 else 5
        val coreMin = (sessMin - warmMin - coolMin).coerceAtLeast(12)

        // Adattamento immediato se c'è un fastidio fisico dichiarato
        if (discomfort == 2) {
            val safeMin = sessMin.coerceIn(25, 40)
            val safeCore = (safeMin - 15).coerceAtLeast(10)
            val estDist = 4.6 * (safeMin / 60.0)
            val estKcal = calculateCalories(profile1, estDist, 15.0, 15.0, safeMin * 60L)
            return CoachPlanSession(
                dateTimestampMs = dateTs,
                dayTitle = dayTitle,
                sessionTitle = "Scarico Articolare Protettivo",
                description = "Pianura uniforme a passo dolce, zero salite/discese.",
                phasesSummary = "10' Risc. dolce → ${safeCore}' Pianura (4.6 km/h) → 5' Defat.",
                targetMinutes = safeMin,
                targetSpeedKmh = 4.6,
                targetKcal = estKcal,
                targetGainM = 15,
                status = 0,
                isRecoverySession = true
            )
        }

        if (discomfort == 1 || isScaricoWeek) {
            val lightMin = (sessMin * 0.85).toInt().coerceAtLeast(30)
            val lightCore = (lightMin - 15).coerceAtLeast(15)
            val lightGain = ((lightMin / 60.0) * baseGainPerHour * 0.5).toInt()
            val estDist = 5.0 * (lightMin / 60.0)
            val estKcal = calculateCalories(profile1, estDist, lightGain.toDouble(), lightGain.toDouble(), lightMin * 60L)
            return CoachPlanSession(
                dateTimestampMs = dateTs,
                dayTitle = dayTitle,
                sessionTitle = if (discomfort == 1) "Recupero Muscolare Leggero" else "Settimana Scarico Aerobico",
                description = "Rigenerazione attiva in Zona 1-2 per assorbire i carichi.",
                phasesSummary = "10' Risc. → ${lightCore}' Passo facile (5.0 km/h) → 5' Defat.",
                targetMinutes = lightMin,
                targetSpeedKmh = 5.0,
                targetKcal = estKcal,
                targetGainM = lightGain,
                status = 0,
                isRecoverySession = true
            )
        }

        val isLastLong = (sessionIndex == totalSessions && totalSessions >= 3)
        val isMidIntensity = (sessionIndex == 2 && totalSessions >= 2)

        val (title, desc, phases, speedKmh, gainM) = when (goalIdx) {
            0 -> { // Dimagrimento / Brucia-Grassi
                when {
                    isLastLong -> {
                        val g = ((sessMin / 60.0) * baseGainPerHour).toInt()
                        Quint("Lungo Brucia-Grassi (Zona 2)", "Massima ossidazione lipidica a ritmo costante.", "${warmMin}' Risc. → ${coreMin}' Zona 2 (5.3 km/h) → ${coolMin}' Defat.", 5.3, g)
                    }
                    isMidIntensity -> {
                        val g = ((sessMin / 60.0) * baseGainPerHour * 1.15).toInt()
                        Quint("Variazioni Metaboliche", "Alterna 5' svelti + 3' recupero per alzare il dispendio.", "${warmMin}' Risc. → ${coreMin}' Fartlek (5.8 km/h) → ${coolMin}' Defat.", 5.8, g)
                    }
                    else -> {
                        val g = ((sessMin / 60.0) * baseGainPerHour * 0.9).toInt()
                        Quint("Fondo Lipidico Regolare", "Ritmo aerobico costante senza affanno.", "${warmMin}' Risc. → ${coreMin}' Costante (5.4 km/h) → ${coolMin}' Defat.", 5.4, g)
                    }
                }
            }
            1 -> { // Resistenza Aerobica
                when {
                    isLastLong -> {
                        val g = ((sessMin / 60.0) * baseGainPerHour * 1.1).toInt()
                        Quint("Lungo Aerobico Progressivo", "Aumenta leggermente il passo nell'ultimo terzo.", "${warmMin}' Risc. → ${coreMin}' Progressivo (5.6 km/h) → ${coolMin}' Defat.", 5.6, g)
                    }
                    isMidIntensity -> {
                        val g = ((sessMin / 60.0) * baseGainPerHour).toInt()
                        Quint("Soglia Aerobica Sostenuta", "Passo veloce continuativo per migliorare il fiato.", "${warmMin}' Risc. → ${coreMin}' Soglia (6.1 km/h) → ${coolMin}' Defat.", 6.1, g)
                    }
                    else -> {
                        val g = ((sessMin / 60.0) * baseGainPerHour * 0.85).toInt()
                        Quint("Base Aerobica & Cadenza", "Passo fluido e cadenza regolare.", "${warmMin}' Risc. → ${coreMin}' Aerobico (5.5 km/h) → ${coolMin}' Defat.", 5.5, g)
                    }
                }
            }
            2 -> { // Forza & Salita (VAM)
                when {
                    isLastLong -> {
                        val g = ((sessMin / 60.0) * (baseGainPerHour + 220)).toInt()
                        Quint("Trekking Dislivello Lungo", "Salita prolungata per resistenza muscolare.", "${warmMin}' Pianura → ${coreMin}' Salita (D+ ${g}m) → ${coolMin}' Scarico", 4.7, g)
                    }
                    isMidIntensity -> {
                        val g = ((sessMin / 60.0) * (baseGainPerHour + 180)).toInt()
                        Quint("Potenza in Salita (Ripetute)", "Spinta decisa sulle pendenze, recupero in discesa.", "${warmMin}' Risc. → ${coreMin}' Salite (D+ ${g}m) → ${coolMin}' Defat.", 4.9, g)
                    }
                    else -> {
                        val g = ((sessMin / 60.0) * baseGainPerHour).toInt()
                        Quint("Forza Resistente Mista", "Percorso ondulato per preparare le gambe.", "${warmMin}' Risc. → ${coreMin}' Ondulato (5.2 km/h) → ${coolMin}' Defat.", 5.2, g)
                    }
                }
            }
            else -> { // Misto Variato
                when {
                    isLastLong -> {
                        val g = ((sessMin / 60.0) * baseGainPerHour).toInt()
                        Quint("Lungo Aerobico Panoramico", "Resistenza generale su percorso misto.", "${warmMin}' Risc. → ${coreMin}' Fondo (5.4 km/h) → ${coolMin}' Defat.", 5.4, g)
                    }
                    isMidIntensity -> {
                        val g = ((sessMin / 60.0) * (baseGainPerHour + 140)).toInt()
                        Quint("Potenza in Salita & VAM", "Stimolo muscolare su salita costante.", "${warmMin}' Risc. → ${coreMin}' Salita (D+ ${g}m) → ${coolMin}' Defat.", 4.9, g)
                    }
                    else -> {
                        val g = ((sessMin / 60.0) * baseGainPerHour * 0.6).toInt()
                        Quint("Passo Veloce & Ritmo", "Camminata sportiva per attivazione cardio.", "${warmMin}' Risc. → ${coreMin}' Veloce (5.9 km/h) → ${coolMin}' Defat.", 5.9, g)
                    }
                }
            }
        }

        val estDistKm = speedKmh * (sessMin / 60.0)
        val estKcal = calculateCalories(profile1, estDistKm, gainM.toDouble(), gainM.toDouble(), sessMin * 60L)

        return CoachPlanSession(
            dateTimestampMs = dateTs,
            dayTitle = dayTitle,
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
    }

    private data class Quint(val a: String, val b: String, val c: String, val d: Double, val e: Int)

    fun setDiscomfortModeAndRecalculate(context: Context, newDiscomfortMode: Int) {
        coachDiscomfortMode = newDiscomfortMode
        val baseGainPerHour = when (coachTerrainIndex) {
            0 -> 40
            1 -> 180
            else -> 350
        }
        // Ricalcola in corsa tutte le sedute ancora "DA FARE"
        for (i in coachSessions.indices) {
            val s = coachSessions[i]
            if (s.status == 0) {
                val updated = buildVariedSession(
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
                coachSessions[i] = updated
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

    // Regola adattamento in corsa: ridistribuisce sulle sedute rimanenti e consente di annullare il salto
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
            val newDayLabel = formatCalendarDayLabel(newTs)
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
        coachWeeklyHoursIndex = prefs.getInt("coach_hours", 1)
        coachTerrainIndex = prefs.getInt("coach_terrain", 1)
        coachCycleWeek = prefs.getInt("coach_cycle_week", 1)
        coachDiscomfortMode = prefs.getInt("coach_discomfort", 0)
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
            sb.append("<gpx version=\"1.1\" creator=\"TrekTrack 3.5\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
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
