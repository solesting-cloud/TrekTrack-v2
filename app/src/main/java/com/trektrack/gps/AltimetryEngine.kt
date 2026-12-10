package com.trektrack.gps

import android.hardware.SensorManager
import android.location.Location
import android.os.Build

class AltimetryEngine {

    private var smoothedPressureHpa: Float? = null
    private var baroRawAltitudeM: Double? = null
    private var baroCalibrationOffsetM: Double? = null
    private val gpsAltWindow = ArrayDeque<Double>()
    private var smoothedGpsAltM: Double? = null

    private var lastElevationAnchor: Double? = null
    private var distSinceAnchorM: Double = 0.0

    var currentAltitude: Double? = null
        private set
    var elevationGainM: Double = 0.0
        private set
    var elevationLossM: Double = 0.0
        private set
    var currentSlopePct: Double = 0.0
        private set

    fun reset() {
        smoothedPressureHpa = null
        baroRawAltitudeM = null
        baroCalibrationOffsetM = null
        gpsAltWindow.clear()
        smoothedGpsAltM = null
        lastElevationAnchor = null
        distSinceAnchorM = 0.0
        currentAltitude = null
        elevationGainM = 0.0
        elevationLossM = 0.0
        currentSlopePct = 0.0
    }

    fun onPressureSample(hpa: Float) {
        if (hpa !in 300f..1100f) return
        val prev = smoothedPressureHpa
        val smooth = if (prev == null) hpa else (0.90f * prev) + (0.10f * hpa)
        smoothedPressureHpa = smooth
        baroRawAltitudeM = SensorManager.getAltitude(
            SensorManager.PRESSURE_STANDARD_ATMOSPHERE,
            smooth
        ).toDouble()
    }

    fun computeReliableAltitude(loc: Location): Pair<Double?, Boolean> {
        val rawGpsAlt = if (loc.hasAltitude()) loc.altitude else null
        val gpsVerticalReliable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && loc.hasVerticalAccuracy()) {
            loc.verticalAccuracyMeters <= 22f
        } else {
            !loc.hasAccuracy() || loc.accuracy <= 18f
        }

        val baroRaw = baroRawAltitudeM
        if (baroRaw != null) {
            if (baroCalibrationOffsetM == null && rawGpsAlt != null && gpsVerticalReliable) {
                baroCalibrationOffsetM = rawGpsAlt - baroRaw
            }
            val calibrated = baroRaw + (baroCalibrationOffsetM ?: 0.0)
            currentAltitude = calibrated
            return Pair(calibrated, true)
        }

        if (rawGpsAlt != null && gpsVerticalReliable) {
            gpsAltWindow.addLast(rawGpsAlt)
            while (gpsAltWindow.size > 5) gpsAltWindow.removeFirst()

            val sorted = gpsAltWindow.sorted()
            val medianAlt = sorted[sorted.size / 2]

            val prevSmooth = smoothedGpsAltM
            val newSmooth = if (prevSmooth == null) {
                medianAlt
            } else {
                val clamped = medianAlt.coerceIn(prevSmooth - 12.0, prevSmooth + 12.0)
                (0.82 * prevSmooth) + (0.18 * clamped)
            }
            smoothedGpsAltM = newSmooth
            currentAltitude = newSmooth
            return Pair(newSmooth, false)
        }

        return Pair(currentAltitude, false)
    }

    fun setInitialAnchor(altitude: Double?) {
        lastElevationAnchor = altitude
        distSinceAnchorM = 0.0
    }

    fun accumulateStep(reliableAlt: Double?, usingBarometer: Boolean, stepDistM: Double) {
        distSinceAnchorM += stepDistM
        if (reliableAlt == null) return

        val anchor = lastElevationAnchor
        if (anchor == null) {
            lastElevationAnchor = reliableAlt
            distSinceAnchorM = 0.0
            return
        }

        val deltaAlt = reliableAlt - anchor
        val deadbandM = if (usingBarometer) 3.0 else 6.0

        if (Math.abs(deltaAlt) >= deadbandM) {
            val maxPlausibleDelta = (distSinceAnchorM * 0.55) + 3.0
            val validDelta = deltaAlt.coerceIn(-maxPlausibleDelta, maxPlausibleDelta)

            if (validDelta > 0) {
                elevationGainM += validDelta
            } else {
                elevationLossM += Math.abs(validDelta)
            }

            if (distSinceAnchorM >= 8.0) {
                currentSlopePct = ((validDelta / distSinceAnchorM) * 100.0).coerceIn(-45.0, 45.0)
            }

            lastElevationAnchor = reliableAlt
            distSinceAnchorM = 0.0
        } else if (distSinceAnchorM > 60.0) {
            currentSlopePct = 0.0
        }
    }
}
