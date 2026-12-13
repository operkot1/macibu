package lv.macibu.telemetry.ui.components

import android.graphics.Color as AColor
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.core.geo.Geo
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline

/**
 * OpenStreetMap (osmdroid) — no API key and works without Google Play Services, which many head
 * units lack. Tiles are cached; without internet the route and events are still drawn on a blank
 * background.
 */
@Composable
fun RouteMap(
    samples: List<TelemetrySample>,
    events: List<DrivingEvent>,
    modifier: Modifier = Modifier,
    height: Dp = 320.dp,
    cursor: TelemetrySample? = null,
    onEventClick: (DrivingEvent) -> Unit = {},
) {
    val context = LocalContext.current
    val map = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            minZoomLevel = 4.0
            maxZoomLevel = 19.0
        }
    }
    DisposableEffect(Unit) { onDispose { map.onDetach() } }
    val onClick by rememberUpdatedState(onEventClick)
    // Route thinned to points >= 5 m apart: an hour at 5 Hz is ~18k fixes, far more than a map line needs.
    val pts = remember(samples) { decimate(samples, 5.0) }
    // Route line and event markers are built once per data set, not on every cursor move.
    val staticOverlays = remember(pts, events) {
        buildList<Overlay> {
            if (pts.size >= 2) add(Polyline(map).apply {
                setPoints(pts)
                outlinePaint.color = AColor.rgb(77, 163, 255)
                outlinePaint.strokeWidth = 8f
            })
            events.filter { it.lat != null && it.lon != null }.forEachIndexed { i, e ->
                add(Marker(map).apply {
                    position = GeoPoint(e.lat!!, e.lon!!)
                    title = "${i + 1}. ${e.type.title}"
                    snippet = e.description
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon?.setTint(
                        when {
                            e.needsReview -> AColor.rgb(181, 124, 255)
                            e.severity >= Severity.HIGH -> AColor.rgb(255, 77, 94)
                            else -> AColor.rgb(255, 176, 32)
                        },
                    )
                    setOnMarkerClickListener { mk, _ -> onClick(e); mk.showInfoWindow(); true }
                })
            }
        }
    }
    val cursorMarker = remember {
        Marker(map).apply {
            title = "Selected moment"
            icon = icon?.mutate()?.apply { setTint(AColor.WHITE) }
        }
    }
    AndroidView(
        factory = { map },
        modifier = modifier.fillMaxWidth().height(height),
        update = { m ->
            if (m.getTag(R_TAG_OVERLAYS) !== staticOverlays) {
                m.setTag(R_TAG_OVERLAYS, staticOverlays)
                m.overlays.clear()
                m.overlays.addAll(staticOverlays)
            }
            // Only the cursor marker moves when the selected moment changes.
            val c = cursor?.takeIf { it.lat != null && it.lon != null }
            if (c != null) {
                cursorMarker.position = GeoPoint(c.lat!!, c.lon!!)
                if (cursorMarker !in m.overlays) m.overlays.add(cursorMarker)
            } else m.overlays.remove(cursorMarker)
            if (pts.size >= 2 && m.tag != pts.size) {
                m.tag = pts.size
                m.post { m.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.2f), false) }
            }
            m.invalidate()
        },
    )
}

/** Key for remembering which overlay set is installed on the MapView (any unique id resource works). */
private val R_TAG_OVERLAYS = android.R.id.list

/** GPS fixes thinned so that consecutive points are at least [minStepM] apart (first and last kept). */
internal fun decimate(samples: List<TelemetrySample>, minStepM: Double): List<GeoPoint> {
    val out = ArrayList<GeoPoint>()
    var lastLat = 0.0; var lastLon = 0.0; var have = false
    var tailLat = 0.0; var tailLon = 0.0; var tailAdded = true
    for (s in samples) {
        val lat = s.lat ?: continue
        val lon = s.lon ?: continue
        tailLat = lat; tailLon = lon
        if (!have || Geo.distanceM(lastLat, lastLon, lat, lon) >= minStepM) {
            out += GeoPoint(lat, lon); lastLat = lat; lastLon = lon; have = true; tailAdded = true
        } else tailAdded = false
    }
    if (!tailAdded) out += GeoPoint(tailLat, tailLon)
    return out
}
