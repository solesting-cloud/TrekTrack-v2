package com.trektrack.gps

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BackupManager {

    fun exportAndShareBackup(context: Context) {
        try {
            val root = JSONObject()
            root.put("backupVersion", 4)
            root.put("exportedAt", System.currentTimeMillis())

            val p1 = TrackingRepository.profile1
            val p2 = TrackingRepository.profile2
            root.put("profile1", JSONObject().apply {
                put("name", p1.name); put("sex", p1.sex); put("age", p1.age)
                put("weightKg", p1.weightKg); put("heightCm", p1.heightCm); put("packKg", p1.packKg)
            })
            root.put("profile2", JSONObject().apply {
                put("name", p2.name); put("sex", p2.sex); put("age", p2.age)
                put("weightKg", p2.weightKg); put("heightCm", p2.heightCm); put("packKg", p2.packKg)
            })
            root.put("settings", JSONObject().apply {
                put("couple", TrackingRepository.isCoupleMode)
                put("voice", TrackingRepository.voiceAlertsEnabled)
                put("voiceMode", TrackingRepository.voiceIntervalMode)
                put("autoPause", TrackingRepository.autoPauseEnabled)
                put("safety", TrackingRepository.safetyAlertEnabled)
                put("phone", TrackingRepository.emergencyPhone)
                put("coachGoal", TrackingRepository.coachGoalIndex)
                put("coachDays", TrackingRepository.coachDaysIndex)
                put("coachHours", TrackingRepository.coachWeeklyHoursIndex)
                put("coachTerrain", TrackingRepository.coachTerrainIndex)
                put("coachCycleWeek", TrackingRepository.coachCycleWeek)
                put("coachDiscomfort", TrackingRepository.coachDiscomfortMode)
                put("weeklyKcalTarget", TrackingRepository.weeklyKcalTarget)
            })

            val coachArr = JSONArray()
            for (s in TrackingRepository.coachSessions) {
                coachArr.put(JSONObject().apply {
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
            root.put("coachSessions", coachArr)

            val workoutsArr = JSONArray()
            for (item in TrackingRepository.getHistory()) {
                val altArr = JSONArray().apply { item.altitudeProfile.forEach { put(it.toDouble()) } }
                val coordsArr = JSONArray().apply { item.routeCoords.forEach { put(it) } }
                workoutsArr.put(JSONObject().apply {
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
                })
            }
            root.put("workouts", workoutsArr)

            val dir = File(context.filesDir, "backup")
            if (!dir.exists()) dir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.ITALY).format(Date())
            val outFile = File(dir, "TrekTrack_Backup_$stamp.json")
            outFile.writeText(root.toString(2))

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Salva o invia Backup TrekTrack"))
        } catch (e: Exception) {
            Toast.makeText(context, "Errore esportazione backup: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun importBackupFromUri(context: Context, uri: Uri): Pair<Boolean, String> {
        return try {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: return Pair(false, "File vuoto o illeggibile.")
            val root = JSONObject(raw)

            val p1Obj = root.optJSONObject("profile1")
            val p2Obj = root.optJSONObject("profile2")
            val sObj = root.optJSONObject("settings")

            val p1 = if (p1Obj != null) UserProfile(
                name = p1Obj.optString("name", "Io"),
                sex = p1Obj.optString("sex", "M"),
                age = p1Obj.optInt("age", 55),
                weightKg = p1Obj.optDouble("weightKg", 78.0),
                heightCm = p1Obj.optInt("heightCm", 175),
                packKg = p1Obj.optDouble("packKg", 0.0)
            ) else TrackingRepository.profile1

            val p2 = if (p2Obj != null) UserProfile(
                name = p2Obj.optString("name", "Moglie"),
                sex = p2Obj.optString("sex", "F"),
                age = p2Obj.optInt("age", 52),
                weightKg = p2Obj.optDouble("weightKg", 62.0),
                heightCm = p2Obj.optInt("heightCm", 165),
                packKg = p2Obj.optDouble("packKg", 0.0)
            ) else TrackingRepository.profile2

            if (sObj != null) {
                TrackingRepository.saveProfiles(
                    context = context,
                    p1 = p1,
                    p2 = p2,
                    couple = sObj.optBoolean("couple", true),
                    voice = sObj.optBoolean("voice", true),
                    voiceMode = sObj.optInt("voiceMode", 0),
                    autoPause = sObj.optBoolean("autoPause", true),
                    safety = sObj.optBoolean("safety", false),
                    phone = sObj.optString("phone", "")
                )
                TrackingRepository.coachGoalIndex = sObj.optInt("coachGoal", 0)
                TrackingRepository.coachDaysIndex = sObj.optInt("coachDays", 1)
                TrackingRepository.coachWeeklyHoursIndex = sObj.optInt("coachHours", 1)
                TrackingRepository.coachTerrainIndex = sObj.optInt("coachTerrain", 1)
                TrackingRepository.coachCycleWeek = sObj.optInt("coachCycleWeek", 1)
                TrackingRepository.coachDiscomfortMode = sObj.optInt("coachDiscomfort", 0)
                TrackingRepository.weeklyKcalTarget = sObj.optInt("weeklyKcalTarget", 1800)
            }

            val coachArr = root.optJSONArray("coachSessions")
            if (coachArr != null && coachArr.length() > 0) {
                val restoredCoach = mutableListOf<CoachPlanSession>()
                for (i in 0 until coachArr.length()) {
                    val o = coachArr.getJSONObject(i)
                    restoredCoach.add(
                        CoachPlanSession(
                            dateTimestampMs = o.optLong("dateTimestampMs", System.currentTimeMillis()),
                            dayTitle = o.optString("dayTitle", ""),
                            sessionTitle = o.optString("sessionTitle", "Seduta"),
                            description = o.optString("description", ""),
                            phasesSummary = o.optString("phasesSummary", ""),
                            targetMinutes = o.optInt("targetMinutes", 60),
                            targetSpeedKmh = o.optDouble("targetSpeedKmh", 5.4),
                            targetKcal = o.optInt("targetKcal", 450),
                            targetGainM = o.optInt("targetGainM", 100),
                            status = o.optInt("status", 0),
                            isRecoverySession = o.optBoolean("isRecoverySession", false)
                        )
                    )
                }
                TrackingRepository.replaceCoachSessions(context, restoredCoach)
            }

            val workoutsArr = root.optJSONArray("workouts")
            var restoredCount = 0
            if (workoutsArr != null) {
                val restoredWorkouts = mutableListOf<WorkoutRecord>()
                for (i in 0 until workoutsArr.length()) {
                    val obj = workoutsArr.getJSONObject(i)
                    val altArr = obj.optJSONArray("altProfile")
                    val altList = mutableListOf<Float>()
                    if (altArr != null) for (j in 0 until altArr.length()) altList.add(altArr.optDouble(j, 0.0).toFloat())
                    val coordsArr = obj.optJSONArray("routeCoords")
                    val coordsList = mutableListOf<String>()
                    if (coordsArr != null) for (j in 0 until coordsArr.length()) coordsList.add(coordsArr.optString(j, ""))

                    restoredWorkouts.add(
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
                TrackingRepository.restoreAllWorkouts(context, restoredWorkouts)
                restoredCount = restoredWorkouts.size
            }

            Pair(true, "Backup ripristinato con successo ($restoredCount uscite e profili caricati)!")
        } catch (e: Exception) {
            Pair(false, "File backup non valido: ${e.message}")
        }
    }
}
