package com.trektrack.gps

import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.util.Locale

class MapFragment : Fragment() {

    private var osmMapView: MapView? = null
    private lateinit var btnToggleCaiLayer: Button
    private lateinit var btnDownloadOfflineMap: Button
    private lateinit var btnLoadGpxRoute: Button
    private lateinit var btnCenterGps: ImageButton
    private lateinit var btnClearMapCache: ImageButton
    private lateinit var btnFindClimbs: ImageButton
    private lateinit var tvMapStatus: TextView

    private lateinit var tvMapHudDist: TextView
    private lateinit var tvMapHudGain: TextView
    private lateinit var tvMapHudSpeed: TextView

    private var caiTilesOverlay: TilesOverlay? = null
    private var caiLayerActive = true
    private var followGpsOnMap = true
    private var liveTrackLine: Polyline? = null
    private var referenceGpxLine: Polyline? = null
    private var userMarker: Marker? = null
    private var hasCenteredMapOnce = false
    private val waypointMarkers = mutableListOf<Marker>()
    private val referenceMarkers = mutableListOf<Marker>()
    private val climbMarkers = mutableListOf<Marker>()

    private val gpxPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) loadExternalGpxOntoMap(uri)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_map, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        osmMapView = view.findViewById(R.id.osmMapView)
        btnToggleCaiLayer = view.findViewById(R.id.btnToggleCaiLayer)
        btnDownloadOfflineMap = view.findViewById(R.id.btnDownloadOfflineMap)
        btnLoadGpxRoute = view.findViewById(R.id.btnLoadGpxRoute)
        btnCenterGps = view.findViewById(R.id.btnCenterGps)
        btnClearMapCache = view.findViewById(R.id.btnClearMapCache)
        btnFindClimbs = view.findViewById(R.id.btnFindClimbs)
        tvMapStatus = view.findViewById(R.id.tvMapStatus)

        tvMapHudDist = view.findViewById(R.id.tvMapHudDist)
        tvMapHudGain = view.findViewById(R.id.tvMapHudGain)
        tvMapHudSpeed = view.findViewById(R.id.tvMapHudSpeed)

        try {
            setupOsmMap()
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Avviso mappa: ${e.message}", Toast.LENGTH_SHORT).show()
        }

        observeStatsForMapAndHud()
        observeSuggestedClimbs()

        (activity as? MainActivity)?.consumePendingWorkoutForMap()?.let { pending ->
            view.post { showWorkoutRoute(pending) }
        }
    }

    override fun onResume() {
        super.onResume()
        try { osmMapView?.onResume() } catch (_: Exception) {}
    }

    override fun onPause() {
        super.onPause()
        try { osmMapView?.onPause() } catch (_: Exception) {}
    }

    fun onTabSelected() {
        if (!isAdded || view == null) return
        try { osmMapView?.onResume() } catch (_: Exception) {}
        refreshLiveMapOverlay(TrackingRepository.stats.value)
        renderSuggestedClimbMarkers(TrackingRepository.suggestedClimbs.value)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun applyMapTileSource(index: Int) {
        val map = osmMapView ?: return
        when (index) {
            0 -> {
                val openTopo: OnlineTileSourceBase = object : XYTileSource(
                    "OpenTopoMap", 1, 17, 256, ".png",
                    arrayOf("https://a.tile.opentopomap.org/", "https://b.tile.opentopomap.org/", "https://c.tile.opentopomap.org/")
                ) {
                    override fun getTileURLString(pMapTileIndex: Long): String {
                        return "$baseUrl${MapTileIndex.getZoom(pMapTileIndex)}/${MapTileIndex.getX(pMapTileIndex)}/${MapTileIndex.getY(pMapTileIndex)}$mImageFilenameEnding"
                    }
                }
                map.setTileSource(openTopo)
                tvMapStatus.text = "🗺️ Carta: Topografica (Curve di livello) • Traccia live attiva"
            }
            1 -> {
                val cyclOsm: OnlineTileSourceBase = object : XYTileSource(
                    "CyclOSM", 1, 18, 256, ".png",
                    arrayOf("https://a.tile-cyclosm.openstreetmap.fr/cyclosm/", "https://b.tile-cyclosm.openstreetmap.fr/cyclosm/")
                ) {
                    override fun getTileURLString(pMapTileIndex: Long): String {
                        return "$baseUrl${MapTileIndex.getZoom(pMapTileIndex)}/${MapTileIndex.getX(pMapTileIndex)}/${MapTileIndex.getY(pMapTileIndex)}$mImageFilenameEnding"
                    }
                }
                map.setTileSource(cyclOsm)
                tvMapStatus.text = "🗺️ Carta: CyclOSM (Sentieri, sterrate e fontane) • Traccia live attiva"
            }
            2 -> {
                map.setTileSource(TileSourceFactory.MAPNIK)
                tvMapStatus.text = "🗺️ Carta: Stradale & Parchi (OpenStreetMap) • Traccia live attiva"
            }
            3 -> {
                val esriSat: OnlineTileSourceBase = object : XYTileSource(
                    "EsriWorldImagery", 1, 18, 256, "",
                    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/")
                ) {
                    override fun getTileURLString(pMapTileIndex: Long): String {
                        val z = MapTileIndex.getZoom(pMapTileIndex)
                        val x = MapTileIndex.getX(pMapTileIndex)
                        val y = MapTileIndex.getY(pMapTileIndex)
                        return "$baseUrl$z/$y/$x"
                    }
                }
                map.setTileSource(esriSat)
                tvMapStatus.text = "🗺️ Carta: Satellite Reale + Sentieri CAI • Traccia live attiva"
            }
        }
        map.invalidate()
    }

    private fun setupOsmMap() {
        val map = osmMapView ?: return
        val appCtx = requireContext().applicationContext
        applyMapTileSource(0)
        map.setMultiTouchControls(true)
        map.controller.setZoom(15.0)
        map.controller.setCenter(GeoPoint(43.9430, 10.3050))

        val caiHikingSource: OnlineTileSourceBase = object : XYTileSource(
            "WaymarkedTrailsHiking", 1, 17, 256, ".png",
            arrayOf("https://tile.waymarkedtrails.org/hiking/")
        ) {
            override fun getTileURLString(pMapTileIndex: Long): String {
                val z = MapTileIndex.getZoom(pMapTileIndex)
                val x = MapTileIndex.getX(pMapTileIndex)
                val y = MapTileIndex.getY(pMapTileIndex)
                return "$baseUrl$z/$x/$y$mImageFilenameEnding"
            }
        }
        val caiProvider = MapTileProviderBasic(appCtx, caiHikingSource)
        caiTilesOverlay = TilesOverlay(caiProvider, appCtx).apply {
            loadingBackgroundColor = Color.TRANSPARENT
            loadingLineColor = Color.TRANSPARENT
        }
        map.overlays.add(caiTilesOverlay)

        liveTrackLine = Polyline(map).apply {
            outlinePaint.color = Color.parseColor("#10B981")
            outlinePaint.strokeWidth = 11f
            outlinePaint.strokeCap = Paint.Cap.ROUND
            outlinePaint.strokeJoin = Paint.Join.ROUND
        }
        map.overlays.add(liveTrackLine)

        userMarker = Marker(map).apply {
            title = "La tua posizione"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        map.overlays.add(userMarker)

        btnToggleCaiLayer.setOnClickListener {
            caiLayerActive = !caiLayerActive
            val overlay = caiTilesOverlay ?: return@setOnClickListener
            if (caiLayerActive) {
                if (!map.overlays.contains(overlay)) map.overlays.add(0, overlay)
                btnToggleCaiLayer.text = "🥾 CAI: ON"
                btnToggleCaiLayer.backgroundTintList = ContextCompat.getColorStateList(requireContext(), R.color.primary)
                btnToggleCaiLayer.setTextColor(ContextCompat.getColor(requireContext(), R.color.on_primary))
            } else {
                map.overlays.remove(overlay)
                btnToggleCaiLayer.text = "🥾 CAI: OFF"
                btnToggleCaiLayer.backgroundTintList = ContextCompat.getColorStateList(requireContext(), R.color.surface_light)
                btnToggleCaiLayer.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_white))
            }
            map.invalidate()
        }

        btnDownloadOfflineMap.setOnClickListener { downloadVisibleAreaOffline() }
        btnLoadGpxRoute.setOnClickListener { gpxPickerLauncher.launch(arrayOf("*/*")) }

        btnCenterGps.setOnClickListener {
            followGpsOnMap = true
            val st = TrackingRepository.stats.value
            val lat = st.currentLat
            val lon = st.currentLon
            if (lat != null && lon != null) {
                map.controller.animateTo(GeoPoint(lat, lon))
                map.controller.setZoom(15.5)
                Toast.makeText(requireContext(), "Centrato su GPS (inseguimento attivo)", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(requireContext(), "Posizione GPS non ancora disponibile.", Toast.LENGTH_SHORT).show()
            }
        }

        btnFindClimbs.setOnClickListener {
            searchNearbyClimbsInteractive()
        }

        btnClearMapCache.setOnClickListener {
            val options = arrayOf(
                "1. Carta Topografica (Curve di livello)",
                "2. Carta Escursionismo / Bici (CyclOSM)",
                "3. Carta Stradale & Parchi (OpenStreetMap)",
                "4. Carta Satellite Reale (Foto Aerea)",
                "⛰️ Cerca Salite Fattibili Vicine",
                "❌ Rimuovi traccia GPX e segnaposto",
                "🧹 Svuota Cache Mappe Offline"
            )
            AlertDialog.Builder(requireContext())
                .setTitle("🗺️ Scegli Cartina o Gestisci Mappa")
                .setItems(options) { _, which ->
                    when (which) {
                        in 0..3 -> applyMapTileSource(which)
                        4 -> searchNearbyClimbsInteractive()
                        5 -> {
                            clearReferenceGpxFromMap()
                            TrackingRepository.updateSuggestedClimbs(emptyList())
                            tvMapStatus.text = "Traccia GPX e segnaposto rimossi dalla mappa."
                            Toast.makeText(requireContext(), "Traccia GPX rimossa.", Toast.LENGTH_SHORT).show()
                        }
                        else -> {
                            try {
                                val cacheDir = Configuration.getInstance().osmdroidTileCache
                                cacheDir?.deleteRecursively()
                                cacheDir?.mkdirs()
                                map.tileProvider.clearTileCache()
                                map.invalidate()
                                tvMapStatus.text = "Cache mappe offline svuotata."
                                Toast.makeText(requireContext(), "Mappe offline rimosse.", Toast.LENGTH_SHORT).show()
                            } catch (_: Exception) {}
                        }
                    }
                }
                .show()
        }
    }

    private fun searchNearbyClimbsInteractive() {
        val ctx = requireContext()
        val st = TrackingRepository.stats.value
        val center = if (st.currentLat != null && st.currentLon != null) {
            GeoPoint(st.currentLat, st.currentLon)
        } else {
            val c = osmMapView?.mapCenter
            if (c != null) GeoPoint(c.latitude, c.longitude) else null
        }

        if (center == null) {
            Toast.makeText(ctx, "Attendi la posizione GPS o sposta la mappa.", Toast.LENGTH_SHORT).show()
            return
        }

        val sess = TrackingRepository.activeCoachSession
        val missingGain = if (sess != null) {
            (sess.targetGainM - st.elevationGain.toInt()).coerceAtLeast(50)
        } else 120
        val remMin = if (sess != null) {
            ((sess.targetMinutes * 60L - st.movingSeconds) / 60L).toInt().coerceAtLeast(25)
        } else 50

        tvMapStatus.text = "⛰️ Ricerca salite fattibili nel raggio di 3 km..."
        Toast.makeText(ctx, "Ricerca salite fattibili nelle vicinanze...", Toast.LENGTH_SHORT).show()

        Thread {
            val found = ClimbAdvisorEngine.findFeasibleClimbs(
                context = ctx.applicationContext,
                currentLat = center.latitude,
                currentLon = center.longitude,
                currentAltM = st.currentAltitude,
                missingGainM = missingGain,
                remainingMinutes = remMin
            )
            TrackingRepository.updateSuggestedClimbs(found)

            activity?.runOnUiThread {
                if (!isAdded || view == null) return@runOnUiThread
                if (found.isEmpty()) {
                    tvMapStatus.text = "Nessuna salita mappata entro 3 km."
                    Toast.makeText(ctx, "Nessuna salita trovata entro 3 km da questa posizione.", Toast.LENGTH_LONG).show()
                } else {
                    tvMapStatus.text = "⛰️ Trovate ${found.size} salite fattibili (toccale sulla mappa)"
                    val items = found.map { c ->
                        val distLabel = if (c.distanceM >= 1000) {
                            String.format(Locale.ITALY, "%.1f km", c.distanceM / 1000.0)
                        } else "${c.distanceM} m"
                        "⛰️ ${c.name} (+${c.estimatedGainM} m D+)\n     A $distLabel verso ${c.directionLabel} • [${c.sourceTag}]"
                    }.toTypedArray()

                    AlertDialog.Builder(ctx)
                        .setTitle("⛰️ Salite Fattibili Vicine (Target D+ ${missingGain}m)")
                        .setItems(items) { _, idx ->
                            val chosen = found[idx]
                            followGpsOnMap = false
                            osmMapView?.controller?.animateTo(GeoPoint(chosen.lat, chosen.lon))
                            osmMapView?.controller?.setZoom(15.5)
                        }
                        .setPositiveButton("Mostra tutte", null)
                        .show()
                }
            }
        }.start()
    }

    private fun observeSuggestedClimbs() {
        viewLifecycleOwner.lifecycleScope.launch {
            TrackingRepository.suggestedClimbs.collect { climbs ->
                renderSuggestedClimbMarkers(climbs)
            }
        }
    }

    private fun renderSuggestedClimbMarkers(climbs: List<NearbyClimb>) {
        val map = osmMapView ?: return
        for (m in climbMarkers) map.overlays.remove(m)
        climbMarkers.clear()

        if (climbs.isEmpty()) {
            map.invalidate()
            return
        }

        for (c in climbs) {
            val distStr = if (c.distanceM >= 1000) String.format(Locale.ITALY, "%.1f km", c.distanceM / 1000.0) else "${c.distanceM} m"
            val mk = Marker(map).apply {
                position = GeoPoint(c.lat, c.lon)
                title = "⛰️ ${c.name} (+${c.estimatedGainM} m)"
                snippet = "A $distStr verso ${c.directionLabel} • Quota ${c.targetEleM}m (${c.sourceTag})"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            climbMarkers.add(mk)
            map.overlays.add(mk)
        }
        tvMapStatus.text = "⛰️ ${climbs.size} salite suggerite dal Coach evidenziate sulla mappa"
        map.invalidate()
    }

    private fun clearReferenceGpxFromMap() {
        val map = osmMapView ?: return
        referenceGpxLine?.let { map.overlays.remove(it) }
        referenceGpxLine = null
        for (m in referenceMarkers) map.overlays.remove(m)
        referenceMarkers.clear()
        map.invalidate()
    }

    private fun displayRouteOnCaiMap(geoPoints: List<GeoPoint>, waypoints: List<ParsedGpxWaypoint>, statusText: String) {
        val map = osmMapView ?: return
        if (geoPoints.isEmpty()) {
            Toast.makeText(requireContext(), "Nessuna coordinata GPS trovata nel percorso.", Toast.LENGTH_SHORT).show()
            return
        }

        followGpsOnMap = false
        hasCenteredMapOnce = true
        clearReferenceGpxFromMap()

        if (geoPoints.size >= 2) {
            referenceGpxLine = Polyline(map).apply {
                outlinePaint.color = Color.parseColor("#38BDF8")
                outlinePaint.strokeWidth = 10f
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
                setPoints(geoPoints)
            }
            map.overlays.add(referenceGpxLine)
        }

        val startMk = Marker(map).apply {
            position = geoPoints.first()
            title = "🚩 Partenza"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        referenceMarkers.add(startMk)
        map.overlays.add(startMk)

        if (geoPoints.size >= 2) {
            val endMk = Marker(map).apply {
                position = geoPoints.last()
                title = "🏁 Arrivo"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            referenceMarkers.add(endMk)
            map.overlays.add(endMk)
        }

        for (w in waypoints) {
            val eleStr = w.ele?.let { " (${it.toInt()}m)" } ?: ""
            val mk = Marker(map).apply {
                position = w.point
                title = "📍 ${w.name}$eleStr"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            referenceMarkers.add(mk)
            map.overlays.add(mk)
        }

        map.controller.setCenter(geoPoints.first())
        map.controller.setZoom(15.0)
        map.invalidate()

        if (geoPoints.size >= 2) {
            val bbox = BoundingBox.fromGeoPoints(geoPoints)
            val hasSpan = (bbox.latNorth - bbox.latSouth) > 0.0002 || (bbox.lonEast - bbox.lonWest) > 0.0002
            map.postDelayed({
                try {
                    if (hasSpan && map.width > 0 && map.height > 0) {
                        map.zoomToBoundingBox(bbox, true, dp(48))
                    } else {
                        map.controller.animateTo(geoPoints.first())
                        map.controller.setZoom(15.5)
                    }
                    map.invalidate()
                } catch (_: Exception) {}
            }, 250L)
        }

        tvMapStatus.text = statusText
    }

    fun showWorkoutRoute(item: WorkoutRecord) {
        if (!isAdded || view == null) return
        val parsed = GpxManager.parseWorkoutRoute(requireContext(), item)
        if (parsed.points.isEmpty()) {
            Toast.makeText(requireContext(), "Nessuna traccia GPX valida salvata per questa uscita.", Toast.LENGTH_SHORT).show()
            return
        }
        val status = String.format(
            Locale.ITALY,
            "📍 Storico %s • %.2f km • D+ %dm (%d punti in blu)",
            item.dateLabel, item.distanceKm, item.gainMeters, parsed.points.size
        )
        displayRouteOnCaiMap(parsed.points, parsed.waypoints, status)
        Toast.makeText(requireContext(), "Percorso caricato su Mappa CAI! (Tieni premuto per condividere)", Toast.LENGTH_SHORT).show()
    }

    private fun loadExternalGpxOntoMap(uri: Uri) {
        try {
            val parsed = requireContext().contentResolver.openInputStream(uri)?.use { stream ->
                GpxManager.parseGpxStream(stream)
            }
            if (parsed == null || parsed.points.size < 2) {
                Toast.makeText(requireContext(), "Nessuna traccia valida trovata nel file GPX.", Toast.LENGTH_SHORT).show()
                return
            }
            displayRouteOnCaiMap(parsed.points, parsed.waypoints, "📍 Traccia GPX caricata (${parsed.points.size} punti in blu)")
            Toast.makeText(requireContext(), "Traccia GPX caricata sulla mappa!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "Errore lettura GPX: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun downloadVisibleAreaOffline() {
        val map = osmMapView ?: return
        val ctx = requireContext()
        val bbox = map.boundingBox
        val currentZoom = map.zoomLevelDouble.toInt().coerceIn(11, 15)
        val minZ = currentZoom
        val maxZ = (currentZoom + 2).coerceAtMost(16)

        AlertDialog.Builder(ctx)
            .setTitle("⬇️ Scarica Mappa & Sentieri CAI Offline")
            .setMessage("Verrà salvata nella memoria del telefono l'area inquadrata (zoom $minZ–$maxZ, inclusi sentieri CAI) per l'uso offline in montagna.\n\nProcedere?")
            .setPositiveButton("Scarica ora") { _, _ ->
                try {
                    val cacheManager = CacheManager(map)
                    val tileCount = cacheManager.possibleTilesInArea(bbox, minZ, maxZ)
                    if (tileCount > 900) {
                        Toast.makeText(ctx, "Area troppo vasta ($tileCount riquadri). Fai un po' più di zoom prima di scaricare.", Toast.LENGTH_LONG).show()
                        return@setPositiveButton
                    }
                    tvMapStatus.text = "Download offline in corso ($tileCount riquadri)..."
                    cacheManager.downloadAreaAsync(
                        ctx, bbox, minZ, maxZ,
                        object : CacheManager.CacheManagerCallback {
                            override fun onTaskComplete() {
                                activity?.runOnUiThread {
                                    tvMapStatus.text = "✅ Zona salvata offline ($tileCount riquadri)"
                                    Toast.makeText(ctx, "Mappa offline pronta per l'uso senza campo!", Toast.LENGTH_LONG).show()
                                }
                            }
                            override fun onTaskFailed(errors: Int) {
                                activity?.runOnUiThread {
                                    tvMapStatus.text = "⚠️ Download completato con $errors errori (verifica Wi-Fi)"
                                }
                            }
                            override fun updateProgress(progress: Int, currentZoomLevel: Int, zoomMin: Int, zoomMax: Int) {
                                activity?.runOnUiThread {
                                    tvMapStatus.text = "Scaricamento offline: $progress / $tileCount riquadri..."
                                }
                            }
                            override fun downloadStarted() {}
                            override fun setPossibleTilesInArea(total: Int) {}
                        }
                    )
                } catch (e: Exception) {
                    Toast.makeText(ctx, "Errore download offline: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun observeStatsForMapAndHud() {
        viewLifecycleOwner.lifecycleScope.launch {
            TrackingRepository.stats.collect { st ->
                tvMapHudDist.text = String.format(Locale.ITALY, "%.2f km", st.distanceMeters / 1000.0)
                tvMapHudGain.text = "D+ ${st.elevationGain.toInt()} m"
                tvMapHudSpeed.text = String.format(Locale.ITALY, "%.1f km/h", st.instantSpeedKmh)
                refreshLiveMapOverlay(st)
            }
        }
    }

    private fun refreshLiveMapOverlay(st: LiveStats) {
        val map = osmMapView ?: return
        val pts = TrackingRepository.getTrackPointsSnapshot()
        if (pts.isNotEmpty()) {
            liveTrackLine?.setPoints(pts.map { GeoPoint(it.lat, it.lon) })
        }

        val wpts = TrackingRepository.getWaypointsSnapshot()
        if (wpts.size != waypointMarkers.size) {
            for (m in waypointMarkers) map.overlays.remove(m)
            waypointMarkers.clear()
            for (w in wpts) {
                val mk = Marker(map).apply {
                    position = GeoPoint(w.lat, w.lon)
                    title = "📍 ${w.name} (${w.ele.toInt()}m)"
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                }
                waypointMarkers.add(mk)
                map.overlays.add(mk)
            }
        }

        val cLat = st.currentLat
        val cLon = st.currentLon
        if (cLat != null && cLon != null) {
            val pos = GeoPoint(cLat, cLon)
            userMarker?.position = pos
            if (!hasCenteredMapOnce) {
                hasCenteredMapOnce = true
                map.controller.setCenter(pos)
            } else if (followGpsOnMap && isVisible) {
                map.controller.animateTo(pos)
            }
        }
        if (isVisible) map.invalidate()
    }
}
