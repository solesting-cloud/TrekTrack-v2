package com.trektrack.gps

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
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
}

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
            sb.append("<gpx version=\"1.1\" creator=\"TrekTrack GPS v2.3\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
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
