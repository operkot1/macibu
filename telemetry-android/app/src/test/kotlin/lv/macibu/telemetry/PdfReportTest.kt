package lv.macibu.telemetry

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import lv.macibu.telemetry.report.PdfExporter
import lv.macibu.telemetry.report.RawCsvExporter
import lv.macibu.telemetry.report.TileSource
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertTrue

/** Renders the PDF pages of a demo lesson to PNG (build/screenshots/pdf-*.png) and writes the CSV. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi", application = android.app.Application::class)
class PdfReportTest : DesignScreensBase() {
    /** Stand-in for OSM tiles (no network in tests): a light street grid, so the layout is visible. */
    private val fakeTiles = TileSource { _, x, y ->
        Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { b ->
            val cv = Canvas(b)
            cv.drawColor(Color.rgb(236, 238, 232))
            val road = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 6f }
            for (k in 0..3) { cv.drawLine(0f, 32f + k * 64f + (x % 3) * 9, 256f, 40f + k * 64f, road); cv.drawLine(20f + k * 64f + (y % 3) * 7, 0f, 28f + k * 64f, 256f, road) }
        }
    }

    @Test fun rendersReportPagesAndCsv() {
        val id = firstLessonId()
        val d = runBlocking { c.lessons.details(id)!! }
        val pages = PdfExporter(compose.activity, fakeTiles).render(d)
        assertTrue(pages.size in 2..5, "pages: ${pages.size}")
        val dir = File("build/screenshots").apply { mkdirs() }
        pages.forEachIndexed { i, pic ->
            val bmp = Bitmap.createBitmap(595 * 2, 842 * 2, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp); cv.scale(2f, 2f); cv.drawPicture(pic)
            File(dir, "pdf-page-${i + 1}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val csv = RawCsvExporter(compose.activity).export(d).readLines()
        assertTrue(csv.first().startsWith("time_utc,t_ms,lat,lon"))
        assertTrue(csv.size == d.samples.size + 1)
    }
}
