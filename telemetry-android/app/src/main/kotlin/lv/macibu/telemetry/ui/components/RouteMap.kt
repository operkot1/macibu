package lv.macibu.telemetry.ui.components

import android.graphics.Color as AColor
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.core.model.TelemetrySample
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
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
    val pts = remember(samples) { samples.filter { it.lat != null && it.lon != null }.map { GeoPoint(it.lat!!, it.lon!!) } }
    AndroidView(
        factory = { map },
        modifier = modifier.fillMaxWidth().height(height),
        update = { m ->
            m.overlays.clear()
            if (pts.size >= 2) {
                m.overlays += Polyline(m).apply {
                    setPoints(pts)
                    outlinePaint.color = AColor.rgb(77, 163, 255)
                    outlinePaint.strokeWidth = 8f
                }
            }
            events.filter { it.lat != null && it.lon != null }.forEachIndexed { i, e ->
                m.overlays += Marker(m).apply {
                    position = GeoPoint(e.lat!!, e.lon!!)
                    title = "${i + 1}. ${e.type.titleRu}"
                    snippet = e.description
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    icon?.setTint(
                        when {
                            e.needsReview -> AColor.rgb(181, 124, 255)
                            e.severity >= Severity.HIGH -> AColor.rgb(255, 77, 94)
                            else -> AColor.rgb(255, 176, 32)
                        },
                    )
                    setOnMarkerClickListener { mk, _ -> onEventClick(e); mk.showInfoWindow(); true }
                }
            }
            cursor?.let { c ->
                if (c.lat != null && c.lon != null) m.overlays += Marker(m).apply {
                    position = GeoPoint(c.lat!!, c.lon!!)
                    title = "Выбранный момент"
                    icon?.setTint(AColor.WHITE)
                }
            }
            if (pts.size >= 2 && m.tag != pts.size) {
                m.tag = pts.size
                m.post { m.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.2f), false) }
            }
            m.invalidate()
        },
    )
}
