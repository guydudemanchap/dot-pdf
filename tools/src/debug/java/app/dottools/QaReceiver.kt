package app.dottools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread
import app.dottools.chamber.Chamber
import app.dottools.data.Place
import app.dottools.data.Settings
import app.dottools.data.ToolId
import app.dottools.engine.CountdownTimer
import app.dottools.engine.Metronome
import app.dottools.engine.Stopwatch
import app.dottools.engine.Trail
import app.dottools.panel.PanelService

/**
 * Only in the debug build. The CI emulator script sends these to open the panel,
 * switch tools and start things, then screenshots the result:
 *   adb shell am broadcast -n app.dottools/.QaReceiver --es tool RULER
 */
class QaReceiver : BroadcastReceiver() {
    /** The chamber blocks screenshots; "qa" lifts that for this run so the check can photograph it. */
    private fun chamber(what: String) {
        when (what) {
            "qa" -> Chamber.qa = true
            "lock" -> Chamber.lock()
            "fill" -> thread { fill() }
            else -> Chamber.jump.value = what
        }
    }

    private fun picture(seed: Int): ByteArray {
        val bmp = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(24 + seed * 30, 26 + seed * 12, 30))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (y in 0 until 12) for (x in 0 until 9) {
            paint.color = if ((x * 7 + y * 3 + seed) % 5 == 0) Color.rgb(217, 101, 43) else Color.rgb(90 + seed * 20, 86, 80)
            c.drawCircle(50f + x * 100f, 50f + y * 100f, 16f + ((x + y + seed) % 3) * 9f, paint)
        }
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
    }

    private fun pdf(): ByteArray {
        val doc = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f; color = Color.BLACK }
        for (n in 1..3) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, n).create())
            page.canvas.drawText("Sealed document, page $n", 60f, 90f, paint)
            for (i in 0 until 18) page.canvas.drawText("A line of text to show how a page reads in here.", 60f, 150f + i * 32f, paint)
            doc.finishPage(page)
        }
        return ByteArrayOutputStream().also { doc.writeTo(it); doc.close() }.toByteArray()
    }

    private fun fill() {
        Chamber.addBytes("route notes.txt", "text/plain", "Water at the well, two hours north.\nThe ridge path is washed out; use the lower one.\n".repeat(6).toByteArray())
        Chamber.addBytes("papers.pdf", "application/pdf", pdf())
        for (i in 0 until 5) Chamber.addBytes("IMG_${2040 + i}.jpg", "image/jpeg", picture(i))
        Chamber.saveNote(null, "Meet at the well\nBring the long rope and both lamps. Leave before first light.")
    }

    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra("panel")?.let { v -> Settings.updatePanel { it.copy(enabled = v == "on") } }
        intent.getStringExtra("tool")?.let { name -> ToolId.entries.firstOrNull { it.name == name }?.let { PanelService.qaPick(it) } }
        if (intent.getStringExtra("open") == "1") PanelService.qaOpen()
        if (intent.getStringExtra("close") == "1") PanelService.qaClose()
        when (intent.getStringExtra("metronome")) {
            "on" -> Metronome.start(context)
            "off" -> Metronome.stop()
        }
        intent.getStringExtra("timer")?.let { v ->
            CountdownTimer.cancel(context)
            val secs = v.toLongOrNull()
            if (secs != null) {
                CountdownTimer.setDuration(context, secs * 1000)
                CountdownTimer.start(context)
            }
        }
        intent.getStringExtra("chamber")?.let { chamber(it) }
        intent.getStringExtra("morse")?.let { Chamber.qaMessage.value = it.replace('_', ' ') }
        intent.getStringExtra("place")?.let { v ->
            val parts = v.split(',')
            if (parts.size == 3) Settings.addPlace(Place(parts[0], parts[1].toDouble(), parts[2].toDouble(), System.currentTimeMillis()))
        }
        when (intent.getStringExtra("trail")) {
            "start" -> Trail.start(context)
            "stop" -> Trail.stop(context)
            "clear" -> Trail.clear(context)
        }
        when (intent.getStringExtra("stopwatch")) {
            "start" -> Stopwatch.start()
            "lap" -> Stopwatch.lap()
            "pause" -> Stopwatch.pause()
            "reset" -> Stopwatch.reset()
        }
    }
}
