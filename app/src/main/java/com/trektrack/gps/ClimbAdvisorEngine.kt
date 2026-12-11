package com.trektrack.gps

import android.content.Context
import android.location.Location
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs

data class NearbyClimb(
    val name: String,
    val lat: Double,
    val lon: Double,
    val targetEleM: Int,
    val estimatedGainM: Int,
    val distanceM: Int,
    val directionLabel: String,
    val sourceTag: String
)

object ClimbAdvisorEngine {

    private val OVERPASS_ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter"
    )

    fun compassDirection(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): String {
        val res = FloatArray(2)
        Location.distanceBetween(fromLat, fromLon, toLat, toLon, res)
        val bearing = (res[1] + 360f) % 360f
        return when {
            bearing < 22.5f || bearing >= 337.5f -> "Nord"
            bearing < 67.5f -> "Nord-Est"
            bearing < 112.5f -> "Est"
            bearing < 157.5f -> "Sud-Est"
            bearing < 202.5f -> "Sud"
            bearing < 247.5f -> "Sud-Ovest"
            bearing < 292.5f -> "Ovest"
            else -> "Nord-Ovest"
        }
    }

    fun distanceMetersBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
        val res = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, res)
        return res[0].toInt()
    }

    /**
     * Cerca salite vicine fattibili nel tempo residuo e con dislivello D+ coerente con quanto manca.
     * Combina dati topografici OpenStreetMap (Overpass) e fallback 100% offline dallo Storico SQLite/GPX.
     */
    fun findFeasibleClimbs(
        context: Context,
        currentLat: Double,
        currentLon: Double,
        currentAltM: Double?,
        missingGainM: Int,
        remainingMinutes: Int
    ): List<NearbyClimb> {
        val effectiveMissing = if (missingGainM >= 35) missingGainM else 120
        val effectiveRemMin = remainingMinutes.coerceIn(15, 180)

        val minGain = (effectiveMissing * 0.45).toInt().coerceAtLeast(35)
        val maxGainByTarget = (effectiveMissing * 1.80).toInt().coerceAtLeast(160)
        val maxGainByTime = (effectiveRemMin * 10.0).toInt().coerceAtLeast(110)
        val maxGain = minOf(maxGainByTarget, maxGainByTime).coerceAtLeast(minGain + 25)
        val maxRadiusM = ((effectiveRemMin / 60.0) * 4500.0).toInt().coerceIn(1000, 3200)

        val candidates = mutableListOf<NearbyClimb>()

        // 1. Ricerca Online via Overpass API (cime, passi, punti panoramici, frazioni con quota + sentieri)
        val onlineClimbs = queryOverpassClimbs(
            currentLat = currentLat,
            currentLon = currentLon,
            currentAltM = currentAltM,
            radiusM = maxRadiusM,
            minGain = minGain,
            maxGain = maxGain
        )
        candidates.addAll(onlineClimbs)

        // 2. Ricerca Offline nello Storico SQLite & file GPX salvati
        val offlineClimbs = queryOfflineHistoryClimbs(
            context = context,
            currentLat = currentLat,
            currentLon = currentLon,
            maxRadiusM = maxRadiusM,
            minGain = minGain,
            maxGain = maxGain
        )
        candidates.addAll(offlineClimbs)

        if (candidates.isEmpty()) return emptyList()

        // Deduplica punti troppo vicini (< 180m) e ordina per vicinanza al D+ mancante e prossimità
        val sorted = candidates.sortedBy { climb ->
            val gainDiff = abs(climb.estimatedGainM - effectiveMissing)
            (gainDiff * 3.0) + (climb.distanceM * 0.4)
        }

        val unique = mutableListOf<NearbyClimb>()
        for (item in sorted) {
            val tooClose = unique.any { existing ->
                distanceMetersBetween(existing.lat, existing.lon, item.lat, item.lon) < 180
            }
            if (!tooClose) {
                unique.add(item)
                if (unique.size >= 4) break
            }
        }
        return unique
    }

    private fun queryOverpassClimbs(
        currentLat: Double,
        currentLon: Double,
        currentAltM: Double?,
        radiusM: Int,
        minGain: Int,
        maxGain: Int
    ): List<NearbyClimb> {
        val baseAlt = currentAltM ?: return emptyList()
        val latStr = String.format(Locale.US, "%.5f", currentLat)
        val lonStr = String.format(Locale.US, "%.5f", currentLon)

        val query = """
            [out:json][timeout:7];
            (
              node["ele"]["name"]["natural"~"peak|saddle|viewpoint|ridge|hill"](around:$radiusM,$latStr,$lonStr);
              node["ele"]["name"]["place"~"hamlet|village|isolated_dwelling|locality"](around:$radiusM,$latStr,$lonStr);
              node["ele"]["name"]["tourism"~"alpine_hut|wilderness_hut|viewpoint"](around:$radiusM,$latStr,$lonStr);
            );
            out body 40;
        """.trimIndent()

        for (endpoint in OVERPASS_ENDPOINTS) {
            try {
                val url = URL(endpoint)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 7000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    setRequestProperty("User-Agent", "TrekTrackGPS/4.1 (Android; PersonalHikingApp)")
                }

                OutputStreamWriter(conn.outputStream, "UTF-8").use { writer ->
                    writer.write("data=" + URLEncoder.encode(query, "UTF-8"))
                    writer.flush()
                }

                if (conn.responseCode != 200) {
                    conn.disconnect()
                    continue
                }

                val responseText = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8")).use { it.readText() }
                conn.disconnect()

                val root = JSONObject(responseText)
                val elements = root.optJSONArray("elements") ?: return emptyList()
                val results = mutableListOf<NearbyClimb>()

                for (i in 0 until elements.length()) {
                    val el = elements.optJSONObject(i) ?: continue
                    val lat = el.optDouble("lat", Double.NaN)
                    val lon = el.optDouble("lon", Double.NaN)
                    if (lat.isNaN() || lon.isNaN()) continue

                    val tags = el.optJSONObject("tags") ?: continue
                    val name = tags.optString("name", "").trim()
                    val eleRaw = tags.optString("ele", "").replace(",", ".").replace("m", "").trim()
                    val targetEle = eleRaw.toDoubleOrNull() ?: continue
                    if (name.isEmpty()) continue

                    val gain = (targetEle - baseAlt).toInt()
                    val distM = distanceMetersBetween(currentLat, currentLon, lat, lon)
                    if (distM < 120) continue

                    // Controllo pendenza media plausibile verso la meta (almeno 3% di salita utile)
                    val avgGradePct = (gain.toDouble() / distM.toDouble()) * 100.0
                    if (gain in minGain..maxGain && avgGradePct >= 2.5) {
                        val dir = compassDirection(currentLat, currentLon, lat, lon)
                        results.add(
                            NearbyClimb(
                                name = name,
                                lat = lat,
                                lon = lon,
                                targetEleM = targetEle.toInt(),
                                estimatedGainM = gain,
                                distanceM = distM,
                                directionLabel = dir,
                                sourceTag = "OSM/CAI"
                            )
                        )
                    }
                }
                return results
            } catch (_: Exception) {
                // Prova endpoint successivo o fallback offline
            }
        }
        return emptyList()
    }

    private fun queryOfflineHistoryClimbs(
        context: Context,
        currentLat: Double,
        currentLon: Double,
        maxRadiusM: Int,
        minGain: Int,
        maxGain: Int
    ): List<NearbyClimb> {
        val results = mutableListOf<NearbyClimb>()
        val history = TrackingRepository.getHistory()

        for (record in history) {
            if (record.gainMeters < minGain) continue
            val parsed = GpxManager.parseWorkoutRoute(context, record)
            val pts: List<GeoPoint> = parsed.points
            if (pts.isEmpty()) continue

            // Trova il punto della traccia più vicino alla posizione attuale
            var bestIdx = -1
            var bestDistM = Int.MAX_VALUE
            for (idx in pts.indices) {
                val d = distanceMetersBetween(currentLat, currentLon, pts[idx].latitude, pts[idx].longitude)
                if (d < bestDistM) {
                    bestDistM = d
                    bestIdx = idx
                }
            }

            if (bestIdx >= 0 && bestDistM <= maxRadiusM) {
                val startPt = pts[bestIdx]
                val clampedGain = record.gainMeters.coerceAtMost(maxGain)
                val dir = compassDirection(currentLat, currentLon, startPt.latitude, startPt.longitude)
                val dateShort = record.dateLabel.substringBefore(" ")
                results.add(
                    NearbyClimb(
                        name = "Salita percorso del $dateShort",
                        lat = startPt.latitude,
                        lon = startPt.longitude,
                        targetEleM = startPt.altitude.toInt() + clampedGain,
                        estimatedGainM = clampedGain,
                        distanceM = bestDistM,
                        directionLabel = dir,
                        sourceTag = "Storico Offline"
                    )
                )
            }
        }
        return results
    }

    fun buildSpokenClimbList(climbs: List<NearbyClimb>, missingGainM: Int): String {
        if (climbs.isEmpty()) {
            return if (missingGainM > 0) {
                "Attenzione al dislivello: ti mancano circa $missingGainM metri positivi, ma non ho trovato salite mappate entro 3 chilometri. Cerca una strada o un sentiero in salita."
            } else {
                "Nessuna salita mappata trovata entro 3 chilometri dalla tua posizione."
            }
        }

        val top = climbs.take(2)
        val intro = if (missingGainM > 0) {
            "Attenzione al dislivello, mancano $missingGainM metri positivi. Salite fattibili nelle vicinanze: "
        } else {
            "Trovate ${climbs.size} salite fattibili nelle vicinanze. "
        }

        val parts = top.mapIndexed { idx, c ->
            val ord = if (idx == 0) "Prima opzione" else "Seconda opzione"
            val distStr = if (c.distanceM >= 1000) {
                String.format(Locale.ITALY, "%.1f chilometri", c.distanceM / 1000.0)
            } else {
                "${c.distanceM} metri"
            }
            "$ord: ${c.name}, a $distStr a ${c.directionLabel}, dislivello stimato più ${c.estimatedGainM} metri."
        }
        return intro + parts.joinToString(" ")
    }
}
