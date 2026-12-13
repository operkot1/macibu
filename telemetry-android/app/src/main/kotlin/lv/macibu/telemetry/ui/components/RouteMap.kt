package lv.macibu.telemetry.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lv.macibu.telemetry.ui.theme.C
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
    val onClick by rememberUpdatedState(onEventClick)
    // Route thinned to points >= 5 m apart: an hour at 5 Hz is ~18k fixes, far more than a map line needs.
    val pts = remember(samples) { decimate(samples, 5.0) }
    // Colours come from the theme tokens (dark/light); the overlay set is rebuilt when they change.
    val colors = RouteColors(C.Accent.toArgb(), C.Demo.toArgb(), C.Danger.toArgb(), C.Warn.toArgb(), C.Text.toArgb())
    // Identity of the data set: overlays are rebuilt only when it changes, not on every cursor move.
    val dataKey = remember(pts, events, colors) { Any() }
    AndroidView(
        // The MapView belongs to this AndroidView: created here, destroyed in onRelease. It is never
        // kept across leaving and re-entering the lazy list (onReset = null: no reuse), so a detached
        // map is never shown again.
        factory = { ctx ->
            RouteMapView(ctx).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                minZoomLevel = 4.0
                maxZoomLevel = 19.0
            }
        },
        modifier = modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(14.dp)),
        onReset = null,
        onRelease = { it.onDetach() },
        update = { m ->
            if (m.installedKey !== dataKey) {
                m.installedKey = dataKey
                m.overlays.clear()
                m.overlays.addAll(buildOverlays(m, pts, events, colors) { onClick(it) })
            }
            // Only the cursor marker moves when the selected moment changes.
            val c = cursor?.takeIf { it.lat != null && it.lon != null }
            if (c != null) {
                m.cursorMarker.icon?.setTint(colors.cursor)
                m.cursorMarker.position = GeoPoint(c.lat!!, c.lon!!)
                if (m.cursorMarker !in m.overlays) m.overlays.add(m.cursorMarker)
            } else m.overlays.remove(m.cursorMarker)
            if (pts.size >= 2 && m.zoomedFor !== pts) {
                m.zoomedFor = pts
                m.post { m.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.2f), false) }
            }
            m.invalidate()
        },
    )
}

private data class RouteColors(val route: Int, val review: Int, val high: Int, val low: Int, val cursor: Int)

/** MapView that carries its own Compose-side state (no view tags). */
private class RouteMapView(ctx: android.content.Context) : MapView(ctx) {
    var installedKey: Any? = null
    var zoomedFor: Any? = null
    val cursorMarker = Marker(this).apply { title = "Selected moment"; icon = icon?.mutate() }
}

private fun buildOverlays(
    map: MapView, pts: List<GeoPoint>, events: List<DrivingEvent>, c: RouteColors, onClick: (DrivingEvent) -> Unit,
): List<Overlay> = buildList {
    if (pts.size >= 2) add(Polyline(map).apply {
        setPoints(pts)
        outlinePaint.color = c.route
        outlinePaint.strokeWidth = 7f
        outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
        outlinePaint.strokeJoin = android.graphics.Paint.Join.ROUND
        outlinePaint.isAntiAlias = true
    })
    events.filter { it.lat != null && it.lon != null }.forEachIndexed { i, e ->
        add(Marker(map).apply {
            position = GeoPoint(e.lat!!, e.lon!!)
            title = "${i + 1}. ${e.type.title}"
            snippet = e.description
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            icon = icon?.mutate()?.apply {
                setTint(
                    when {
                        e.needsReview -> c.review
                        e.severity >= Severity.HIGH -> c.high
                        else -> c.low
                    },
                )
            }
            setOnMarkerClickListener { mk, _ -> onClick(e); mk.showInfoWindow(); true }
        })
    }
}

/** Quiet legend for [RouteMap]: route line, severe / minor events, awaiting review, selected moment. */
@Composable
fun RouteLegend(modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendItem("Route") { Box(Modifier.size(width = 14.dp, height = 3.dp).background(C.Accent, CircleShape)) }
        LegendItem("Severe") { LegendDot(C.Danger) }
        LegendItem("Minor") { LegendDot(C.Warn) }
        LegendItem("Review") { LegendDot(C.Demo) }
    }
}

@Composable
private fun LegendDot(color: Color) = Box(Modifier.size(8.dp).background(color, CircleShape))

@Composable
private fun LegendItem(label: String, swatch: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        swatch()
        Text(label, color = C.Muted, fontSize = 12.sp)
    }
}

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
