package com.trektrack.gps

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class LiveCoachFeedback(
    val cueText: String,
    val phaseTag: String,
    val colorRes: Int,
    val progressPct: Int,
    val bannerSummary: String
)

object CoachEngine {

    private data class Quint(val a: String, val b: String, val c: String, val d: Double, val e: Int)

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

    fun getWeeklyBudgetMinutes(hoursIdx: Int): Int {
        return when (hoursIdx) {
            0 -> 120
            1 -> 180
            2 -> 270
            else -> 360
        }
    }

    fun getCycleName(cycleWeek: Int): String {
        return when (cycleWeek) {
            1 -> "Sett.1 Base"
            2 -> "Sett.2 Carico"
            3 -> "Sett.3 Picco"
            else -> "Sett.4 Scarico"
        }
    }

    fun getNextCycleWeek(current: Int): Int = if (current >= 4) 1 else current + 1

    fun generateSessions(
        profile: UserProfile,
        goalIdx: Int,
        daysIdx: Int,
        hoursIdx: Int,
        terrainIdx: Int,
        cycleWeek: Int,
        discomfortMode: Int
    ): MutableList<CoachPlanSession> {
        val cycleMultiplier = when (cycleWeek.coerceIn(1, 4)) {
            1 -> 1.00
            2 -> 1.08
            3 -> 1.15
            else -> 0.75
        }

        val numSessions = daysIdx + 2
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

        val result = mutableListOf<CoachPlanSession>()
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

            result.add(
                buildVariedSession(
                    profile = profile,
                    sessionIndex = i,
                    totalSessions = numSessions,
                    dateTs = ts,
                    dayTitle = dateLabel,
                    sessMin = sessMin,
                    goalIdx = goalIdx,
                    baseGainPerHour = baseGainPerHour,
                    isScaricoWeek = (cycleWeek == 4),
                    discomfort = discomfortMode
                )
            )
        }
        return result
    }

    fun buildVariedSession(
        profile: UserProfile,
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

        if (discomfort == 2) {
            val safeMin = sessMin.coerceIn(25, 40)
            val safeCore = (safeMin - 15).coerceAtLeast(10)
            val estDist = 4.6 * (safeMin / 60.0)
            val estKcal = TrackingRepository.calculateCalories(profile, estDist, 15.0, 15.0, safeMin * 60L)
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
            val estKcal = TrackingRepository.calculateCalories(profile, estDist, lightGain.toDouble(), lightGain.toDouble(), lightMin * 60L)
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
            0 -> when {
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
            1 -> when {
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
            2 -> when {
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
            else -> when {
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

        val estDistKm = speedKmh * (sessMin / 60.0)
        val estKcal = TrackingRepository.calculateCalories(profile, estDistKm, gainM.toDouble(), gainM.toDouble(), sessMin * 60L)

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

    fun isIntervalSession(session: CoachPlanSession): Boolean {
        return session.sessionTitle.contains("Variazioni", ignoreCase = true) ||
            session.sessionTitle.contains("Ripetute", ignoreCase = true) ||
            session.sessionTitle.contains("Fartlek", ignoreCase = true)
    }

    fun evaluateLiveStatus(
        session: CoachPlanSession,
        st: LiveStats,
        activeSec: Long,
        goalIdx: Int,
        discomfortMode: Int,
        cycleWeek: Int
    ): LiveCoachFeedback {
        val targetSec = session.targetMinutes * 60L
        val warmEndSec = if (targetSec > 1200L) 600L else (targetSec * 0.2).toLong().coerceAtLeast(300L)
        val coolDurSec = if (session.targetMinutes >= 50) 480L else 300L
        val coolStartSec = (targetSec - coolDurSec).coerceAtLeast(targetSec / 2)
        val doneMin = activeSec / 60
        val isProtective = session.isRecoverySession || discomfortMode > 0 || cycleWeek == 4

        val phaseTag = when {
            activeSec >= targetSec -> "FINE"
            activeSec < warmEndSec -> "Risc."
            activeSec >= coolStartSec -> "Defat."
            isIntervalSession(session) -> {
                val inCycle = (activeSec - warmEndSec) % 480L
                if (inCycle < 300L) "VELOCE" else "RECUP."
            }
            else -> "Centrale"
        }

        val progress = activeSec.toDouble() / targetSec.coerceAtLeast(1L)
        val progressPct = (progress * 100.0).toInt().coerceIn(0, 100)

        val (cueText, cueColorRes) = when {
            activeSec >= targetSec -> Pair("🏁 FATTA!", R.color.up_green)
            st.isPaused || st.isAutoPaused -> Pair("⏸ FERMO", R.color.cal_amber)
            isProtective && (st.elevationGain >= 45.0 || st.elevationLoss >= 45.0) ->
                Pair("⚠️ PIANURA!", R.color.down_red)
            !isProtective && session.targetGainM >= 100 && progress >= 0.35 && st.elevationGain < session.targetGainM * 0.25 ->
                Pair("⛰️ CERCA SALITA", R.color.cal_amber)
            activeSec < warmEndSec && st.instantSpeedKmh > session.targetSpeedKmh + 0.5 && st.currentSlopePercent < 4.0 ->
                Pair("🔽 RALLENTA", R.color.cal_amber)
            activeSec in warmEndSec until coolStartSec && st.currentSlopePercent < 5.0 && st.instantSpeedKmh > 1.0 && st.instantSpeedKmh < session.targetSpeedKmh - 0.5 ->
                Pair("🔼 ACCELERA", R.color.cal_amber)
            activeSec in warmEndSec until coolStartSec && st.currentSlopePercent < 5.0 && st.instantSpeedKmh > session.targetSpeedKmh + 0.7 && (goalIdx == 0 || isProtective) ->
                Pair("🔽 RALLENTA", R.color.cal_amber)
            activeSec >= coolStartSec && st.instantSpeedKmh > session.targetSpeedKmh && st.currentSlopePercent < 4.0 ->
                Pair("🔽 DEFATICA", R.color.cal_amber)
            st.currentSlopePercent >= 5.0 -> Pair("🟢 SALITA OK", R.color.up_green)
            else -> Pair("🟢 RITMO OK", R.color.up_green)
        }

        val gainPart = if (session.targetGainM >= 50) {
            " • D+ ${st.elevationGain.toInt()}/${session.targetGainM}m"
        } else ""

        val summary = String.format(
            Locale.ITALY,
            "🔊 %s [%s] %d/%d'%s",
            cueText, phaseTag, doneMin, session.targetMinutes, gainPart
        )
        return LiveCoachFeedback(cueText, phaseTag, cueColorRes, progressPct, summary)
    }
}
