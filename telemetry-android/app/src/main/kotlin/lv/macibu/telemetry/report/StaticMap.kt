package lv.macibu.telemetry.report

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** One 256×256 web-mercator tile, or null if it can't be had (offline, missing). */
fun interface TileSource {
    fun tile(z: Int, x: Int, y: Int): Bitmap?
}

/**
 * OpenStreetMap tiles for the PDF: first the osmdroid cache (tiles the app already showed on the
 * report screen), then our own file cache, then tile.openstreetmap.org with an identifying
 * User-Agent, as the OSM tile policy asks. A report needs ~10–20 tiles; after a few network failures
 * in a row we stop trying (offline) and the route is drawn on a plain background.
 */
class OsmTileSource(private val context: Context) : TileSource {
    private val dir = File(context.cacheDir, "osm/pdf-tiles")
    private var networkFailures = 0
    private val osmdroidCache by lazy {
        runCatching { org.osmdroid.tileprovider.modules.SqlTileWriter() }.getOrNull()
    }

    override fun tile(z: Int, x: Int, y: Int): Bitmap? {
        fromOsmdroid(z, x, y)?.let { return it }
        val f = File(dir, "$z/$x/$y.png")
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 30L * 24 * 3600_000) {
            BitmapFactory.decodeFile(f.path)?.let { return it }
        }
        if (networkFailures >= 3) return null
        return runCatching {
            val c = URL("https://tile.openstreetmap.org/$z/$x/$y.png").openConnection() as HttpURLConnection
            c.connectTimeout = 4_000; c.readTimeout = 6_000
            c.setRequestProperty("User-Agent", "DrivingSchoolTelemetry/0.1 (Android head unit lesson report)")
            try {
                if (c.responseCode != 200) error("HTTP ${c.responseCode}")
                val bytes = c.inputStream.use { it.readBytes() }
                f.parentFile?.mkdirs(); f.writeBytes(bytes)
                networkFailures = 0
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } finally { c.disconnect() }
        }.onFailure { networkFailures++ }.getOrNull()
    }

    private fun fromOsmdroid(z: Int, x: Int, y: Int): Bitmap? = runCatching {
        val d = osmdroidCache?.loadTile(
            org.osmdroid.tileprovider.tilesource.TileSourceFactory.MAPNIK,
            org.osmdroid.util.MapTileIndex.getTileIndex(z, x, y),
        )
        (d as? BitmapDrawable)?.bitmap
    }.getOrNull()

    fun close() { runCatching { osmdroidCache?.onDetach() } }
}

data class MapPoint(val lat: Double, val lon: Double)
data class MapMarker(val lat: Double, val lon: Double, val label: String, val color: Int)

/** Result: the picture, and whether a real map background could be drawn under the route. */
class StaticMapImage(val bitmap: Bitmap, val hasTiles: Boolean)

/**
 * Renders route + numbered markers over OSM tiles into a bitmap of [widthPx]×[heightPx]
 * (tile pixels 1:1, so map labels stay crisp). Pure drawing; tiles come from [tiles].
 */
object StaticMapRenderer {
    private const val TILE = 256.0

    private fun x(lon: Double, z: Int) = (lon + 180.0) / 360.0 * TILE * (1 shl z)
    private fun y(lat: Double, z: Int): Double {
        val r = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        return (1.0 - ln(tan(r) + 1.0 / kotlin.math.cos(r)) / PI) / 2.0 * TILE * (1 shl z)
    }

    fun render(
        route: List<MapPoint>, markers: List<MapMarker>, widthPx: Int, heightPx: Int,
        tiles: TileSource?, routeColor: Int, startColor: Int, finishColor: Int,
    ): StaticMapImage {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(241, 243, 245))
        if (route.size < 2) return StaticMapImage(bmp, false)

        val all = route + markers.map { MapPoint(it.lat, it.lon) }
        val minLat = all.minOf { it.lat }; val maxLat = all.maxOf { it.lat }
        val minLon = all.minOf { it.lon }; val maxLon = all.maxOf { it.lon }
        // Largest zoom at which the route (plus margin for markers) fits.
        var z = 17
        while (z > 3) {
            val w = x(maxLon, z) - x(minLon, z); val h = y(minLat, z) - y(maxLat, z)
            if (w <= widthPx * 0.86 && h <= heightPx * 0.82) break
            z--
        }
        val cx = (x(minLon, z) + x(maxLon, z)) / 2; val cy = (y(minLat, z) + y(maxLat, z)) / 2
        val left = cx - widthPx / 2.0; val top = cy - heightPx / 2.0
        fun px(p: MapPoint) = (x(p.lon, z) - left).toFloat() to (y(p.lat, z) - top).toFloat()

        // Tiles.
        var drawn = 0
        if (tiles != null) {
            val n = 1 shl z
            val tx0 = floor(left / TILE).toInt(); val tx1 = floor((left + widthPx) / TILE).toInt()
            val ty0 = max(0, floor(top / TILE).toInt()); val ty1 = min(n - 1, floor((top + heightPx) / TILE).toInt())
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            for (ty in ty0..ty1) for (tx in tx0..tx1) {
                val t = tiles.tile(z, ((tx % n) + n) % n, ty) ?: continue
                c.drawBitmap(t, (tx * TILE - left).toFloat(), (ty * TILE - top).toFloat(), paint)
                drawn++
            }
            // Calm the map down so the route reads first.
            if (drawn > 0) c.drawColor(Color.argb(70, 255, 255, 255))
        }

        // Route: white casing + coloured line.
        val path = Path()
        route.forEachIndexed { i, p -> val (a, b) = px(p); if (i == 0) path.moveTo(a, b) else path.lineTo(a, b) }
        val casing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 7f; color = Color.WHITE
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        val line = Paint(casing).apply { strokeWidth = 3.5f; color = routeColor }
        c.drawPath(path, casing); c.drawPath(path, line)

        // Start / finish.
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        fun dot(p: MapPoint, col: Int, r: Float) {
            val (a, b) = px(p)
            c.drawCircle(a, b, r + 2.5f, ring); fill.color = col; c.drawCircle(a, b, r, fill)
        }
        dot(route.first(), startColor, 6f)
        dot(route.last(), finishColor, 6f)

        // Numbered event markers.
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 11f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        markers.forEach { m ->
            val (a, b) = px(MapPoint(m.lat, m.lon))
            val r = if (m.label.length > 1) 10f else 9f
            c.drawCircle(a, b, r + 2f, ring); fill.color = m.color; c.drawCircle(a, b, r, fill)
            c.drawText(m.label, a, b + 4f, txt)
        }
        return StaticMapImage(bmp, drawn > 0)
    }
}
