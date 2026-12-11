package com.trektrack.gps

import android.location.Location
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ReturnEstimate(
    val hasValidRoute: Boolean,
    val nowTimeStr: String,
    val nowSpokenStr: String,
    val directDistanceM: Int,
    val estimatedReturnDistanceM: Int,
    val estimatedReturnClimbM: Int,
    val estimatedReturnMinutes: Int,
    val etaTimeStr: String,
    val etaSpokenStr: String,
    val isAtStart: Boolean
)

object ReturnEstimator {

    fun formatClockHHmm(timestampMs: Long): String {
        return SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(timestampMs))
    }

    fun formatSpokenClock(timestampMs: Long): String {
        val h = SimpleDateFormat("H", Locale.ITALY).format(Date(timestampMs)).toIntOrNull() ?: 0
        val m = SimpleDateFormat("m", Locale.ITALY).format(Date(timestampMs)).toIntOrNull() ?: 0
        return if (m == 0) "le $h in punto" else "le $h e $m"
    }

    fun estimateReturn(st: LiveStats, startAltM: Double? = null, nowMs: Long = System.currentTimeMillis()): ReturnEstimate {
        val nowStr = formatClockHHmm(nowMs)
        val nowSpoken = formatSpokenClock(nowMs)

        val sLat = st.startLat
        val sLon = st.startLon
        val cLat = st.currentLat
        val cLon = st.currentLon

        if (!st.isTracking || sLat == null || sLon == null || cLat == null || cLon == null) {
            return ReturnEstimate(
                hasValidRoute = false,
                nowTimeStr = nowStr,
                nowSpokenStr = nowSpoken,
                directDistanceM = 0,
                estimatedReturnDistanceM = 0,
                estimatedReturnClimbM = 0,
                estimatedReturnMinutes = 0,
                etaTimeStr = "--:--",
                etaSpokenStr = "",
                isAtStart = false
            )
        }

        val res = FloatArray(1)
        Location.distanceBetween(cLat, cLon, sLat, sLon, res)
        val directM = res[0].toInt()

        if (directM < 25) {
            return ReturnEstimate(
                hasValidRoute = true,
                nowTimeStr = nowStr,
                nowSpokenStr = nowSpoken,
                directDistanceM = directM,
                estimatedReturnDistanceM = 0,
                estimatedReturnClimbM = 0,
                estimatedReturnMinutes = 0,
                etaTimeStr = nowStr,
                etaSpokenStr = nowSpoken,
                isAtStart = true
            )
        }

        val walkedM = st.distanceMeters
        val isOutAndBack = walkedM <= 50.0 || directM >= (walkedM * 0.60)

        val returnDistM: Double
        val returnClimbM: Double
        if (isOutAndBack) {
            returnDistM = maxOf(walkedM, directM.toDouble())
            // Ciò che hai sceso all'andata lo risali al ritorno
            returnClimbM = st.elevationLoss
        } else {
            // Percorso ad anello / scorciatoia: distanza in linea d'aria + 25% tortuosità sentiero
            returnDistM = directM * 1.25
            val curAlt = st.currentAltitude
            returnClimbM = if (startAltM != null && curAlt != null) {
                (startAltM - curAlt).coerceAtLeast(0.0)
            } else {
                0.0
            }
        }

        val baseSpeedKmh = if (walkedM >= 150.0 && st.movingSeconds >= 120L) {
            ((walkedM / 1000.0) / (st.movingSeconds / 3600.0)).coerceIn(2.8, 6.5)
        } else {
            4.5
        }

        val horizHours = (returnDistM / 1000.0) / baseSpeedKmh
        // Regola escursionistica di Naismith: +10 min ogni 100m di dislivello positivo al rientro
        val climbHours = (returnClimbM / 100.0) * (10.0 / 60.0)
        val totalReturnSec = ((horizHours + climbHours) * 3600.0).toLong().coerceAtLeast(60L)
        val returnMinutes = ((totalReturnSec + 30L) / 60L).toInt().coerceAtLeast(1)

        val etaMs = nowMs + (totalReturnSec * 1000L)
        val etaStr = formatClockHHmm(etaMs)
        val etaSpoken = formatSpokenClock(etaMs)

        return ReturnEstimate(
            hasValidRoute = true,
            nowTimeStr = nowStr,
            nowSpokenStr = nowSpoken,
            directDistanceM = directM,
            estimatedReturnDistanceM = returnDistM.toInt(),
            estimatedReturnClimbM = returnClimbM.toInt(),
            estimatedReturnMinutes = returnMinutes,
            etaTimeStr = etaStr,
            etaSpokenStr = etaSpoken,
            isAtStart = false
        )
    }

    fun buildSpokenTimeAndReturn(est: ReturnEstimate): String {
        if (!est.hasValidRoute) {
            return "Sono ${est.nowSpokenStr}."
        }
        if (est.isAtStart) {
            return "Sono ${est.nowSpokenStr} e ti trovi già al punto di partenza."
        }
        val distKm = est.estimatedReturnDistanceM / 1000.0
        val distPart = if (distKm >= 1.0) {
            String.format(Locale.ITALY, "%.1f chilometri", distKm)
        } else {
            "${est.estimatedReturnDistanceM} metri"
        }
        val durPart = if (est.estimatedReturnMinutes >= 60) {
            val h = est.estimatedReturnMinutes / 60
            val m = est.estimatedReturnMinutes % 60
            if (m == 0) "$h ore" else "$h ore e $m minuti"
        } else {
            "${est.estimatedReturnMinutes} minuti"
        }
        return "Sono ${est.nowSpokenStr}. Se torni indietro adesso mancano circa $distPart e $durPart: rientro previsto allo start alle ${est.etaSpokenStr}."
    }
}
