package com.trektrack.gps

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import org.osmdroid.util.GeoPoint
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ParsedGpxWaypoint(val point: GeoPoint, val name: String, val ele: Double?)
data class ParsedGpxData(val points: List<GeoPoint>, val waypoints: List<ParsedGpxWaypoint>)

object GpxManager {

    fun writeGpxFile(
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
            sb.append("<gpx version=\"1.1\" creator=\"TrekTrack 4.0\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
            for (w in wpts) {
                val safeName = w.name.replace("&", "&amp;").replace("<", "&lt;")
                val eleStr = String.format(Locale.US, "%.1f", w.ele)
                val timeStr = isoFmt.format(Date(w.timestampMs))
                sb.append("  <wpt lat=\"${w.lat}\" lon=\"${w.lon}\">\n")
                sb.append("    <ele>$eleStr</ele>\n")
                sb.append("    <time>$timeStr</time>\n")
                sb.append("    <name>$safeName</name>\n")
                sb.append("  </wpt>\n")
            }
            if (pts.isNotEmpty()) {
                sb.append("  <trk>\n    <name>Camminata $title</name>\n    <trkseg>\n")
                for (p in pts) {
                    val eleStr = String.format(Locale.US, "%.1f", p.ele)
                    val timeStr = isoFmt.format(Date(p.timestampMs))
                    sb.append("      <trkpt lat=\"${p.lat}\" lon=\"${p.lon}\">")
                    sb.append("<ele>$eleStr</ele>")
                    sb.append("<time>$timeStr</time>")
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

    fun parseGpxStream(stream: InputStream): ParsedGpxData {
        val geoPoints = mutableListOf<GeoPoint>()
        val wpts = mutableListOf<ParsedGpxWaypoint>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(stream, "UTF-8")

        var inWpt = false
        var wptLat: Double? = null
        var wptLon: Double? = null
        var wptName = ""
        var wptEle: Double? = null
        var currentTag = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name ?: ""
                    if (currentTag == "trkpt" || currentTag == "rtept") {
                        val lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                        val lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                        if (lat != null && lon != null) {
                            geoPoints.add(GeoPoint(lat, lon))
                        }
                    } else if (currentTag == "wpt") {
                        inWpt = true
                        wptLat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                        wptLon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                        wptName = ""
                        wptEle = null
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inWpt) {
                        val txt = parser.text?.trim() ?: ""
                        if (currentTag == "name" && txt.isNotEmpty()) wptName = txt
                        else if (currentTag == "ele" && txt.isNotEmpty()) wptEle = txt.toDoubleOrNull()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "wpt" && inWpt) {
                        val la = wptLat
                        val lo = wptLon
                        if (la != null && lo != null) {
                            wpts.add(ParsedGpxWaypoint(GeoPoint(la, lo), wptName.ifEmpty { "Segnapunto" }, wptEle))
                        }
                        inWpt = false
                    }
                    currentTag = ""
                }
            }
            eventType = parser.next()
        }
        return ParsedGpxData(geoPoints, wpts)
    }

    fun parseWorkoutRoute(context: Context, item: WorkoutRecord): ParsedGpxData {
        if (item.gpxFileName != null) {
            try {
                val file = File(File(context.filesDir, "gpx"), item.gpxFileName)
                if (file.exists()) {
                    file.inputStream().use { stream ->
                        val parsed = parseGpxStream(stream)
                        if (parsed.points.isNotEmpty()) return parsed
                    }
                }
            } catch (_: Exception) {}
        }

        val fallbackPts = item.routeCoords.mapNotNull { coordStr ->
            val parts = coordStr.split(",")
            val lat = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
            val lon = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
            if (lat != null && lon != null) GeoPoint(lat, lon) else null
        }
        return ParsedGpxData(fallbackPts, emptyList())
    }

    fun openWorkoutInGoogleMaps(context: Context, item: WorkoutRecord) {
        var coords = item.routeCoords
        if (coords.isEmpty()) {
            val parsed = parseWorkoutRoute(context, item)
            if (parsed.points.isNotEmpty()) {
                val all = parsed.points.map { String.format(Locale.US, "%.5f,%.5f", it.latitude, it.longitude) }
                coords = if (all.size <= 12) all else {
                    val step = (all.size - 1).toDouble() / 11.0
                    (0 until 12).map { all[(it * step).toInt()] }
                }
            }
        }
        if (coords.isEmpty()) {
            Toast.makeText(context, "Nessuna coordinata GPS salvata per questa uscita.", Toast.LENGTH_SHORT).show()
            return
        }

        val url = if (coords.size == 1) {
            "https://www.google.com/maps/search/?api=1&query=${coords.first()}"
        } else {
            val origin = coords.first()
            val destination = coords.last()
            val middle = if (coords.size > 2) coords.subList(1, coords.size - 1).take(10).joinToString("|") else ""
            if (middle.isNotEmpty()) {
                "https://www.google.com/maps/dir/?api=1&origin=$origin&destination=$destination&waypoints=$middle&travelmode=walking"
            } else {
                "https://www.google.com/maps/dir/?api=1&origin=$origin&destination=$destination&travelmode=walking"
            }
        }

        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(context, "Impossibile aprire Google Maps: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareGpxFile(context: Context, fileName: String) {
        try {
            val file = File(File(context.filesDir, "gpx"), fileName)
            if (!file.exists()) {
                Toast.makeText(context, "File GPX non trovato.", Toast.LENGTH_SHORT).show()
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/gpx+xml"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Esporta tracciato GPX"))
        } catch (e: Exception) {
            Toast.makeText(context, "Errore condivisione GPX: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
