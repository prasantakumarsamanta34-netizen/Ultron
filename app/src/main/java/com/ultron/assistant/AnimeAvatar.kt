package com.ultron.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** All expressions the avatar can show. */
enum class Face {
    NEUTRAL, HAPPY, SAD, ANGRY, EXCITED, SURPRISED, CONFUSED, CURIOUS, SHY,
    EMPATHETIC, CARING, THINKING, LISTENING, SPEAKING, LAUGHING, CRYING, REASSURING
}

class EmotionGuess(val face: Face, val confidence: Float)

/**
 * Picks an expression from words (Hindi / Hinglish / English). It never assumes an emotion with certainty:
 * when the evidence is weak it returns null and the avatar stays neutral / curious / listening.
 */
object EmotionReader {
    private fun hits(t: String, vararg words: String): Int {
        var n = 0
        for (w in words) if (t.contains(w)) n++
        return n
    }

    /** What Ultron says -> how Ultron looks while saying it. */
    fun fromUltron(raw: String): EmotionGuess? {
        val t = raw.lowercase()
        if (t.isBlank()) return null
        val s = LinkedHashMap<Face, Float>()
        s[Face.LAUGHING] = 0.45f * hits(t, "haha", "hehe", "hihi", "lol", "lmao", "😂", "🤣")
        s[Face.HAPPY] = 0.3f * hits(t, "khush", "happy", "yay", "great", "wonderful", "badhiya", "mast", "awesome", "amazing", "nice", "😊", "😄", "🥰", "shukriya", "welcome")
        s[Face.EXCITED] = 0.4f * hits(t, "excited", "omg", "oh my god", "wow", "woohoo", "congrat", "badhai", "!!", "🎉")
        s[Face.SURPRISED] = 0.4f * hits(t, "whaat", "really?", "sach me", "sachi", "kya baat", "arre", "no way", "seriously", "😮", "😲")
        s[Face.SAD] = 0.35f * hits(t, " sad", "dukh", "udaas", "sorry", "maaf", "miss you", "yaad", "bura laga", "unfortunately", "😢", "😞", "💔")
        s[Face.CRYING] = 0.5f * hits(t, "sniff", "rona", "ro rahi", "aansu", "😭", "tears")
        s[Face.ANGRY] = 0.4f * hits(t, "naraaz", "naraz", "gussa", "ghussa", "uff", "hmph", "pout", "annoyed", "😠", "😤")
        s[Face.SHY] = 0.4f * hits(t, "sharm", "shy", "blush", "aww stop", "bas karo", "😳", "☺")
        s[Face.EMPATHETIC] = 0.35f * hits(t, "i understand", "samajh sakti", "samajhti", "main hoon na", "must be hard", "kitna mushkil", "tough", "hard time")
        s[Face.CARING] = 0.35f * hits(t, "khayal", "aaram", "rest", "paani", "khana", "have you eaten", "neend", "take care", "tabiyat", "sehat", "❤", "💕")
        s[Face.REASSURING] = 0.4f * hits(t, "don't worry", "dont worry", "chinta mat", "tension mat", "sab theek", "it will be fine", "it's okay", "its okay", "koi baat nahi", "relax", "you can do it", "tum kar loge")
        s[Face.THINKING] = 0.4f * hits(t, "hmm", "let me think", "sochne", "soch rahi", "let me check", "ek minute", "dekhti hoon", "let me see", "umm")
        s[Face.CONFUSED] = 0.4f * hits(t, "confused", "samajh nahi", "not sure", "pata nahi", "kya matlab", "didn't get", "what do you mean")
        s[Face.CURIOUS] = 0.3f * (if (t.contains("?")) 1 else 0) + 0.2f * hits(t, "kya", "kyun", "kaise", "tell me", "batao", "interesting")
        return best(s, 0.3f, 0.45f)
    }

    /** What the user says -> how Ultron reacts to it while listening. */
    fun fromUser(raw: String): EmotionGuess? {
        val t = raw.lowercase()
        if (t.isBlank()) return null
        val s = LinkedHashMap<Face, Float>()
        s[Face.EMPATHETIC] = 0.5f * hits(t, "sad", "udaas", "dukhi", "rona", "depress", "akela", "lonely", "bura lag", "hurt", "miss ", "gussa", "angry", "frustrat", "naraz")
        s[Face.CARING] = 0.5f * hits(t, "tired", "thak", "bimar", "bimaar", "sick", "dard", "pain", "neend", "sar dard", "fever", "bukhar")
        s[Face.REASSURING] = 0.5f * hits(t, "stress", "tension", "pareshan", "worried", "darr", "nervous", "exam", "how do i", "kaise karu", "kya karu", "help me")
        s[Face.HAPPY] = 0.4f * hits(t, "happy", "khush", "yay", "mast", "thank", "shukriya", "dhanyavad", "great")
        s[Face.EXCITED] = 0.5f * hits(t, "selected", "pass ho", "promotion", " won", "jeet", "congrat", "good news", "!!!")
        s[Face.SHY] = 0.5f * hits(t, "cute", "beautiful", "pretty", "sundar", "pyari", "love you", "you are the best")
        s[Face.LAUGHING] = 0.5f * hits(t, "haha", "lol", "joke", "funny", "hasi", "mazaak")
        s[Face.SURPRISED] = 0.5f * hits(t, "guess what", "believe nahi", "shocking", "omg", "wow", "achanak")
        s[Face.CURIOUS] = 0.25f * (if (t.trim().endsWith("?")) 1 else 0) + 0.15f * hits(t, "kya", "kyun", "what", "why", "how", "kaun")
        return best(s, 0.3f, 0.4f)
    }

    private fun best(s: Map<Face, Float>, curiousMin: Float, min: Float): EmotionGuess? {
        var bf: Face? = null
        var bv = 0f
        for ((f, v) in s) if (v > bv) { bv = v; bf = f }
        val face = bf ?: return null
        val need = if (face == Face.CURIOUS) curiousMin else min
        return if (bv >= need) EmotionGuess(face, bv.coerceAtMost(1f)) else null
    }
}

/**
 * Animated anime girl avatar.
 *  - The art is a real illustration: the base picture is mesh-warped (head turn/tilt, breathing, hair sway, eyebrows)
 *    while eyes and mouth are separate layers (blink, happy-arc eyes, gaze, tears, procedural open mouth for lip-sync).
 *  - Expression comes from the voice state + words (EmotionReader). Weak evidence => neutral/curious.
 *  - Long-press the avatar to preview every expression one by one.
 */
class AnimeAvatarView(context: Context) : View(context) {

    /**
     * Selecting a theme swaps in that theme's own outfit artwork (res/drawable-nodpi/avatar_outfit_NN.webp|png)
     * when present. Missing/invalid files fall back to the shared base + tinted wardrobe overlay.
     */
    var theme: UltronTheme = UltronThemes.Aurora
        set(value) {
            field = value
            applyOutfitFor(value)
        }

    // ---------------------------------------------------------------- art
    private var base: Bitmap?
    private val defaultBase: Bitmap?
    private var outfitBase: Bitmap? = null
    private var outfitKey: String? = null
    private val eyeL: Bitmap?
    private val eyeR: Bitmap?
    private val mouthArt: Bitmap?
    // Theme layers (generated by tools/gen_theme_layers.py from avatar_base):
    //   avatar_base_clean = base art with the blue neon removed, avatar_garment = jacket shading map (alpha = jacket area),
    //   avatar_neon_a / avatar_neon_b = neon strips, headphone & rim-light (alpha = intensity, rgb = white-hot core).
    private var cleanBase: Bitmap? = null
    private var garment: Bitmap? = null
    private var neonA: Bitmap? = null
    private var neonB: Bitmap? = null
    private var themedReady = false
    val usable: Boolean

    private fun load(name: String): Bitmap? {
        val id = resources.getIdentifier(name, "drawable", context.packageName)
        if (id == 0) return null
        return try {
            BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply { inScaled = false })
        } catch (_: Throwable) {
            null
        }
    }

    init {
        defaultBase = load("avatar_base")
        base = defaultBase
        eyeL = load("avatar_eye_l")
        eyeR = load("avatar_eye_r")
        mouthArt = load("avatar_mouth")
        usable = base != null && eyeL != null && eyeR != null && mouthArt != null
        loadThemeLayers()
    }

    private fun loadThemeLayers() {
        val ref = defaultBase ?: return
        val a = load("avatar_base_clean"); val g = load("avatar_garment")
        val na = load("avatar_neon_a"); val nb = load("avatar_neon_b")
        val all = listOf(a, g, na, nb)
        if (all.any { it == null || it.width != ref.width || it.height != ref.height }) {
            all.forEach { it?.recycle() }
            return
        }
        cleanBase = a; garment = g; neonA = na; neonB = nb
        themedReady = true
    }

    /**
     * Outfit art must match the base canvas exactly (same size, same pose and alignment) so the eye, mouth
     * and mesh-warp anchors below stay valid. Anything else is rejected and the default art is used.
     */
    private fun applyOutfitFor(t: UltronTheme) {
        val key = UltronThemes.outfitResName(t)
        if (key == outfitKey) return
        outfitKey = key
        val old = outfitBase
        val ref = defaultBase
        var next: Bitmap? = if (key != null) load(key) else null
        if (next != null && (ref == null || next.width != ref.width || next.height != ref.height)) {
            android.util.Log.w("UltronAvatar", "$key ignored: size ${next.width}x${next.height} != base")
            next.recycle(); next = null
        }
        outfitBase = next
        base = next ?: defaultBase
        if (old != null && old !== next && old !== defaultBase) old.recycle()
        postInvalidateOnAnimation()
    }

    private val bw = base?.width?.toFloat() ?: 810f
    private val bh = base?.height?.toFloat() ?: 768f

    // layer anchors in art pixels
    private val elx = 392f; private val ely = 298f; private val elh = 65f; private val elAng = 20f
    private val erx = 518f; private val ery = 341f; private val erh = 63f; private val erAng = 10f
    private val mox = 421f; private val moy = 418f; private val moh = 68f; private val moAng = 16f
    private val pivotX = 410f; private val pivotY = 560f

    private val lashColor = Color.rgb(52, 24, 58)

    // ---------------------------------------------------------------- mesh
    private val cols = 26
    private val rows = 24
    private val gridX = FloatArray((cols + 1) * (rows + 1))
    private val gridY = FloatArray((cols + 1) * (rows + 1))
    private val verts = FloatArray((cols + 1) * (rows + 1) * 2)

    init {
        var i = 0
        for (r in 0..rows) for (c in 0..cols) {
            gridX[i] = bw * c / cols
            gridY[i] = bh * r / rows
            i++
        }
    }

    // ---------------------------------------------------------------- paints
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val path2 = Path()
    private val rect = RectF()

    // ---------------------------------------------------------------- state
    private var voice = VoiceState.IDLE
    private var userFace: Face? = null
    private var userUntil = 0L
    private var userConf = 0f
    private var ultronFace: Face? = null
    private var ultronUntil = 0L
    private var previewFace: Face? = null
    private var previewUntil = 0L
    private var previewIndex = -1
    private var curFace = Face.NEUTRAL
    private var released = false

    init {
        // long-press = preview the next expression (handy to see all 17)
        isLongClickable = true
        setOnLongClickListener {
            val all = Face.values()
            previewIndex = (previewIndex + 1) % all.size
            previewFace = all[previewIndex]
            previewUntil = SystemClock.uptimeMillis() + 3500L
            true
        }
    }

    // pose vector indices
    private val BROW_L = 0; private val BROW_R = 1; private val INNER = 2; private val OPEN = 3; private val ARC = 4
    private val TILT = 5; private val GX = 6; private val GY = 7; private val MOPEN = 8; private val MWIDE = 9
    private val MCURVE = 10; private val BLUSH = 11; private val TEARS = 12; private val HTILT = 13; private val HDOWN = 14
    private val FLUSH = 15
    private val cur = FloatArray(16).also { System.arraycopy(poseFor(Face.NEUTRAL), 0, it, 0, 16) }

    private val fx = FloatArray(6) // 0 sparkle 1 hearts 2 question 3 dots 4 vein 5 sweat
    private var t = 0f
    private var last = 0L
    private var running = false
    private var lvlSmooth = 0f
    private var nextBlink = 1.6f
    private var blinkT = -1f
    private var blinkSlow = false
    private var blinkF = 1f
    private var headRot = 0f
    private var headTx = 0f
    private var headTy = 0f

    // ---------------------------------------------------------------- public api
    fun setVoiceState(s: VoiceState) { voice = s }

    fun onUserText(text: String) {
        val g = EmotionReader.fromUser(text)
        if (g != null) {
            userFace = g.face; userConf = g.confidence
            userUntil = SystemClock.uptimeMillis() + 7000L
        }
    }

    fun onUltronText(text: String) {
        val g = EmotionReader.fromUltron(text)
        if (g != null) {
            ultronFace = g.face
            ultronUntil = SystemClock.uptimeMillis() + 6500L
        }
    }

    fun pause() { running = false }

    fun resume() {
        running = true
        last = 0L
        postInvalidateOnAnimation()
    }

    fun release() {
        running = false
        released = true
        defaultBase?.recycle(); outfitBase?.recycle(); eyeL?.recycle(); eyeR?.recycle(); mouthArt?.recycle()
        cleanBase?.recycle(); garment?.recycle(); neonA?.recycle(); neonB?.recycle()
        cleanBase = null; garment = null; neonA = null; neonB = null; themedReady = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        resume()
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    // ---------------------------------------------------------------- expression logic
    private fun resolveFace(): Face {
        val now = SystemClock.uptimeMillis()
        if (previewFace != null && now < previewUntil) return previewFace!!
        val user = if (now < userUntil) userFace else null
        val ultron = if (now < ultronUntil) ultronFace else null
        return when (voice) {
            VoiceState.SPEAKING -> ultron ?: Face.SPEAKING
            VoiceState.THINKING -> Face.THINKING
            VoiceState.LISTENING -> user ?: Face.LISTENING
            VoiceState.IDLE -> user ?: Face.NEUTRAL
        }
    }

    /** browL, browR, inner, eyeOpen, arc, tilt, gazeX, gazeY, mouthOpen, mouthWide, mouthCurve, blush, tears, headTilt, headDown, flush */
    private fun poseFor(f: Face): FloatArray = when (f) {
        Face.NEUTRAL -> floatArrayOf(.05f, .05f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, .3f, .12f, 0f, 0f, 0f, 0f)
        Face.HAPPY -> floatArrayOf(.2f, .2f, 0f, .92f, 0f, 0f, 0f, 0f, .12f, 1.05f, .85f, .3f, 0f, 2.5f, 0f, 0f)
        Face.EXCITED -> floatArrayOf(.55f, .55f, 0f, 1.18f, 0f, 0f, 0f, -.1f, .5f, 1.15f, 1f, .35f, 0f, 0f, 0f, 0f)
        Face.LAUGHING -> floatArrayOf(.3f, .3f, 0f, 1f, 1f, 0f, 0f, 0f, .6f, 1.2f, 1f, .4f, 0f, -3f, 0f, 0f)
        Face.SAD -> floatArrayOf(.05f, .05f, .9f, .8f, 0f, 5f, 0f, .45f, .03f, .9f, -.75f, 0f, .15f, 3f, 4f, 0f)
        Face.CRYING -> floatArrayOf(0f, 0f, 1f, .6f, 0f, 6f, 0f, .5f, .18f, .95f, -.95f, .2f, 1f, 2f, 5f, 0f)
        Face.ANGRY -> floatArrayOf(-.3f, -.3f, -1f, .8f, 0f, -7f, 0f, 0f, .1f, .95f, -.65f, .2f, 0f, -2f, 1f, 1f)
        Face.SURPRISED -> floatArrayOf(1f, 1f, .1f, 1.3f, 0f, 0f, 0f, 0f, .85f, .75f, 0f, .1f, 0f, -2f, -1f, 0f)
        Face.CONFUSED -> floatArrayOf(.45f, -.35f, .3f, .95f, 0f, 3f, .5f, .1f, .08f, .8f, -.15f, 0f, 0f, 6f, 0f, 0f)
        Face.CURIOUS -> floatArrayOf(.15f, .75f, 0f, 1.1f, 0f, 0f, .35f, -.1f, .06f, .85f, .25f, .05f, 0f, -6f, 0f, 0f)
        Face.SHY -> floatArrayOf(.1f, .1f, .35f, .8f, 0f, 1f, -.55f, .65f, .03f, .85f, .5f, 1f, 0f, 5f, 3f, 0f)
        Face.EMPATHETIC -> floatArrayOf(.05f, .05f, .75f, .9f, 0f, 3f, 0f, .1f, .03f, .95f, .12f, .05f, .05f, 4f, 1f, 0f)
        Face.CARING -> floatArrayOf(.2f, .2f, .3f, .88f, 0f, 2f, 0f, .08f, .05f, 1f, .7f, .35f, 0f, 5f, 0f, 0f)
        Face.THINKING -> floatArrayOf(-.05f, .55f, 0f, .9f, 0f, 0f, .8f, -.65f, .03f, .8f, .05f, 0f, 0f, 5f, 0f, 0f)
        Face.LISTENING -> floatArrayOf(.25f, .25f, .05f, 1.08f, 0f, 0f, 0f, 0f, .02f, .95f, .35f, .1f, 0f, -3f, 0f, 0f)
        Face.SPEAKING -> floatArrayOf(.1f, .1f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, .4f, .12f, 0f, 0f, 0f, 0f)
        Face.REASSURING -> floatArrayOf(.15f, .15f, .35f, .86f, 0f, 2f, 0f, .05f, .05f, 1.05f, .7f, .22f, 0f, 3f, 0f, 0f)
    }

    private fun fxTargets(f: Face): FloatArray {
        val a = FloatArray(6)
        when (f) {
            Face.EXCITED, Face.LAUGHING -> a[0] = 1f
            Face.HAPPY -> a[0] = .45f
            Face.CARING -> a[1] = 1f
            Face.SHY -> a[1] = .55f
            Face.CURIOUS -> a[2] = .8f
            Face.CONFUSED -> { a[2] = 1f; a[5] = 1f }
            Face.THINKING -> a[3] = 1f
            Face.ANGRY -> a[4] = 1f
            else -> {}
        }
        return a
    }

    private fun sm(x: Float, a: Float, b: Float): Float {
        val u = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    private fun headWeight(y: Float): Float = sm(560f - y, 0f, 160f)

    // ---------------------------------------------------------------- frame update
    private fun update(dt: Float) {
        t += dt
        val face = resolveFace()
        curFace = face
        val tgt = poseFor(face)
        for (i in 0 until 16) {
            val k = if (i == MOPEN || i == MWIDE) 16f else 6.5f
            cur[i] += (tgt[i] - cur[i]) * (1f - exp(-k * dt))
        }
        val ft = fxTargets(face)
        for (i in 0 until 6) fx[i] += (ft[i] - fx[i]) * (1f - exp(-5f * dt))

        // lip-sync from the real loudness of Ultron's voice
        val client = UltronLiveClient.shared
        val lvl = client?.speechLevel() ?: 0f
        lvlSmooth += (lvl - lvlSmooth) * (1f - exp(-22f * dt))

        // blinking (random, sometimes a double blink; slow blink when reassuring/caring)
        if (blinkT < 0f && t >= nextBlink) {
            blinkT = 0f
            blinkSlow = face == Face.REASSURING || face == Face.CARING
        }
        if (blinkT >= 0f) {
            blinkT += dt
            val dur = if (blinkSlow) 0.46f else 0.2f
            val p = blinkT / dur
            if (p >= 1f) {
                blinkT = -1f
                blinkF = 1f
                nextBlink = t + if (Math.random() < 0.2) 0.22f else 2.2f + (Math.random() * 3.6).toFloat()
            } else {
                blinkF = 1f - sin(PI.toFloat() * p)
            }
        } else blinkF = 1f

        // head motion
        var rot = cur[HTILT] + 1.4f * sin(t * 0.55f) + 0.8f * sin(t * 0.93f + 1f)
        var tx = 2.5f * sin(t * 0.4f)
        var ty = 1.8f * sin(t * 1.5f) + cur[HDOWN] * 1.2f
        when (face) {
            Face.EXCITED, Face.LAUGHING -> { ty -= abs(sin(t * 9f)) * 5f; rot += 2f * sin(t * 4.5f) }
            Face.LISTENING, Face.REASSURING -> rot += 1.6f * sin(t * 2.1f)
            Face.CRYING -> tx += 0.9f * sin(t * 38f)
            Face.SPEAKING -> rot += 1.2f * sin(t * 3.1f) * (0.4f + lvlSmooth)
            else -> {}
        }
        if (voice == VoiceState.SPEAKING && face != Face.SPEAKING) rot += 0.9f * sin(t * 3.1f) * (0.4f + lvlSmooth)
        headRot = rot; headTx = tx; headTy = ty
    }

    private fun mouthOpenNow(): Float {
        var mo = cur[MOPEN]
        val speaking = voice == VoiceState.SPEAKING
        if (speaking) {
            val hasLevel = UltronLiveClient.shared != null
            val drive = if (hasLevel) (lvlSmooth * 1.9f).coerceIn(0f, 1f) else (0.35f + 0.3f * sin(t * 12f))
            val vowel = 0.62f + 0.38f * (0.5f + 0.5f * sin(t * 21f))
            mo = max(mo, drive * vowel)
        }
        if (curFace == Face.LAUGHING) mo = max(mo, 0.25f + 0.55f * abs(sin(t * 8f)))
        if (curFace == Face.CRYING) mo += 0.06f * (0.5f + 0.5f * sin(t * 14f))
        return mo.coerceIn(0f, 1f)
    }

    // ---------------------------------------------------------------- drawing
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = base ?: return
        if (released || b.isRecycled) return
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0.001f, 0.05f)
        last = now
        update(dt)

        val sc = min(width / bw, height / bh)
        val ox = (width - bw * sc) / 2f
        val oy = (height - bh * sc) / 2f
        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(sc, sc)

        buildMesh()
        // Theme look: neon-free base art + theme-coloured jacket + theme-coloured neon (strips, headphone, rim light).
        // A dedicated avatar_outfit_NN image (if present) already contains its own clothes and wins.
        val clean = cleanBase
        if (outfitBase == null && themedReady && clean != null && !clean.isRecycled) {
            canvas.drawBitmapMesh(clean, cols, rows, verts, 0, null, 0, bmpPaint)
            drawThemeLayers(canvas)
        } else {
            canvas.drawBitmapMesh(b, cols, rows, verts, 0, null, 0, bmpPaint)
        }

        drawBlush(canvas)
        withHead(canvas, ely) { drawEye(canvas, eyeL!!, elx, ely, elh, elAng, true) }
        withHead(canvas, ery) { drawEye(canvas, eyeR!!, erx, ery, erh, erAng, false) }
        withHead(canvas, moy) { drawMouth(canvas) }
        withHead(canvas, 330f) { drawTears(canvas) }
        drawFx(canvas)
        canvas.restore()

        if (running) postInvalidateOnAnimation()
    }


    // ---------------------------------------------------------------- theme layers
    private val layerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val hsvTmp = FloatArray(3)
    private var layerKey = 0
    private var layerKeyValid = false
    private var garmentFilter: ColorMatrixColorFilter? = null
    private var neonAFilter: ColorMatrixColorFilter? = null
    private var neonBFilter: ColorMatrixColorFilter? = null

    private fun lumOf(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    private fun fromHsv(h: Float, s: Float, v: Float): Int =
        Color.HSVToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))

    private fun lerpF(a: Float, b: Float, f: Float) = a + (b - a) * f

    /** out.rgb = lo + (hi - lo) * gray   (gray = red channel of the layer, alpha is left untouched). */
    private fun grayToColor(lo: Int, hi: Int): ColorMatrixColorFilter {
        fun row(a: Int, b: Int) = floatArrayOf((b - a) / 255f, 0f, 0f, 0f, a.toFloat())
        val r = row(Color.red(lo), Color.red(hi))
        val g = row(Color.green(lo), Color.green(hi))
        val b = row(Color.blue(lo), Color.blue(hi))
        return ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            r[0], r[1], r[2], r[3], r[4],
            g[0], g[1], g[2], g[3], g[4],
            b[0], b[1], b[2], b[3], b[4],
            0f, 0f, 0f, 1f, 0f
        )))
    }

    /** Neon colour: the theme colour at full brightness; the white-hot core of each strip is mixed back in. */
    private fun neonFilter(c: Int): ColorMatrixColorFilter {
        Color.colorToHSV(c, hsvTmp)
        val col = fromHsv(hsvTmp[0], max(hsvTmp[1], 0.55f), 1f)
        fun hot(x: Int) = x + ((255 - x) * 0.85f).toInt()
        return grayToColor(col, Color.rgb(hot(Color.red(col)), hot(Color.green(col)), hot(Color.blue(col))))
    }

    /**
     * Rebuilds the three colour filters from the (possibly mid-transition) theme. Everything is derived from the
     * theme palette, so every present and future theme gets a matching jacket + neon automatically:
     *  - jacket hue = accentSoft (falls back to accent); dark backgrounds get a lighter jacket so the silhouette
     *    separates from the background, light backgrounds get a deeper "ink" jacket.
     *  - neon A (strips, headphone, rim light) = accent, neon B (violet highlights) = accent3.
     */
    private fun updateLayerFilters() {
        val t = theme
        var key = t.bgTop
        key = key * 31 + t.bgBottom; key = key * 31 + t.accent; key = key * 31 + t.accent3; key = key * 31 + t.accentSoft
        if (layerKeyValid && key == layerKey) return
        layerKey = key; layerKeyValid = true

        val bgLum = (lumOf(t.bgTop) + lumOf(t.bgBottom)) / 2f
        val dark = 1f - sm(bgLum, 0.14f, 0.26f)           // 1 = dark theme, 0 = light/mid theme (continuous -> smooth transitions)
        Color.colorToHSV(t.accentSoft, hsvTmp)
        if (hsvTmp[1] < 0.2f) Color.colorToHSV(t.accent, hsvTmp)
        val h = hsvTmp[0]
        val s = hsvTmp[1].coerceIn(0.45f, 0.9f)
        val shadow = fromHsv(h, s, lerpF(0.07f, 0.10f, dark))
        val light = fromHsv(h, s * lerpF(0.80f, 0.75f, dark), lerpF(0.62f, 0.88f, dark))
        garmentFilter = grayToColor(shadow, light)
        neonAFilter = neonFilter(t.accent)
        neonBFilter = neonFilter(t.accent3)
    }

    private fun drawThemeLayers(c: Canvas) {
        val g = garment; val a = neonA; val b = neonB
        if (g == null || a == null || b == null || g.isRecycled || a.isRecycled || b.isRecycled) return
        updateLayerFilters()
        layerPaint.colorFilter = garmentFilter
        c.drawBitmapMesh(g, cols, rows, verts, 0, null, 0, layerPaint)
        layerPaint.colorFilter = neonAFilter
        c.drawBitmapMesh(a, cols, rows, verts, 0, null, 0, layerPaint)
        layerPaint.colorFilter = neonBFilter
        c.drawBitmapMesh(b, cols, rows, verts, 0, null, 0, layerPaint)
        layerPaint.colorFilter = null
    }

    private fun withHead(c: Canvas, y: Float, block: () -> Unit) {
        val w = headWeight(y)
        c.save()
        c.translate(headTx * w, headTy * w)
        c.rotate(headRot * w, pivotX, pivotY)
        block()
        c.restore()
    }

    private fun buildMesh() {
        val breath = sin(t * 1.7f)
        val n = gridX.size
        val rad = (PI / 180.0).toFloat()
        for (i in 0 until n) {
            val x = gridX[i]
            val y = gridY[i]
            val w = headWeight(y)
            var px = x
            var py = y
            if (w > 0f) {
                val a = headRot * w * rad
                val dx = x - pivotX
                val dy = y - pivotY
                px = pivotX + dx * cos(a) - dy * sin(a) + headTx * w
                py = pivotY + dx * sin(a) + dy * cos(a) + headTy * w
            }
            // hair sway (outer hair, below the crown)
            val side = ((abs(x - 410f) - 130f) / 260f).coerceIn(0f, 1f)
            val low = ((y - 230f) / 200f).coerceIn(0f, 1f)
            px += 3.2f * sin(t * 1.05f + y * 0.012f) * side * low
            // breathing: shoulders / body lift a little
            if (y > 470f) py += breath * 3.2f * ((y - 470f) / (bh - 470f))
            // eyebrows (warp of the art around each brow)
            py += browShift(x, y, 410f, 265f, cur[BROW_L], cur[INNER], 1f)
            py += browShift(x, y, 535f, 303f, cur[BROW_R], cur[INNER], -1f)
            verts[i * 2] = px
            verts[i * 2 + 1] = py
        }
    }

    private fun browShift(x: Float, y: Float, cx: Float, cy: Float, raise: Float, inner: Float, innerSide: Float): Float {
        val dx = x - cx
        val dy = y - cy
        val g = exp(-(dx * dx + dy * dy * 1.6f) / (2f * 26f * 26f))
        if (g < 0.01f) return 0f
        val sideCoord = (dx / 40f).coerceIn(-1f, 1f) * innerSide
        return -(raise * 9f + inner * 8f * sideCoord) * g
    }

    private fun drawBlush(c: Canvas) {
        val b = cur[BLUSH]
        if (b < 0.02f) return
        val flush = cur[FLUSH]
        val r = 200 + (55 * flush).toInt()
        val g = 110 - (60 * flush).toInt()
        val bl = 140 - (70 * flush).toInt()
        withHead(c, 380f) {
            for (k in 0..1) {
                val cx = if (k == 0) 345f else 500f
                val cy = if (k == 0) 372f else 392f
                val rr = 54f
                fill.shader = RadialGradient(cx, cy, rr, Color.argb((120 * b).toInt().coerceIn(0, 255), r, g, bl), Color.argb(0, r, g, bl), Shader.TileMode.CLAMP)
                c.save()
                c.scale(1f, 0.55f, cx, cy)
                c.drawCircle(cx, cy, rr, fill)
                c.restore()
            }
            fill.shader = null
        }
    }

    private fun drawEye(c: Canvas, bmp: Bitmap, cx: Float, cy: Float, half: Float, ang: Float, left: Boolean) {
        val open = (cur[OPEN] * blinkF).coerceIn(0.03f, 1.4f)
        val arc = cur[ARC]
        val patchA = 1f - sm(arc, 0.35f, 0.75f)
        if (patchA > 0.01f) {
            c.save()
            c.translate(cur[GX] * 4f, cur[GY] * 3f)
            c.rotate(if (left) -cur[TILT] else cur[TILT], cx, cy)
            val sx = if (open > 1f) 1f + (open - 1f) * 0.9f else 1f
            c.scale(sx, open, cx, cy + half * 0.18f)
            bmpPaint.alpha = (255 * patchA).toInt().coerceIn(0, 255)
            c.drawBitmap(bmp, cx - half, cy - half, bmpPaint)
            bmpPaint.alpha = 255
            c.restore()
        }
        // closed eye (blink / sleepy): dark lash line
        val closed = (1f - sm(open, 0.1f, 0.45f)) * patchA
        if (closed > 0.02f) {
            c.save()
            c.rotate(ang, cx, cy)
            stroke.color = lashColor
            stroke.alpha = (255 * closed).toInt().coerceIn(0, 255)
            stroke.strokeWidth = 3.6f
            path.reset()
            path.moveTo(cx - 36f, cy + 1f)
            path.quadTo(cx, cy + 12f, cx + 36f, cy + 1f)
            c.drawPath(path, stroke)
            c.restore()
        }
        // happy "^ ^" eyes
        val arcA = sm(arc, 0.35f, 0.75f)
        if (arcA > 0.02f) {
            c.save()
            c.rotate(ang, cx, cy)
            stroke.color = lashColor
            stroke.alpha = (255 * arcA).toInt().coerceIn(0, 255)
            stroke.strokeWidth = 4.6f
            path.reset()
            path.moveTo(cx - 34f, cy + 9f)
            path.quadTo(cx, cy - 16f, cx + 34f, cy + 9f)
            c.drawPath(path, stroke)
            c.restore()
        }
        // glossy, wet eyes when sad / crying
        val wet = cur[TEARS]
        if (wet > 0.05f && patchA > 0.3f && open > 0.4f) {
            fill.color = Color.WHITE
            fill.alpha = (200 * wet.coerceAtMost(1f)).toInt()
            rect.set(cx - 12f, cy - 9f, cx - 2f, cy - 2f)
            c.drawOval(rect, fill)
            rect.set(cx + 6f, cy + 3f, cx + 11f, cy + 7f)
            c.drawOval(rect, fill)
            fill.alpha = 255
        }
    }

    // ---- photo-real lip-sync -------------------------------------------------------------------
    // The real lip picture is mesh-warped: the upper lip stays, the lower lip slides down (most in the middle,
    // nothing at the corners) and the opening is filled with a soft mouth interior. No flat vector shapes any more,
    // so the lips never look "cut" or pasted on.
    private val mCols = 68
    private val mRows = 136
    private val mVerts = FloatArray((mCols + 1) * (mRows + 1) * 2)
    private val seamXs = floatArrayOf(28f, 36f, 44f, 52f, 60f, 68f, 76f, 84f, 92f, 100f, 108f)
    private val seamYs = floatArrayOf(52f, 56f, 61f, 65f, 70f, 73f, 75f, 75f, 76f, 78f, 77f)
    private val colSeam = FloatArray(mCols + 1)
    private val colLens = FloatArray(mCols + 1)
    private val mouthShade = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        for (cc in 0..mCols) {
            val x = 136f * cc / mCols
            colSeam[cc] = seamAt(x)
            val d = abs(x - 68f) / 44f
            colLens[cc] = if (d >= 1f) 0f else Math.pow(cos(d * PI / 2.0), 1.3).toFloat()
        }
    }

    private fun seamAt(x: Float): Float {
        if (x <= seamXs[0]) return seamYs[0]
        for (i in 1 until seamXs.size) {
            if (x <= seamXs[i]) {
                val f = (x - seamXs[i - 1]) / (seamXs[i] - seamXs[i - 1])
                return seamYs[i - 1] + f * (seamYs[i] - seamYs[i - 1])
            }
        }
        return seamYs[seamYs.size - 1]
    }

    private fun drawMouth(c: Canvas) {
        val art = mouthArt ?: return
        val open = mouthOpenNow()
        val dCurve = cur[MCURVE] - 0.3f            // 0 = the drawn gentle smile
        val wide = cur[MWIDE] * (1f + 0.08f * sin(t * 13f) * open)
        val gap = open * 9f                         // lower-lip drop (art px) - kept small so speech looks natural
        val k = art.width / 136f

        c.save()
        c.translate(mox - moh, moy - moh)
        c.scale(2f * moh / art.width, 2f * moh / art.height)

        var i = 0
        for (r in 0..mRows) {
            val ty = 136f * r / mRows
            for (cc in 0..mCols) {
                val tx = 136f * cc / mCols
                val dx = tx - 68f
                val below = ((ty - colSeam[cc]) / 0.8f + 0.5f).coerceIn(0f, 1f)
                val corner = sm(abs(dx), 16f, 44f)
                val px = 68f + dx * wide
                val py = ty - dCurve * 12f * corner + gap * colLens[cc] * below
                mVerts[i++] = px * k
                mVerts[i++] = py * k
            }
        }
        c.drawBitmapMesh(art, mCols, mRows, mVerts, 0, null, 0, bmpPaint)

        if (gap > 0.8f) {
            // mouth interior between the two lips
            path.reset()
            var first = true
            for (cc in 0..mCols) {
                if (colLens[cc] < 0.02f) continue
                val dx = 136f * cc / mCols - 68f
                val x = (68f + dx * wide) * k
                val y = (colSeam[cc] - dCurve * 12f * sm(abs(dx), 16f, 44f) - 0.4f) * k
                if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
            }
            for (cc in mCols downTo 0) {
                if (colLens[cc] < 0.02f) continue
                val dx = 136f * cc / mCols - 68f
                val x = (68f + dx * wide) * k
                val y = (colSeam[cc] - dCurve * 12f * sm(abs(dx), 16f, 44f) + gap * colLens[cc] + 0.4f) * k
                path.lineTo(x, y)
            }
            path.close()
            fill.shader = null
            fill.color = Color.rgb(74, 10, 36)
            c.drawPath(path, fill)
            c.save()
            c.clipPath(path)
            val midY = (seamAt(68f) - dCurve * 12f * 0f) * k
            // soft shade at the top (under the upper lip / teeth)
            mouthShade.shader = android.graphics.LinearGradient(
                0f, midY - 4f * k, 0f, midY + gap * 0.55f * k,
                Color.argb(190, 40, 4, 20), Color.argb(0, 40, 4, 20), Shader.TileMode.CLAMP
            )
            c.drawRect(0f, midY - 6f * k, 136f * k, midY + gap * k + 8f * k, mouthShade)
            mouthShade.shader = null
            c.restore()
        }
        c.restore()
    }

    private fun drawTears(c: Canvas) {
        val a = cur[TEARS]
        if (a < 0.4f) return
        val k = ((a - 0.4f) / 0.6f).coerceIn(0f, 1f)
        for (e in 0..1) {
            val ex = if (e == 0) elx - 8f else erx + 14f
            val ey = if (e == 0) ely + 22f else ery + 26f
            val dir = if (e == 0) -1f else 1f
            for (i in 0..2) {
                val ph = ((t * 0.85f + i * 0.34f + e * 0.17f) % 1f)
                val x = ex + dir * ph * 12f
                val y = ey + ph * 72f
                val al = k * (1f - ph) * 0.9f
                fill.color = Color.argb((210 * al).toInt().coerceIn(0, 255), 205, 232, 255)
                c.drawOval(RectF(x - 3.4f, y - 5f, x + 3.4f, y + 5f), fill)
            }
            stroke.color = Color.argb((90 * k).toInt(), 205, 232, 255)
            stroke.strokeWidth = 3f
            c.drawLine(ex, ey, ex + dir * 10f, ey + 60f, stroke)
        }
    }

    // ---------------------------------------------------------------- effects around the head
    private fun drawFx(c: Canvas) {
        if (fx[0] > 0.03f) {
            for (i in 0..4) {
                val ang = i * 1.37f + t * 0.4f
                val px = 410f + cos(ang) * (300f + 18f * i)
                val py = 250f + sin(ang) * (190f + 10f * i) - 20f
                val tw = 0.5f + 0.5f * sin(t * 4f + i * 1.9f)
                star(c, px, py, 7f + 9f * tw, fx[0] * (0.35f + 0.65f * tw), theme.accent)
            }
        }
        if (fx[1] > 0.03f) {
            for (i in 0..2) {
                val ph = (t * 0.32f + i * 0.33f) % 1f
                val x = 620f + 22f * sin(ph * 6f + i)
                val y = 300f - ph * 190f
                heart(c, x, y, 13f + 4f * i, fx[1] * (1f - ph), theme.accent3)
            }
        }
        if (fx[2] > 0.03f) {
            val bob = 6f * sin(t * 2.2f)
            textPaint.textSize = 78f
            textPaint.color = Color.argb((235 * fx[2]).toInt().coerceIn(0, 255), Color.red(theme.accent), Color.green(theme.accent), Color.blue(theme.accent))
            c.drawText("?", 650f, 190f + bob, textPaint)
        }
        if (fx[3] > 0.03f) {
            for (i in 0..2) {
                val on = 0.35f + 0.65f * max(0f, sin(t * 3.2f - i * 0.9f))
                fill.color = Color.argb((230 * fx[3] * on).toInt().coerceIn(0, 255), Color.red(theme.accent2), Color.green(theme.accent2), Color.blue(theme.accent2))
                c.drawCircle(600f + i * 32f, 215f - i * 12f, 8f + i * 1.5f, fill)
            }
        }
        if (fx[4] > 0.03f) {
            val pulse = 1f + 0.12f * sin(t * 9f)
            stroke.color = Color.argb((235 * fx[4]).toInt().coerceIn(0, 255), 240, 60, 70)
            stroke.strokeWidth = 5f
            c.save()
            c.translate(610f, 200f)
            c.scale(pulse, pulse)
            for (q in 0..3) {
                c.save()
                c.rotate(q * 90f)
                path.reset()
                path.moveTo(7f, 7f)
                path.quadTo(7f, 22f, 22f, 22f)
                c.drawPath(path, stroke)
                c.restore()
            }
            c.restore()
        }
        if (fx[5] > 0.03f) {
            val y = 255f + 6f * sin(t * 1.6f)
            path.reset()
            path.moveTo(612f, y - 18f)
            path.quadTo(626f, y + 4f, 612f, y + 8f)
            path.quadTo(598f, y + 4f, 612f, y - 18f)
            fill.color = Color.argb((190 * fx[5]).toInt().coerceIn(0, 255), 160, 215, 255)
            c.drawPath(path, fill)
        }
    }

    private fun star(c: Canvas, x: Float, y: Float, r: Float, a: Float, color: Int) {
        path.reset()
        path.moveTo(x, y - r)
        path.quadTo(x + r * 0.12f, y - r * 0.12f, x + r, y)
        path.quadTo(x + r * 0.12f, y + r * 0.12f, x, y + r)
        path.quadTo(x - r * 0.12f, y + r * 0.12f, x - r, y)
        path.quadTo(x - r * 0.12f, y - r * 0.12f, x, y - r)
        fill.color = Color.argb((230 * a).toInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
        c.drawPath(path, fill)
    }

    private fun heart(c: Canvas, x: Float, y: Float, s: Float, a: Float, color: Int) {
        path.reset()
        path.moveTo(x, y + s * 0.9f)
        path.cubicTo(x - s * 1.6f, y - s * 0.2f, x - s * 0.7f, y - s * 1.3f, x, y - s * 0.4f)
        path.cubicTo(x + s * 0.7f, y - s * 1.3f, x + s * 1.6f, y - s * 0.2f, x, y + s * 0.9f)
        fill.color = Color.argb((235 * a).toInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
        c.drawPath(path, fill)
    }
}
