package com.trektrack.gps

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

data class UserProfile(
    val name: String,
    val sex: String,
    val age: Int,
    val weightKg: Double,
    val heightCm: Int,
    val packKg: Double
) {
    fun calculateBMR(): Double {
        val base = (10.0 * weightKg) + (6.25 * heightCm) - (5.0 * age)
        return if (sex == "M") base + 5.0 else base - 161.0
    }

    fun computeCalories(distanceMeters: Double, gainMeters: Double, lossMeters: Double, seconds: Long): Int {
        val totalMass = weightKg + packKg
        val distKm = distanceMeters / 1000.0
        val hours = seconds / 3600.0

        val bmrKcal = (calculateBMR() / 24.0) * hours
        val flatKcal = totalMass * distKm * 0.78
        val massRatio = totalMass / 70.0
        val climbKcal = (gainMeters / 100.0) * 10.5 * massRatio
        val descentKcal = (lossMeters / 100.0) * 2.2 * massRatio

        return (bmrKcal + flatKcal + climbKcal + descentKcal).toInt()
    }
}

data class GpsTrackPoint(
    val lat: Double,
    val lon: Double,
    val ele: Double?,
    val timestampIso: String
)

data class WorkoutRecord(
    val id: String,
    val dateLabel: String,
    val distanceKm: Double,
    val gainMeters: Int,
    val lossMeters: Int,
    val durationSeconds: Long,
    val steps: Int,
    val p1Name: String,
    val p1Kcal: Int,
    val coupleEnabled: Boolean,
    val p2Name: String,
    val p2Kcal: Int,
    val gpxFileName: String?
)

data class TrekStats(
    val isTracking: Boolean = false,
    val isPaused: Boolean = false,
    val distanceMeters: Double = 0.0,
    val elevationGain: Double = 0.0,
    val elevationLoss: Double = 0.0,
    val currentSlopePercent: Double = 0.0,
    val currentAltitude: Double? = null,
    val accuracyMeters: Float? = null,
    val elapsedSeconds: Long = 0L,
    val stepsCount: Int = 0,
    val caloriesP1: Int = 0,
    val caloriesP2: Int = 0
)

object TrackingRepository {
    private val _stats = MutableStateFlow(TrekStats())
    val stats: StateFlow<TrekStats> = _stats.asStateFlow()

    var profile1 = UserProfile("Io", "M", 55, 78.0, 175, 0.0)
    var profile2 = UserProfile("Moglie", "F", 52, 62.0, 165, 0.0)
    var isCoupleMode: Boolean = true
    var voiceAlertsEnabled: Boolean = true

    val trackPoints = mutableListOf<GpsTrackPoint>()
    private val historyList = mutableListOf<WorkoutRecord>()

    fun loadSettingsAndHistory(context: Context) {
        val prefs = context.getSharedPreferences("trektrack_v2_prefs", Context.MODE_PRIVATE)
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

        loadHistoryFromDisk(context)
        recalculateCalories()
    }

    fun saveProfiles(context: Context, p1: UserProfile, p2: UserProfile, couple: Boolean, voice: Boolean) {
        profile1 = p1
        profile2 = p2
        isCoupleMode = couple
        voiceAlertsEnabled = voice

        context.getSharedPreferences("trektrack_v2_prefs", Context.MODE_PRIVATE).edit()
            .putString("p1_name", p1.name)
            .putString("p1_sex", p1.sex)
            .putInt("p1_age", p1.age)
            .putFloat("p1_weight", p1.weightKg.toFloat())
            .putInt("p1_height", p1.heightCm)
            .putFloat("p1_pack", p1.packKg.toFloat())
            .putString("p2_name", p2.name)
            .putString("p2_sex", p2.sex)
            .putInt("p2_age", p2.age)
            .putFloat("p2_weight", p2.weightKg.toFloat())
            .putInt("p2_height", p2.heightCm)
            .putFloat("p2_pack", p2.packKg.toFloat())
            .putBoolean("couple_mode", couple)
            .putBoolean("voice_alerts", voice)
            .apply()

        recalculateCalories()
    }

    fun addTrackPoint(lat: Double, lon: Double, ele: Double?) {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        synchronized(trackPoints) {
            trackPoints.add(GpsTrackPoint(lat, lon, ele, sdf.format(Date())))
        }
    }

    fun updateStats(updater: (TrekStats) -> TrekStats) {
        val updated = updater(_stats.value)
        val c1 = profile1.computeCalories(updated.distanceMeters, updated.elevationGain, updated.elevationLoss, updated.elapsedSeconds)
        val c2 = profile2.computeCalories(updated.distanceMeters, updated.elevationGain, updated.elevationLoss, updated.elapsedSeconds)
        _stats.value = updated.copy(caloriesP1 = c1, caloriesP2 = c2)
    }

    fun recalculateCalories() {
        updateStats { it }
    }

    fun resetSession() {
        synchronized(trackPoints) {
            trackPoints.clear()
        }
        _stats.value = TrekStats()
    }

    fun saveCurrentWorkout(context: Context): WorkoutRecord? {
        val st = _stats.value
        if (st.distanceMeters < 10.0 && st.elapsedSeconds < 10L && st.stepsCount < 10) {
            return null
        }

        val now = Date()
        val id = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)
        val dateLabel = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY).format(now)
        val gpxName = writeGpxFile(context, "TrekTrack_$id.gpx", dateLabel)

        val record = WorkoutRecord(
            id = id,
            dateLabel = dateLabel,
            distanceKm = st.distanceMeters / 1000.0,
            gainMeters = st.elevationGain.toInt(),
            lossMeters = st.elevationLoss.toInt(),
            durationSeconds = st.elapsedSeconds,
            steps = st.stepsCount,
            p1Name = profile1.name,
            p1Kcal = st.caloriesP1,
            coupleEnabled = isCoupleMode,
            p2Name = profile2.name,
            p2Kcal = st.caloriesP2,
            gpxFileName = gpxName
        )

        historyList.add(0, record)
        persistHistoryToDisk(context)
        return record
    }

    fun getHistory(): List<WorkoutRecord> = historyList.toList()

    fun deleteWorkout(context: Context, id: String) {
        val item = historyList.find { it.id == id }
        if (item?.gpxFileName != null) {
            val f = File(File(context.filesDir, "gpx"), item.gpxFileName)
            if (f.exists()) f.delete()
        }
        historyList.removeAll { it.id == id }
        persistHistoryToDisk(context)
    }

    private fun writeGpxFile(context: Context, fileName: String, title: String): String? {
        val pointsCopy = synchronized(trackPoints) { trackPoints.toList() }
        if (pointsCopy.isEmpty()) return null

        return try {
            val gpxDir = File(context.filesDir, "gpx")
            if (!gpxDir.exists()) gpxDir.mkdirs()
            val file = File(gpxDir, fileName)

            val sb = StringBuilder()
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            sb.append("<gpx version=\"1.1\" creator=\"TrekTrack GPS\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
            sb.append("  <trk><name>Camminata $title</name><trkseg>\n")
            for (pt in pointsCopy) {
                sb.append("    <trkpt lat=\"${pt.lat}\" lon=\"${pt.lon}\">")
                if (pt.ele != null) {
                    sb.append("<ele>${String.format(Locale.US, "%.1f", pt.ele)}</ele>")
                }
                sb.append("<time>${pt.timestampIso}</time></trkpt>\n")
            }
            sb.append("  </trkseg></trk>\n</gpx>")
            file.writeText(sb.toString())
            fileName
        } catch (_: Exception) {
            null
        }
    }

    private fun persistHistoryToDisk(context: Context) {
        val arr = JSONArray()
        for (r in historyList) {
            val obj = JSONObject().apply {
                put("id", r.id)
                put("dateLabel", r.dateLabel)
                put("distanceKm", r.distanceKm)
                put("gainMeters", r.gainMeters)
                put("lossMeters", r.lossMeters)
                put("durationSeconds", r.durationSeconds)
                put("steps", r.steps)
                put("p1Name", r.p1Name)
                put("p1Kcal", r.p1Kcal)
                put("coupleEnabled", r.coupleEnabled)
                put("p2Name", r.p2Name)
                put("p2Kcal", r.p2Kcal)
                put("gpxFileName", r.gpxFileName ?: "")
            }
            arr.put(obj)
        }
        context.getSharedPreferences("trektrack_v2_prefs", Context.MODE_PRIVATE)
            .edit().putString("workout_history_json", arr.toString()).apply()
    }

    private fun loadHistoryFromDisk(context: Context) {
        historyList.clear()
        val raw = context.getSharedPreferences("trektrack_v2_prefs", Context.MODE_PRIVATE)
            .getString("workout_history_json", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val gpx = o.optString("gpxFileName", "")
                historyList.add(
                    WorkoutRecord(
                        id = o.getString("id"),
                        dateLabel = o.getString("dateLabel"),
                        distanceKm = o.getDouble("distanceKm"),
                        gainMeters = o.getInt("gainMeters"),
                        lossMeters = o.getInt("lossMeters"),
                        durationSeconds = o.getLong("durationSeconds"),
                        steps = o.optInt("steps", 0),
                        p1Name = o.optString("p1Name", "Io"),
                        p1Kcal = o.optInt("p1Kcal", 0),
                        coupleEnabled = o.optBoolean("coupleEnabled", true),
                        p2Name = o.optString("p2Name", "Moglie"),
                        p2Kcal = o.optInt("p2Kcal", 0),
                        gpxFileName = if (gpx.isEmpty()) null else gpx
                    )
                )
            }
        } catch (_: Exception) {}
    }
}
