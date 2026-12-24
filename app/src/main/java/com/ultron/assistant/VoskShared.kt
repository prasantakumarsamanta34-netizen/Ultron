package com.ultron.assistant

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.vosk.Model
import org.vosk.SpeakerModel
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * ONE copy of the Vosk speech model for the whole app (a second native copy used hundreds of MB of RAM and Android then killed
 * the process). Recognizers keep their own reference to a model, so [reset] is always safe.
 * Also holds the small speaker model (voice lock) and the shared zip downloader with progress.
 */
object VoskShared {
    const val SPEAKER_URL = "https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip"

    private var model: Model? = null
    private var spk: SpeakerModel? = null

    @Volatile var speakerPct = -1
    @Volatile var speakerBusy = false
    @Volatile var speakerError = ""

    @Synchronized
    fun model(ctx: Context): Model {
        model?.let { return it }
        val dir = File(ctx.applicationContext.filesDir, "vosk-model").listFiles { f -> f.isDirectory }?.firstOrNull()
            ?: throw IllegalStateException("model missing")
        return Model(dir.absolutePath).also { model = it }
    }

    /** Drops the model (it is loaded again on the next use). */
    @Synchronized
    fun reset() {
        try { model?.close() } catch (_: Throwable) { }
        model = null
    }

    // ------------------------------------------------------------------ speaker model (voice lock)

    private fun speakerRoot(ctx: Context) = File(ctx.applicationContext.filesDir, "vosk-spk")

    fun speakerReady(ctx: Context) = File(speakerRoot(ctx), ".ok").exists()

    @Synchronized
    fun speaker(ctx: Context): SpeakerModel {
        spk?.let { return it }
        val dir = speakerRoot(ctx).listFiles { f -> f.isDirectory }?.firstOrNull()
            ?: throw IllegalStateException("speaker model missing")
        return SpeakerModel(dir.absolutePath).also { spk = it }
    }

    /** Blocking download of the ~13 MB speaker model (call from a worker thread). Returns null when OK, else an error text. */
    fun downloadSpeaker(ctx: Context): String? {
        if (speakerReady(ctx)) return null
        if (speakerBusy) return "Voice model pehle se download ho raha hai"
        speakerBusy = true; speakerPct = 0; speakerError = ""
        return try {
            downloadZip(ctx, SPEAKER_URL, speakerRoot(ctx)) { speakerPct = it }
            speakerPct = 100
            null
        } catch (e: Throwable) {
            val m = "Voice model download fail: ${(e.message ?: e.javaClass.simpleName).take(60)} - internet check karo"
            speakerError = m
            m
        } finally { speakerBusy = false }
    }

    // ------------------------------------------------------------------ zip download with progress

    private class CountingStream(src: InputStream, private val total: Long, private val onPct: (Int) -> Unit) : FilterInputStream(src) {
        private var n = 0L
        private var lastPct = -1
        private fun bump(k: Int) {
            if (k <= 0 || total <= 0) return
            n += k
            val p = ((n * 100) / total).toInt().coerceIn(0, 99)
            if (p != lastPct) { lastPct = p; onPct(p) }
        }
        override fun read(): Int { val r = super.read(); if (r >= 0) bump(1); return r }
        override fun read(b: ByteArray, off: Int, len: Int): Int { val r = super.read(b, off, len); if (r > 0) bump(r); return r }
    }

    /** Downloads [url] (a zip) and unpacks it into [dest]; writes dest/.ok when complete. [onPct] gets 0..99. */
    fun downloadZip(ctx: Context, url: String, dest: File, onPct: (Int) -> Unit) {
        if (File(dest, ".ok").exists()) return
        val tmp = File(ctx.applicationContext.filesDir, dest.name + ".tmp").apply { deleteRecursively(); mkdirs() }
        val client = OkHttpClient.Builder().callTimeout(0, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException("empty response")
            ZipInputStream(CountingStream(body.byteStream(), body.contentLength(), onPct)).use { zin ->
                var e = zin.nextEntry
                while (e != null) {
                    val out = File(tmp, e.name)
                    if (!out.canonicalPath.startsWith(tmp.canonicalPath)) throw SecurityException("bad zip entry")
                    if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { zin.copyTo(it) } }
                    e = zin.nextEntry
                }
            }
        }
        dest.deleteRecursively()
        if (!tmp.renameTo(dest)) { tmp.copyRecursively(dest, true); tmp.deleteRecursively() }
        File(dest, ".ok").writeText("ok")
    }
}
