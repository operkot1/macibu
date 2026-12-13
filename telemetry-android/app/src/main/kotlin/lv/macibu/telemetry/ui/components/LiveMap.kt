package lv.macibu.telemetry.ui.components

import android.graphics.Color as AColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import lv.macibu.telemetry.core.live.RoutePoint
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.ui.theme.C
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.Polygon

/** Map marker colour by kind of event (legend on the dashboard uses the same colours). */
fun eventKindColor(e: DrivingEvent): Color = when {
    e.type == EventType.EMERGENCY_BRAKING -> C.Demo // "check", not an automatic error
    e.type.category == ScoreCategory.BRAKING -> C.Danger
    e.type.category == ScoreCategory.ACCELERATION -> C.Warn
    e.type.category == ScoreCategory.CORNERING || e.type.category == ScoreCategory.MANEUVERS -> C.Blue
    else -> C.Muted
}

/**
 * Mini map for the live dashboard: route so far, event dots, current position; follows the car at a fixed
 * zoom, no gestures (nothing to operate while driving). Overlays are rebuilt only when the route or the
 * event list actually changes, not on every 5 Hz tick.
 */
@Composable
fun LiveMap(route: List<RoutePoint>, current: RoutePoint?, events: List<DrivingEvent>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val map = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(false)
            isClickable = false
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(16.5)
        }
    }
    DisposableEffect(Unit) { onDispose { map.onDetach() } }
    val key = remember { IntArray(2) { -1 } }
    AndroidView(factory = { map }, modifier = modifier, update = { m ->
        if (key[0] != route.size || key[1] != events.size) {
            key[0] = route.size; key[1] = events.size
            m.overlays.clear()
            if (route.size >= 2) m.overlays += Polyline(m).apply {
                setPoints(route.map { GeoPoint(it.lat, it.lon) })
                outlinePaint.color = AColor.rgb(77, 163, 255)
                outlinePaint.strokeWidth = 9f
            }
            events.filter { it.lat != null && it.lon != null }.forEach { e ->
                m.overlays += dot(m, GeoPoint(e.lat!!, e.lon!!), 15.0, eventKindColor(e).toArgb())
            }
        }
        // Current position marker is replaced every update (cheap: one polygon).
        m.overlays.removeAll { it is Polygon && it.id == CURRENT }
        current?.let {
            val p = GeoPoint(it.lat, it.lon)
            m.overlays += dot(m, p, 18.0, AColor.WHITE).apply { id = CURRENT }
            m.controller.setCenter(p)
        }
        m.invalidate()
    })
}

private const val CURRENT = "current"

private fun dot(m: MapView, p: GeoPoint, radiusM: Double, color: Int) = Polygon(m).apply {
    points = Polygon.pointsAsCircle(p, radiusM)
    fillPaint.color = color
    outlinePaint.color = AColor.BLACK
    outlinePaint.strokeWidth = 3f
    setOnClickListener { _, _, _ -> true }
}
