package com.ultron.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Modern PDF layouts for Resume and Biodata.
 *
 * It renders from the final (possibly user-edited) document text, so whatever the user
 * sees in the editor is exactly what lands in the PDF. Headings are the ALL-CAPS lines
 * produced by MainActivity.buildDocumentText().
 */
object DocumentPdf {

    private const val W = 595
    private const val H = 842

    private val NAVY = Color.rgb(22, 30, 66)
    private val NAVY_2 = Color.rgb(44, 58, 125)
    private val CYAN = Color.rgb(64, 201, 245)
    private val PINK = Color.rgb(236, 112, 208)
    private val INK = Color.rgb(32, 38, 56)
    private val MUTED = Color.rgb(104, 112, 138)
    private val SOFT = Color.rgb(241, 244, 252)

    fun render(ctx: Context, type: String, content: String, photoUri: Uri?, out: OutputStream) {
        val photo = loadPhoto(ctx, photoUri)
        val pdf = PdfDocument()
        try {
            if (type == "Resume") renderResume(pdf, content, photo) else renderBiodata(pdf, content, photo)
            pdf.writeTo(out)
        } finally {
            pdf.close()
            photo?.recycle()
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun paint(color: Int, size: Float, bold: Boolean = false, medium: Boolean = false): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            typeface = when {
                bold -> Typeface.create("sans-serif", Typeface.BOLD)
                medium -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
        }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }

    private fun isHeading(line: String, index: Int): Boolean =
        index > 0 && line.isNotBlank() && line.length < 42 && line == line.uppercase(Locale.getDefault()) && line.any { it.isLetter() }

    private fun wrap(text: String, p: Paint, maxWidth: Float): List<String> {
        val result = ArrayList<String>()
        text.split("\n").forEach { raw ->
            if (raw.isBlank()) { result.add(""); return@forEach }
            var current = ""
            raw.trim().split(Regex("\\s+")).forEach { word ->
                var w = word
                // a single very long token (url / email) must still fit
                while (p.measureText(w) > maxWidth && w.length > 1) {
                    var cut = w.length - 1
                    while (cut > 1 && p.measureText(w.substring(0, cut)) > maxWidth) cut--
                    if (current.isNotEmpty()) { result.add(current); current = "" }
                    result.add(w.substring(0, cut))
                    w = w.substring(cut)
                }
                val candidate = if (current.isEmpty()) w else "$current $w"
                if (p.measureText(candidate) > maxWidth && current.isNotEmpty()) { result.add(current); current = w }
                else current = candidate
            }
            if (current.isNotEmpty()) result.add(current)
        }
        return result
    }

    private fun loadPhoto(ctx: Context, uri: Uri?): Bitmap? {
        if (uri == null) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 900 || bounds.outHeight / sample > 900) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Throwable) { null }
    }

    /** Draws [bmp] centre-cropped into [dst]; circular when [circle] is true. */
    private fun drawPhoto(c: Canvas, bmp: Bitmap, dst: RectF, circle: Boolean, radius: Float) {
        val src = if (bmp.width.toFloat() / bmp.height > dst.width() / dst.height()) {
            val w = (bmp.height * dst.width() / dst.height()).toInt().coerceIn(1, bmp.width)
            Rect((bmp.width - w) / 2, 0, (bmp.width + w) / 2, bmp.height)
        } else {
            val h = (bmp.width * dst.height() / dst.width()).toInt().coerceIn(1, bmp.height)
            Rect(0, (bmp.height - h) / 2, bmp.width, (bmp.height + h) / 2)
        }
        c.save()
        val path = Path()
        if (circle) path.addOval(dst, Path.Direction.CW) else path.addRoundRect(dst, radius, radius, Path.Direction.CW)
        c.clipPath(path)
        c.drawBitmap(bmp, src, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        c.restore()
    }

    private fun initials(name: String): String =
        name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifBlank { "M" }

    private fun gradientBar(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(l, t, r, b, CYAN, PINK, Shader.TileMode.CLAMP) }
        c.drawRoundRect(l, t, r, b, radius, radius, p)
    }

    // ------------------------------------------------------------------ RESUME

    private class Section(val title: String, val body: String)

    private fun parseResume(content: String): Triple<String, List<String>, List<Section>> {
        val lines = content.lines()
        val name = lines.firstOrNull().orEmpty().trim().ifBlank { "Your Name" }
        val contact = ArrayList<String>()
        val sections = ArrayList<Section>()
        var title: String? = null
        val buf = StringBuilder()
        fun flush() { title?.let { sections.add(Section(it, buf.toString().trim())) }; buf.setLength(0) }
        lines.forEachIndexed { i, raw ->
            if (i == 0) return@forEachIndexed
            val line = raw.trim()
            if (isHeading(line, i)) { flush(); title = line }
            else if (title == null) {
                if (line.isNotBlank()) line.split("|").map { it.trim() }.filter { it.isNotBlank() }.forEach { contact.add(it) }
            } else buf.append(raw).append('\n')
        }
        flush()
        return Triple(name, contact, sections)
    }

    private fun renderResume(pdf: PdfDocument, content: String, photo: Bitmap?) {
        val (name, contact, sections) = parseResume(content)
        val sideKeys = setOf("SKILLS", "LANGUAGES")
        val side = sections.filter { it.title in sideKeys }
        val main = sections.filter { it.title !in sideKeys }

        val sideW = 188f
        val padSide = 22f
        val mainX = sideW + 28f
        val mainW = W - mainX - 34f

        val titleP = paint(NAVY, 27f, bold = true)
        val headP = paint(NAVY_2, 12.5f, bold = true).apply { letterSpacing = 0.12f }
        val bodyP = paint(INK, 10.8f)
        val sideHeadP = paint(CYAN, 11f, bold = true).apply { letterSpacing = 0.14f }
        val sideBodyP = paint(Color.rgb(225, 231, 250), 10.2f)

        var pageNum = 1
        var page = pdf.startPage(PdfDocument.PageInfo.Builder(W, H, pageNum).create())
        var c = page.canvas

        fun drawSidebarBase() {
            c.drawRect(0f, 0f, sideW, H.toFloat(), fill(NAVY))
            val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, H - 220f, 0f, H.toFloat(), Color.argb(0, 64, 201, 245), Color.argb(70, 236, 112, 208), Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, H - 220f, sideW, H.toFloat(), glow)
            gradientBar(c, sideW - 3f, 0f, sideW, H.toFloat(), 0f)
        }
        drawSidebarBase()

        // ---- sidebar content (first page only)
        val cx = sideW / 2f
        val r = 52f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3.5f
            shader = LinearGradient(cx - r, 40f, cx + r, 40f + r * 2, CYAN, PINK, Shader.TileMode.CLAMP)
        }
        val circle = RectF(cx - r, 44f, cx + r, 44f + r * 2)
        if (photo != null) {
            drawPhoto(c, photo, circle, true, 0f)
        } else {
            c.drawOval(circle, fill(NAVY_2))
            val ip = paint(Color.WHITE, 34f, bold = true).apply { textAlign = Paint.Align.CENTER }
            c.drawText(initials(name), cx, circle.centerY() + 12f, ip)
        }
        c.drawOval(RectF(circle.left - 5f, circle.top - 5f, circle.right + 5f, circle.bottom + 5f), ring)

        var sy = circle.bottom + 40f
        fun sideSection(title: String, items: List<String>, bullets: Boolean) {
            if (items.isEmpty() || sy > H - 40f) return
            c.drawText(title, padSide, sy, sideHeadP)
            gradientBar(c, padSide, sy + 6f, padSide + 30f, sy + 8.5f, 1.2f)
            sy += 26f
            items.forEach { item ->
                val indent = if (bullets) 12f else 0f
                val wrapped = wrap(item, sideBodyP, sideW - padSide * 2 - indent - 6f)
                wrapped.forEachIndexed { li, ln ->
                    if (sy > H - 34f) return@forEachIndexed
                    if (bullets && li == 0) c.drawCircle(padSide + 3f, sy - 3.4f, 2.2f, fill(CYAN))
                    c.drawText(ln, padSide + indent, sy, sideBodyP)
                    sy += 15.5f
                }
                sy += 3f
            }
            sy += 12f
        }
        sideSection("CONTACT", contact, false)
        side.forEach { sec ->
            val items = sec.body.split(Regex("[\\n,;•]")).map { it.trim().trimStart('-', '*').trim() }.filter { it.isNotBlank() }
            sideSection(sec.title, items, true)
        }

        // ---- main column
        var y = 70f
        wrap(name, titleP, mainW).forEach { ln -> c.drawText(ln, mainX, y, titleP); y += 32f }
        gradientBar(c, mainX, y - 18f, mainX + 64f, y - 14.5f, 2f)
        y += 14f

        fun newPage() {
            pdf.finishPage(page)
            pageNum++
            page = pdf.startPage(PdfDocument.PageInfo.Builder(W, H, pageNum).create())
            c = page.canvas
            drawSidebarBase()
            y = 56f
        }

        main.forEach { sec ->
            if (y + 60f > H - 44f) newPage()
            val heading = when (sec.title) { "CAREER OBJECTIVE" -> "PROFILE"; "PROJECTS & ACHIEVEMENTS" -> "PROJECTS"; else -> sec.title }
            c.drawRoundRect(mainX, y - 11f, mainX + 4f, y + 3f, 2f, 2f, fill(CYAN))
            c.drawText(heading, mainX + 12f, y, headP)
            c.drawRect(mainX + 12f + headP.measureText(heading) + 10f, y - 4f, mainX + mainW, y - 3.4f, fill(Color.rgb(222, 227, 242)))
            y += 22f
            wrap(sec.body, bodyP, mainW).forEach { ln ->
                if (y > H - 44f) newPage()
                if (ln.isNotEmpty()) c.drawText(ln, mainX, y, bodyP)
                y += if (ln.isEmpty()) 7f else 16.2f
            }
            y += 14f
        }
        pdf.finishPage(page)
    }

    // ------------------------------------------------------------------ BIODATA

    private fun renderBiodata(pdf: PdfDocument, content: String, photo: Bitmap?) {
        val lines = content.lines()
        var name = ""
        val rows = ArrayList<Pair<String, String>>()
        val extra = StringBuilder()
        lines.forEachIndexed { i, raw ->
            val line = raw.trim()
            if (i == 0 || line.isBlank()) return@forEachIndexed
            val idx = line.indexOf(':')
            if (idx in 1..30) {
                val label = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                if (label.equals("Name", true) && name.isEmpty()) name = value else rows.add(label to value)
            } else extra.append(line).append('\n')
        }
        if (extra.isNotBlank()) rows.add("Notes" to extra.toString().trim())
        if (name.isBlank()) name = "Biodata"

        val margin = 40f
        val labelP = paint(NAVY_2, 10.5f, bold = true).apply { letterSpacing = 0.04f }
        val valueP = paint(INK, 11.2f)
        val labelW = 128f
        val valueW = W - margin * 2 - labelW - 28f

        var pageNum = 1
        var page = pdf.startPage(PdfDocument.PageInfo.Builder(W, H, pageNum).create())
        var c = page.canvas

        // ---- header band
        val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, 0f, W.toFloat(), 190f, NAVY, NAVY_2, Shader.TileMode.CLAMP) }
        val bandPath = Path().apply { addRoundRect(RectF(0f, -30f, W.toFloat(), 190f), 0f, 0f, Path.Direction.CW) }
        c.drawPath(bandPath, band)
        c.drawCircle(W - 40f, 24f, 90f, fill(Color.argb(28, 64, 201, 245)))
        c.drawCircle(60f, 190f, 70f, fill(Color.argb(24, 236, 112, 208)))
        gradientBar(c, 0f, 186f, W.toFloat(), 190f, 0f)

        c.drawText("B I O D A T A", margin, 62f, paint(CYAN, 11f, bold = true).apply { letterSpacing = 0.2f })
        val nameP = paint(Color.WHITE, 30f, bold = true)
        var ny = 108f
        wrap(name, nameP, W - margin * 2 - 140f).take(2).forEach { ln -> c.drawText(ln, margin, ny, nameP); ny += 36f }
        gradientBar(c, margin, ny - 12f, margin + 56f, ny - 8.5f, 2f)

        val pr = 54f
        val pc = RectF(W - margin - pr * 2, 40f, W - margin, 40f + pr * 2)
        if (photo != null) drawPhoto(c, photo, pc, true, 0f)
        else {
            c.drawOval(pc, fill(Color.argb(60, 255, 255, 255)))
            c.drawText(initials(name), pc.centerX(), pc.centerY() + 12f, paint(Color.WHITE, 34f, bold = true).apply { textAlign = Paint.Align.CENTER })
        }
        c.drawOval(RectF(pc.left - 4f, pc.top - 4f, pc.right + 4f, pc.bottom + 4f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3.2f
            shader = LinearGradient(pc.left, pc.top, pc.right, pc.bottom, CYAN, PINK, Shader.TileMode.CLAMP)
        })

        // ---- detail rows
        var y = 222f
        var rowIndex = 0
        fun footer() {
            val fp = paint(MUTED, 8.5f)
            val stamp = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date())
            c.drawRect(margin, H - 36f, W - margin, H - 35.4f, fill(Color.rgb(222, 227, 242)))
            c.drawText("Created with Ultron  •  $stamp", margin, H - 20f, fp)
        }
        footer()

        rows.forEach { (label, value) ->
            val vLines = wrap(value, valueP, valueW)
            val rowH = (vLines.size * 16f + 20f).coerceAtLeast(38f)
            if (y + rowH > H - 52f) {
                pdf.finishPage(page)
                pageNum++
                page = pdf.startPage(PdfDocument.PageInfo.Builder(W, H, pageNum).create())
                c = page.canvas
                gradientBar(c, 0f, 0f, W.toFloat(), 5f, 0f)
                footer()
                y = 40f
                rowIndex = 0
            }
            val box = RectF(margin, y, W - margin, y + rowH - 6f)
            c.drawRoundRect(box, 10f, 10f, fill(if (rowIndex % 2 == 0) SOFT else Color.WHITE))
            c.drawRoundRect(box.left, box.top + 8f, box.left + 3.5f, box.bottom - 8f, 2f, 2f, fill(CYAN))
            c.drawText(label.uppercase(Locale.getDefault()), box.left + 16f, y + 22f, labelP)
            var vy = y + 22f
            vLines.forEach { ln -> if (ln.isNotEmpty()) c.drawText(ln, box.left + labelW + 16f, vy, valueP); vy += 16f }
            y += rowH
            rowIndex++
        }
        pdf.finishPage(page)
    }
}
