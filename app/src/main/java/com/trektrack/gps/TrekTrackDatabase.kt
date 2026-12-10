package com.trektrack.gps

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray

class TrekTrackDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    companion object {
        private const val DB_NAME = "trektrack_v4.db"
        private const val DB_VERSION = 1
        private const val TABLE_WORKOUTS = "workouts"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_WORKOUTS (
                id INTEGER PRIMARY KEY,
                date_label TEXT NOT NULL,
                distance_km REAL NOT NULL,
                gain_m INTEGER NOT NULL,
                loss_m INTEGER NOT NULL,
                duration_sec INTEGER NOT NULL,
                moving_sec INTEGER NOT NULL,
                steps INTEGER NOT NULL,
                p1_name TEXT NOT NULL,
                p1_kcal INTEGER NOT NULL,
                couple_enabled INTEGER NOT NULL,
                p2_name TEXT NOT NULL,
                p2_kcal INTEGER NOT NULL,
                gpx_file TEXT,
                alt_profile_json TEXT NOT NULL,
                route_coords_json TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_workouts_id ON $TABLE_WORKOUTS (id DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Riservato a future migrazioni schema
    }

    fun insertWorkout(record: WorkoutRecord) {
        val db = writableDatabase
        db.insertWithOnConflict(TABLE_WORKOUTS, null, toContentValues(record), SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun replaceAllWorkouts(records: List<WorkoutRecord>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_WORKOUTS, null, null)
            for (r in records) {
                db.insertWithOnConflict(TABLE_WORKOUTS, null, toContentValues(r), SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteWorkout(id: Long) {
        writableDatabase.delete(TABLE_WORKOUTS, "id = ?", arrayOf(id.toString()))
    }

    fun getAllWorkouts(): List<WorkoutRecord> {
        val result = mutableListOf<WorkoutRecord>()
        val db = readableDatabase
        db.query(TABLE_WORKOUTS, null, null, null, null, null, "id DESC").use { c ->
            val idxId = c.getColumnIndexOrThrow("id")
            val idxDate = c.getColumnIndexOrThrow("date_label")
            val idxDist = c.getColumnIndexOrThrow("distance_km")
            val idxGain = c.getColumnIndexOrThrow("gain_m")
            val idxLoss = c.getColumnIndexOrThrow("loss_m")
            val idxDur = c.getColumnIndexOrThrow("duration_sec")
            val idxMov = c.getColumnIndexOrThrow("moving_sec")
            val idxSteps = c.getColumnIndexOrThrow("steps")
            val idxP1Name = c.getColumnIndexOrThrow("p1_name")
            val idxP1Kcal = c.getColumnIndexOrThrow("p1_kcal")
            val idxCouple = c.getColumnIndexOrThrow("couple_enabled")
            val idxP2Name = c.getColumnIndexOrThrow("p2_name")
            val idxP2Kcal = c.getColumnIndexOrThrow("p2_kcal")
            val idxGpx = c.getColumnIndexOrThrow("gpx_file")
            val idxAlt = c.getColumnIndexOrThrow("alt_profile_json")
            val idxCoords = c.getColumnIndexOrThrow("route_coords_json")

            while (c.moveToNext()) {
                val altList = mutableListOf<Float>()
                try {
                    val arr = JSONArray(c.getString(idxAlt) ?: "[]")
                    for (i in 0 until arr.length()) altList.add(arr.optDouble(i, 0.0).toFloat())
                } catch (_: Exception) {}

                val coordsList = mutableListOf<String>()
                try {
                    val arr = JSONArray(c.getString(idxCoords) ?: "[]")
                    for (i in 0 until arr.length()) coordsList.add(arr.optString(i, ""))
                } catch (_: Exception) {}

                result.add(
                    WorkoutRecord(
                        id = c.getLong(idxId),
                        dateLabel = c.getString(idxDate),
                        distanceKm = c.getDouble(idxDist),
                        gainMeters = c.getInt(idxGain),
                        lossMeters = c.getInt(idxLoss),
                        durationSeconds = c.getLong(idxDur),
                        movingSeconds = c.getLong(idxMov),
                        steps = c.getInt(idxSteps),
                        p1Name = c.getString(idxP1Name),
                        p1Kcal = c.getInt(idxP1Kcal),
                        coupleEnabled = c.getInt(idxCouple) != 0,
                        p2Name = c.getString(idxP2Name),
                        p2Kcal = c.getInt(idxP2Kcal),
                        gpxFileName = if (c.isNull(idxGpx)) null else c.getString(idxGpx),
                        altitudeProfile = altList,
                        routeCoords = coordsList
                    )
                )
            }
        }
        return result
    }

    private fun toContentValues(item: WorkoutRecord): ContentValues {
        val altArr = JSONArray()
        for (v in item.altitudeProfile) altArr.put(v.toDouble())
        val coordsArr = JSONArray()
        for (s in item.routeCoords) coordsArr.put(s)

        return ContentValues().apply {
            put("id", item.id)
            put("date_label", item.dateLabel)
            put("distance_km", item.distanceKm)
            put("gain_m", item.gainMeters)
            put("loss_m", item.lossMeters)
            put("duration_sec", item.durationSeconds)
            put("moving_sec", item.movingSeconds)
            put("steps", item.steps)
            put("p1_name", item.p1Name)
            put("p1_kcal", item.p1Kcal)
            put("couple_enabled", if (item.coupleEnabled) 1 else 0)
            put("p2_name", item.p2Name)
            put("p2_kcal", item.p2Kcal)
            if (item.gpxFileName != null) put("gpx_file", item.gpxFileName) else putNull("gpx_file")
            put("alt_profile_json", altArr.toString())
            put("route_coords_json", coordsArr.toString())
        }
    }
}
