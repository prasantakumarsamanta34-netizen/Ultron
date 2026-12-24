package com.ultron.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.widget.EditText
import android.net.Uri
import android.os.SystemClock
import android.text.Editable
import android.text.style.ForegroundColorSpan
import android.view.View
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin

/** Jellyfish / deep-ocean palette used only by the Coding workspace and its Home progress card. */
object Ocean {
    val NAVY = Color.parseColor("#050B1F")
    val MIDNIGHT = Color.parseColor("#0A1633")
    val DEEP = Color.parseColor("#0D1F44")
    val CYAN = Color.parseColor("#4CE0F5")
    val BLUE = Color.parseColor("#4D7CFF")
    val VIOLET = Color.parseColor("#9B6CFF")
    val TEXT = Color.parseColor("#E6F3FF")
    val MUTED = Color.parseColor("#8FB3D9")
    val DANGER = Color.parseColor("#FF8A9B")
}

/** Writes the project as a ZIP. Entry names are the project's relative paths, so links between files keep working. */
object CodingZip {
    fun write(out: OutputStream, files: Map<String, String>) {
        ZipOutputStream(out).use { zip ->
            for ((path, content) in files) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}

/** Serves project files to the in-app preview WebView from a virtual https origin (no file access needed). */
object CodingPreview {
    const val HOST = "ultron-preview.invalid"
    const val ORIGIN = "https://$HOST/"

    fun entryFile(files: Map<String, String>): String? =
        if (files.containsKey("index.html")) "index.html" else files.keys.firstOrNull { it.endsWith(".html", true) }

    fun mime(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js" -> "text/javascript"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        else -> "text/plain"
    }

    /**
     * Makes "Export PDF / Print / Download" buttons work inside the Android WebView:
     *  - window.print() opens the system print sheet (choose "Save as PDF")
     *  - blob:/data: downloads (jsPDF.save, html2pdf, FileSaver, <a download>) are handed to the app and saved to Downloads
     * Injected only into the in-app preview; exported ZIP files are never modified.
     */
    private const val BRIDGE_JS = "(function(){if(window.__ultronPatched)return;window.__ultronPatched=true;" +
        "function ok(u){return typeof u==='string'&&(u.indexOf('blob:')===0||u.indexOf('data:')===0);}" +
        "window.__ultronSave=function(url,name){fetch(url).then(function(r){return r.blob();}).then(function(b){" +
        "var fr=new FileReader();fr.onload=function(){try{UltronAndroid.saveFile(String(fr.result),name||'download',b.type||'');}catch(e){}};" +
        "fr.readAsDataURL(b);}).catch(function(e){try{UltronAndroid.toast('Download fail: '+e);}catch(x){}});};" +
        "window.print=function(){try{UltronAndroid.printPage(document.title||'Document');}catch(e){}};" +
        "var oc=HTMLAnchorElement.prototype.click;" +
        "HTMLAnchorElement.prototype.click=function(){if(this.hasAttribute('download')&&ok(this.href)){window.__ultronSave(this.href,this.getAttribute('download'));return;}return oc.apply(this,arguments);};" +
        "var od=HTMLAnchorElement.prototype.dispatchEvent;" +
        "HTMLAnchorElement.prototype.dispatchEvent=function(ev){if(ev&&ev.type==='click'&&this.hasAttribute('download')&&ok(this.href)){window.__ultronSave(this.href,this.getAttribute('download'));return true;}return od.apply(this,arguments);};" +
        "document.addEventListener('click',function(e){var a=e.target&&e.target.closest?e.target.closest('a[download]'):null;" +
        "if(a&&ok(a.href)){e.preventDefault();window.__ultronSave(a.href,a.getAttribute('download'));}},true);" +
        "})();"

    private fun injectBridge(html: String): String {
        val tag = "<script>" + BRIDGE_JS + "</script>"
        val m = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(html)
        if (m != null) {
            val at = m.range.last + 1
            return html.substring(0, at) + tag + html.substring(at)
        }
        val doctype = Regex("^\\s*<!doctype[^>]*>", RegexOption.IGNORE_CASE).find(html)
        if (doctype != null) {
            val at = doctype.range.last + 1
            return html.substring(0, at) + tag + html.substring(at)
        }
        return tag + html
    }

    /** Returns null for URLs that are not ours (the WebView then handles them normally). */
    fun serve(files: Map<String, String>, uri: Uri): WebResourceResponse? {
        if (uri.host != HOST) return null
        var path = (uri.path ?: "").trimStart('/')
        if (path.isEmpty()) path = entryFile(files) ?: ""
        val content = files[path]
        return if (content == null) {
            WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        } else {
            val type = mime(path)
            val body = if (type == "text/html") injectBridge(content) else content
            WebResourceResponse(type, "UTF-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(body.toByteArray(Charsets.UTF_8)))
        }
    }
}

/** Lightweight single-pass syntax highlighter (no dependency). Skipped for very large files to keep typing smooth. */
object CodeHighlighter {
    private const val MAX_CHARS = 80_000

    private class HlSpan(color: Int) : ForegroundColorSpan(color)

    private val cComment = Color.parseColor("#6A9955")
    private val cString = Color.parseColor("#CE9178")
    private val cKeyword = Color.parseColor("#C586C0")
    private val cNumber = Color.parseColor("#B5CEA8")
    private val cTag = Color.parseColor("#569CD6")
    private val cProp = Color.parseColor("#9CDCFE")

    private val html = Regex("(<!--[\\s\\S]*?-->)|(\"[^\"\\n]*\"|'[^'\\n]*')|(</?[A-Za-z][\\w-]*|/?>)|(\\b[A-Za-z-]+(?==))")
    private val css = Regex("(/\\*[\\s\\S]*?\\*/)|(\"[^\"\\n]*\"|'[^'\\n]*')|(#[0-9a-fA-F]{3,8}\\b|\\b\\d+(?:\\.\\d+)?(?:px|em|rem|%|vh|vw|s|ms|deg)?\\b)|(@[a-z-]+)|([a-z-]+(?=\\s*:))")
    private val js = Regex(
        "(//[^\\n]*|/\\*[\\s\\S]*?\\*/)|(\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|`(?:\\\\.|[^`\\\\])*`)|" +
            "(\\b(?:const|let|var|function|return|if|else|for|while|do|class|extends|new|this|true|false|null|undefined|async|await|import|export|switch|case|break|continue|default|try|catch|finally|throw|of|in|typeof|instanceof)\\b)|(\\b\\d+(?:\\.\\d+)?\\b)"
    )

    fun apply(e: Editable, fileName: String) {
        for (s in e.getSpans(0, e.length, HlSpan::class.java)) e.removeSpan(s)
        if (e.length > MAX_CHARS) return
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val text = e.toString()
        when (ext) {
            "html", "htm", "svg" -> {
                for (m in html.findAll(text)) paint(e, m, intArrayOf(0, cComment, cString, cTag, cProp))
            }
            "css" -> for (m in css.findAll(text)) paint(e, m, intArrayOf(0, cComment, cString, cNumber, cKeyword, cProp))
            "js", "json" -> for (m in js.findAll(text)) paint(e, m, intArrayOf(0, cComment, cString, cKeyword, cNumber))
        }
    }

    private fun paint(e: Editable, m: MatchResult, colors: IntArray) {
        for (g in 1 until colors.size) {
            val r = m.groups[g]?.range ?: continue
            e.setSpan(HlSpan(colors[g]), r.first, r.last + 1, Editable.SPAN_EXCLUSIVE_EXCLUSIVE)
            return
        }
    }
}

/** Small animated jellyfish (soft glow, pulsing bell, waving tentacles). Draws only while visible. */
class JellyfishView(context: Context) : View(context) {
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bell = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tent = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    private val oval = RectF()
    /** Faster, brighter pulse while Ultron is working. */
    var busy: Boolean = false

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = SystemClock.uptimeMillis() / 1000f
        val speed = if (busy) 3.2f else 1.6f
        val pulse = 0.5f + 0.5f * sin(t * speed)
        val bob = sin(t * speed * 0.5f) * h * 0.03f
        val cx = w / 2f
        val bw = w * (0.30f + 0.04f * pulse)
        val bh = h * (0.30f - 0.05f * pulse)
        val top = h * 0.14f + bob

        glow.shader = RadialGradient(cx, top + bh, w * 0.55f, intArrayOf(Color.argb(if (busy) 120 else 70, 76, 224, 245), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, top + bh, w * 0.55f, glow)

        bell.shader = LinearGradient(0f, top, 0f, top + bh * 1.4f, intArrayOf(Color.argb(235, 76, 224, 245), Color.argb(215, 155, 108, 255)), null, Shader.TileMode.CLAMP)
        oval.set(cx - bw, top, cx + bw, top + bh * 2f)
        canvas.drawArc(oval, 180f, 180f, true, bell)
        rim.strokeWidth = w * 0.025f
        rim.color = Color.argb(150, 230, 243, 255)
        canvas.drawArc(oval, 180f, 180f, false, rim)

        tent.strokeWidth = w * 0.035f
        val n = 5
        val y0 = top + bh
        val len = h * 0.46f
        for (i in 0 until n) {
            val x0 = cx - bw * 0.78f + i * (bw * 1.56f / (n - 1))
            path.reset()
            path.moveTo(x0, y0)
            for (s in 1..8) {
                val f = s / 8f
                val x = x0 + sin(t * speed * 1.4f + i * 0.9f + f * 2f * PI.toFloat()) * w * 0.05f * f
                path.lineTo(x, y0 + len * f + bob)
            }
            tent.color = Color.argb(if (i % 2 == 0) 170 else 120, 140, 190, 255)
            canvas.drawPath(path, tent)
        }
        postInvalidateOnAnimation()
    }
}

/** Indeterminate thin bar (no fake percentages): a soft light segment drifting across while work is running. */
class ShimmerBar(context: Context) : View(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 143, 179, 217) }
    private val seg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    var running: Boolean = false
        set(v) { field = v; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        r.set(0f, 0f, w, h)
        canvas.drawRoundRect(r, h / 2f, h / 2f, track)
        if (!running) return
        val period = 1600L
        val f = (SystemClock.uptimeMillis() % period) / period.toFloat()
        val segW = w * 0.35f
        val x = -segW + f * (w + segW)
        seg.shader = LinearGradient(x, 0f, x + segW, 0f, intArrayOf(Color.TRANSPARENT, Ocean.CYAN, Ocean.VIOLET, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        canvas.drawRoundRect(x, 0f, x + segW, h, h / 2f, h / 2f, seg)
        canvas.restore()
        postInvalidateOnAnimation()
    }
}


/** Hooks so voice commands can open / close the website preview that MainActivity shows. */
object PreviewHost {
    @Volatile var dialog: java.lang.ref.WeakReference<android.app.Dialog>? = null
    /** Set by MainActivity while it is alive; shows the index.html preview. */
    @Volatile var showPreview: (() -> Unit)? = null
    /** True when a preview should be shown as soon as Ultron is on screen again. */
    @Volatile var pending = false
    /** True while MainActivity is in the foreground (a preview can actually be seen). */
    @Volatile var foreground = false

    /** Closes the preview if one is showing. Returns true if there was one. */
    fun dismiss(): Boolean {
        val d = dialog?.get() ?: return false
        if (!d.isShowing) return false
        Handler(Looper.getMainLooper()).post { try { d.dismiss() } catch (_: Exception) { } }
        return true
    }
}

/**
 * Code editor field: line-number gutter, current-line highlight, VS Code dark colours.
 * Soft-wrapped lines show the number only on the first row of each logical line.
 */
class CodeEditText(context: Context) : EditText(context) {
    var onCursor: ((line: Int, col: Int) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val numActivePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gutterPaint = Paint()
    private val linePaint = Paint()
    private val dividerPaint = Paint()
    private var gutterPx = 0
    private var basePadRight = 0

    init {
        typeface = Typeface.MONOSPACE
        numPaint.typeface = Typeface.MONOSPACE
        numActivePaint.typeface = Typeface.MONOSPACE
        numPaint.textAlign = Paint.Align.RIGHT
        numActivePaint.textAlign = Paint.Align.RIGHT
        numPaint.color = Color.parseColor("#6E7681")
        numActivePaint.color = Color.parseColor("#C6C6C6")
        gutterPaint.color = Color.parseColor("#1E1E1E")
        linePaint.color = Color.parseColor("#14FFFFFF")
        dividerPaint.color = Color.parseColor("#22FFFFFF")
        background = null
        refreshGutter()
    }

    /** Re-measures the gutter (call after the text changed). Cheap when the digit count did not change. */
    fun refreshGutter() {
        val digits = maxOf(2, lineCountLogical().toString().length)
        numPaint.textSize = textSize * 0.92f
        numActivePaint.textSize = textSize * 0.92f
        val w = (numPaint.measureText("0") * digits + 22 * density).toInt()
        if (w != gutterPx || basePadRight == 0) {
            gutterPx = w
            if (basePadRight == 0) basePadRight = (12 * density).toInt()
            setPadding(gutterPx + (10 * density).toInt(), (8 * density).toInt(), basePadRight, (8 * density).toInt())
        }
    }

    private fun lineCountLogical(): Int {
        val t = text ?: return 1
        var n = 1
        for (i in 0 until t.length) if (t[i] == '\n') n++
        return n
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        val cb = onCursor ?: return
        val t = text ?: return
        val pos = selStart.coerceIn(0, t.length)
        var line = 1
        var last = -1
        for (i in 0 until pos) if (t[i] == '\n') { line++; last = i }
        cb(line, pos - last)
    }

    override fun onDraw(canvas: Canvas) {
        val l = layout
        val t = text
        if (l != null && t != null) {
            val top = scrollY
            val bottom = scrollY + height
            val sel = selectionStart.coerceIn(0, t.length)
            val curLine = l.getLineForOffset(sel)
            // current-line band
            canvas.drawRect(
                gutterPx.toFloat(), (l.getLineTop(curLine) + extendedPaddingTop).toFloat(),
                width.toFloat(), (l.getLineBottom(curLine) + extendedPaddingTop).toFloat(), linePaint
            )
            super.onDraw(canvas)
            // gutter
            canvas.drawRect(0f, top.toFloat(), gutterPx.toFloat(), bottom.toFloat(), gutterPaint)
            canvas.drawRect(gutterPx.toFloat() - 1f, top.toFloat(), gutterPx.toFloat(), bottom.toFloat(), dividerPaint)
            var curNumber = 0
            for (i in 0..curLine) { val st = l.getLineStart(i); if (i == 0 || t[st - 1] == '\n') curNumber++ }
            var number = 0
            val right = gutterPx - 10 * density
            for (i in 0 until l.lineCount) {
                val start = l.getLineStart(i)
                if (i == 0 || t[start - 1] == '\n') number++
                val y = l.getLineBaseline(i) + extendedPaddingTop
                if (y < top - 4 * density) continue
                if (l.getLineTop(i) + extendedPaddingTop > bottom) break
                if (i == 0 || t[start - 1] == '\n') {
                    canvas.drawText(number.toString(), right, y.toFloat(), if (number == curNumber) numActivePaint else numPaint)
                }
            }
        } else {
            super.onDraw(canvas)
        }
    }
}


/** VS Code "Dark+" inspired colours for the full-screen Coding editor. */
object CodeTheme {
    val BG = Color.parseColor("#1E1E1E")
    val TITLE = Color.parseColor("#2D2D30")
    val TAB_BAR = Color.parseColor("#252526")
    val TAB = Color.parseColor("#2D2D2D")
    val INPUT = Color.parseColor("#3C3C3C")
    val BORDER = Color.parseColor("#474747")
    val ACCENT = Color.parseColor("#007ACC")
    val BUSY = Color.parseColor("#CA5100")
    val ERROR = Color.parseColor("#A1260D")
    val BUTTON = Color.parseColor("#0E639C")
    val BUTTON2 = Color.parseColor("#3A3D41")
    val TEXT = Color.parseColor("#D4D4D4")
    val MUTED = Color.parseColor("#9DA5B4")
    val GREEN = Color.parseColor("#4EC994")

    fun extColor(path: String): Int = when (path.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> Color.parseColor("#E37933")
        "css" -> Color.parseColor("#519ABA")
        "js" -> Color.parseColor("#CBCB41")
        "json" -> Color.parseColor("#CBCB41")
        "svg" -> Color.parseColor("#FFB13B")
        "md" -> Color.parseColor("#519ABA")
        else -> Color.parseColor("#9DA5B4")
    }

    fun language(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "HTML"
        "css" -> "CSS"
        "js" -> "JavaScript"
        "json" -> "JSON"
        "svg" -> "SVG"
        "md" -> "Markdown"
        else -> "Plain Text"
    }
}

/** Tiny vector glyphs for the editor title bar (kind 0 = play triangle, 1 = vertical dots). */
class BarGlyphView(context: Context, private val kind: Int, tint: Int = Color.WHITE) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = tint }
    private val path = Path()
    var tint: Int
        get() = p.color
        set(v) { p.color = v; invalidate() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (kind == 0) {
            path.reset()
            path.moveTo(w * 0.28f, h * 0.18f)
            path.lineTo(w * 0.82f, h * 0.5f)
            path.lineTo(w * 0.28f, h * 0.82f)
            path.close()
            c.drawPath(path, p)
        } else {
            val r = w * 0.09f
            c.drawCircle(w / 2f, h * 0.22f, r, p)
            c.drawCircle(w / 2f, h * 0.5f, r, p)
            c.drawCircle(w / 2f, h * 0.78f, r, p)
        }
    }
}
