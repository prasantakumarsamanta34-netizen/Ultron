package com.ultron.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.max
import kotlin.math.min

/**
 * ------------------------------------------------------------------
 *  CHARACTER SLOT  -  replace the Ultron character WITHOUT touching UI code.
 * ------------------------------------------------------------------
 *  AutoCharacterProvider picks the first asset it finds (resource NAMES, no code changes):
 *    0. res/drawable/avatar_base + avatar_eye_l/_r + avatar_mouth -> animated emotional anime avatar (AnimeAvatarView)
 *    1. res/raw/ultron_lottie_idle.json (+ optional ultron_lottie_speaking.json)
 *         -> needs the Lottie library in app/build.gradle (see README_UI.md); skipped otherwise
 *    2. res/raw/anime1.mp4 (idle/listening) + optional anime2.mp4 (speaking)   [existing videos]
 *    3. res/drawable/ultron_character.png|webp (+ optional ultron_character_speaking.*)
 *    4. built-in animated orb face (AvatarView)  - always works
 *  To use something else entirely, implement CharacterProvider and pass it in MainActivity.
 */
interface CharacterProvider {
    fun attach(host: FrameLayout)
    fun setState(state: VoiceState)
    fun setTheme(theme: UltronTheme)
    fun onPause()
    fun onResume()
    fun release()
    /** Words the user just said / Ultron just said: lets an expressive character pick a matching expression. */
    fun onUserText(text: String) {}
    fun onUltronText(text: String) {}
}

object CharacterConfig {
    /** true: use the animated emotional avatar when its layer drawables exist (avatar_base.webp ...). */
    var animatedAvatar = true
    /** true: crop the character into a round portal. false (Home default): show it large in the rectangular Home character area. */
    var clipToCircle = false
    /** Portal diameter relative to the orb core ring (clipToCircle = true). */
    var portalScale = 0.92f
    /** Slot size relative to the orb core ring (clipToCircle = false). */
    var freeScale = 1.35f
}

class AutoCharacterProvider(private val ctx: Context) : CharacterProvider {
    private var host: FrameLayout? = null
    private var video: TextureVideoView? = null
    private var image: ImageView? = null
    private var lottie: View? = null
    private var avatar: AvatarView? = null
    private var anime: AnimeAvatarView? = null
    private var mode = 0
    private var videoRes = IntArray(0)
    private var imgIdle = 0
    private var imgSpeak = 0
    private var lottieIdle = 0
    private var lottieSpeak = 0
    private var lottieCurrent = 0
    private var state = VoiceState.IDLE
    private var theme: UltronTheme = UltronThemes.Aurora
    private var bob: ValueAnimator? = null
    private val d = ctx.resources.displayMetrics.density

    private fun id(name: String, type: String) = ctx.resources.getIdentifier(name, type, ctx.packageName)

    override fun attach(host: FrameLayout) {
        this.host = host
        host.removeAllViews()
        lottieIdle = id("ultron_lottie_idle", "raw")
        lottieSpeak = id("ultron_lottie_speaking", "raw")
        videoRes = intArrayOf(id("anime1", "raw"), id("anime2", "raw")).filter { it != 0 }.toIntArray()
        imgIdle = id("ultron_character", "drawable")
        imgSpeak = id("ultron_character_speaking", "drawable")
        when {
            CharacterConfig.animatedAvatar && id("avatar_base", "drawable") != 0 && buildAnime() -> {}
            lottieIdle != 0 && buildLottie() -> {}
            videoRes.isNotEmpty() -> buildVideo()
            imgIdle != 0 -> buildImage()
            else -> buildAvatar()
        }
        setState(state)
    }

    private fun buildAnime(): Boolean {
        val v = AnimeAvatarView(ctx)
        if (!v.usable) return false
        v.theme = theme
        anime = v
        host!!.addView(v, FrameLayout.LayoutParams(-1, -1))
        mode = 5
        return true
    }

    private fun buildLottie(): Boolean {
        return try {
            val cls = Class.forName("com.airbnb.lottie.LottieAnimationView")
            val v = cls.getConstructor(Context::class.java).newInstance(ctx) as View
            cls.getMethod("setRepeatCount", Int::class.javaPrimitiveType).invoke(v, -1)
            host!!.addView(v, FrameLayout.LayoutParams(-1, -1))
            lottie = v
            mode = 1
            true
        } catch (_: Throwable) {
            lottie = null
            false
        }
    }

    private fun buildVideo() {
        val v = TextureVideoView(ctx).apply {
            centerCrop = true // video fills the Home character area
            onError = { host?.post { fallbackFromVideo() } }
        }
        video = v
        host!!.addView(v, FrameLayout.LayoutParams(-1, -1))
        mode = 2
    }

    private fun fallbackFromVideo() {
        video?.let { it.release(); host?.removeView(it) }
        video = null
        if (imgIdle != 0) buildImage() else buildAvatar()
        setState(state)
    }

    private fun buildImage() {
        val iv = ImageView(ctx).apply {
            scaleType = if (CharacterConfig.clipToCircle) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            setImageResource(imgIdle)
        }
        image = iv
        host!!.addView(iv, FrameLayout.LayoutParams(-1, -1))
        mode = 3
        bob = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                iv.translationY = -d * 6f * f
                iv.scaleX = 1f + 0.02f * f
                iv.scaleY = 1f + 0.02f * f
            }
            start()
        }
    }

    private fun buildAvatar() {
        val a = AvatarView(ctx).apply { theme = this@AutoCharacterProvider.theme }
        avatar = a
        host!!.addView(a, FrameLayout.LayoutParams(-1, -1))
        mode = 4
    }

    override fun setState(state: VoiceState) {
        this.state = state
        val speaking = state == VoiceState.SPEAKING
        when (mode) {
            1 -> {
                val res = if (speaking && lottieSpeak != 0) lottieSpeak else lottieIdle
                val v = lottie
                if (v != null && res != lottieCurrent) {
                    lottieCurrent = res
                    try {
                        val cls = v.javaClass
                        cls.getMethod("setAnimation", Int::class.javaPrimitiveType).invoke(v, res)
                        cls.getMethod("playAnimation").invoke(v)
                    } catch (_: Throwable) {}
                }
            }
            2 -> {
                val res = if (speaking && videoRes.size >= 2) videoRes[1] else videoRes[0]
                video?.play(res)
            }
            3 -> {
                val res = if (speaking && imgSpeak != 0) imgSpeak else imgIdle
                image?.setImageResource(res)
                bob?.duration = if (speaking) 900L else 2600L
            }
            4 -> avatar?.let {
                it.listening = state != VoiceState.IDLE
                it.speaking = speaking
            }
            5 -> anime?.setVoiceState(state)
        }
    }

    override fun setTheme(theme: UltronTheme) {
        this.theme = theme
        avatar?.theme = theme
        anime?.theme = theme
    }

    override fun onUserText(text: String) { anime?.onUserText(text) }
    override fun onUltronText(text: String) { anime?.onUltronText(text) }

    override fun onPause() { video?.pausePlayback(); anime?.pause() }
    override fun onResume() { video?.resumePlayback(); anime?.resume() }

    override fun release() {
        bob?.cancel()
        bob = null
        video?.release()
        anime?.release()
        anime = null
    }
}

/**
 * MediaPlayer + TextureView video. Unlike VideoView (SurfaceView) it composites inside the view tree,
 * so it can be clipped to the round portal and sit above the animated glow without a black box.
 */
class TextureVideoView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    var onError: (() -> Unit)? = null
    var centerCrop = true
    private var mp: MediaPlayer? = null
    private var surface: Surface? = null
    private var pendingRes = 0
    private var prepared = false
    private var currentRes = 0
    private var vw = 0
    private var vh = 0

    init {
        surfaceTextureListener = this
        isOpaque = false
    }

    fun play(resId: Int) {
        if (resId == 0) { onError?.invoke(); return }
        if (resId == currentRes && prepared) return
        pendingRes = resId
        if (surface != null) startPlayer()
    }

    private fun startPlayer() {
        val res = pendingRes
        if (res == 0) return
        releasePlayer()
        try {
            val p = MediaPlayer()
            mp = p
            currentRes = res
            val afd = resources.openRawResourceFd(res)
            p.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            p.setSurface(surface)
            p.isLooping = true
            p.setVolume(0f, 0f)
            p.setOnVideoSizeChangedListener { _, w, h -> vw = w; vh = h; applyTransform() }
            p.setOnPreparedListener { m -> try { m.start(); prepared = true } catch (_: Throwable) { fail() } }
            p.setOnErrorListener { _, _, _ -> fail(); true }
            p.prepareAsync()
        } catch (_: Throwable) {
            fail()
        }
    }

    private fun fail() {
        releasePlayer()
        onError?.invoke()
    }

    private fun applyTransform() {
        if (vw <= 0 || vh <= 0 || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val fit = if (centerCrop) max(w / vw, h / vh) else min(w / vw, h / vh)
        val m = Matrix()
        m.setScale(vw * fit / w, vh * fit / h, w / 2f, h / 2f)
        setTransform(m)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        applyTransform()
    }

    fun pausePlayback() { try { if (prepared) mp?.pause() } catch (_: Throwable) {} }
    fun resumePlayback() { try { if (prepared) mp?.start() } catch (_: Throwable) {} }

    private fun releasePlayer() {
        try { mp?.release() } catch (_: Throwable) {}
        mp = null
        prepared = false
    }

    fun release() {
        releasePlayer()
        surface?.release()
        surface = null
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        surface = Surface(st)
        if (pendingRes != 0) startPlayer()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { applyTransform() }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        releasePlayer()
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
}
