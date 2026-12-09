package io.github.xororz.localdream.service

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Easel video makers (all on the phone, no extra models):
 *  - Living photo: subject cut out (u2netp), background behind it filled (LaMa),
 *    then the two layers move at different speeds = 2.5D parallax. Seamless loop.
 *  - Loop video: slow zoom and cross-fade through several pictures, back to the first.
 * Output: H.264 MP4 in Movies/Easel.
 */
object EaselVideo {
    private const val FPS = 30

    // ------------------------------------------------------------------ encoder

    /** Encodes [count] frames drawn by [draw] into an MP4 file. Sizes are rounded down to /16. */
    fun encode(file: File, w: Int, h: Int, count: Int, onProgress: (Float) -> Unit = {}, fps: Int = FPS, draw: (Canvas, Int) -> Unit) {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, max(2_000_000, w * h * 12))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var started = false
        var outIdx = 0L
        val info = MediaCodec.BufferInfo()

        fun drain(end: Boolean) {
            if (end) codec.signalEndOfInputStream()
            while (true) {
                val i = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat); muxer.start(); started = true
                    }
                    i >= 0 -> {
                        val buf = codec.getOutputBuffer(i)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && started) {
                            // our own clock: frame n plays at n/FPS, whatever the render speed
                            info.presentationTimeUs = outIdx * 1_000_000L / fps
                            outIdx++
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }
        try {
            for (f in 0 until count) {
                val c = surface.lockHardwareCanvas()
                try { c.drawColor(Color.BLACK); draw(c, f) } finally { surface.unlockCanvasAndPost(c) }
                drain(false)
                onProgress((f + 1f) / count)
            }
            drain(true)
        } finally {
            runCatching { codec.stop() }; codec.release(); surface.release()
            if (started) runCatching { muxer.stop() }
            muxer.release()
        }
    }

    /** Copies the MP4 into Movies/Easel. Returns its content Uri. */
    fun saveToMovies(context: Context, file: File, name: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Easel")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val r = context.contentResolver
        val uri = r.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        r.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        values.clear(); values.put(MediaStore.Video.Media.IS_PENDING, 0)
        r.update(uri, values, null, null)
        return uri
    }

    /** Shows the finished video in Easel's own player (the studio watches this). */
    fun play(context: Context, uri: Uri) {
        io.github.xororz.localdream.ui.screens.EaselVideoBus.show.value = uri
    }

    // ------------------------------------------------------------------ helpers

    /** Video frame size: keeps the picture's shape, long side [long], both sides /16. */
    private fun frameSize(w: Int, h: Int, long: Int = 720): Pair<Int, Int> {
        val s = long.toFloat() / max(w, h)
        val fw = ((w * s).roundToInt() / 16) * 16
        val fh = ((h * s).roundToInt() / 16) * 16
        return max(16, fw) to max(16, fh)
    }

    private fun limit(b: Bitmap, long: Int): Bitmap {
        val s = long.toFloat() / max(b.width, b.height)
        return if (s >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * s).roundToInt(), (b.height * s).roundToInt(), true)
    }

    /** Smooth 0..1..0 over the loop (cosine), so the last frame meets the first. */
    private fun loopWave(f: Int, n: Int) = (0.5 - 0.5 * cos(2 * PI * f / n)).toFloat()

    /** Draw [b] to cover the frame, scaled by [zoom] and shifted by (dx, dy) as a fraction of the frame. */
    private fun drawCover(c: Canvas, b: Bitmap, fw: Int, fh: Int, zoom: Float, dx: Float, dy: Float, paint: Paint) {
        val cover = max(fw.toFloat() / b.width, fh.toFloat() / b.height) * zoom
        val m = Matrix()
        m.postTranslate(-b.width / 2f, -b.height / 2f)
        m.postScale(cover, cover)
        m.postTranslate(fw / 2f + dx * fw, fh / 2f + dy * fh)
        c.drawBitmap(b, m, paint)
    }

    /** White-on-black mask from alpha, grown by about [grow] px (so LaMa also clears the edge halo). */
    private fun grownMask(cut: Bitmap, grow: Int): Bitmap {
        val w = cut.width; val h = cut.height
        val px = IntArray(w * h); cut.getPixels(px, 0, w, 0, 0, w, h)
        val on = BooleanArray(w * h) { (px[it] ushr 24) > 40 }
        // separable max filter (box dilation)
        val tmp = BooleanArray(w * h)
        for (y in 0 until h) {
            var run = -1_000_000
            for (x in 0 until w) { if (on[y * w + x]) run = x; tmp[y * w + x] = x - run <= grow }
            run = 1_000_000
            for (x in w - 1 downTo 0) { if (on[y * w + x]) run = x; if (run - x <= grow) tmp[y * w + x] = true }
        }
        val out = IntArray(w * h)
        for (x in 0 until w) {
            var run = -1_000_000
            for (y in 0 until h) { if (tmp[y * w + x]) run = y; if (y - run <= grow) out[y * w + x] = Color.WHITE }
            run = 1_000_000
            for (y in h - 1 downTo 0) { if (tmp[y * w + x]) run = y; if (run - y <= grow) out[y * w + x] = Color.WHITE }
        }
        for (i in out.indices) if (out[i] != Color.WHITE) out[i] = Color.BLACK
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun alphaShare(cut: Bitmap): Float {
        val w = cut.width; val h = cut.height
        val px = IntArray(w * h); cut.getPixels(px, 0, w, 0, 0, w, h)
        return px.count { (it ushr 24) > 40 }.toFloat() / px.size
    }

    // ------------------------------------------------------------------ makers

    /**
     * Living photo. Needs the engine running (cut-out and LaMa run there).
     * Returns the saved video Uri. [seconds] per loop.
     */
    fun livingPhoto(context: Context, backend: String, src0: Bitmap, seconds: Int = 6, onStage: (String, Float) -> Unit): Uri? {
        val src = limit(src0, 768)
        onStage("Finding the subject…", 0.02f)
        val cut = runCatching { EaselTools.removeBackground(context, backend, src) }.getOrNull()
        val share = cut?.let { alphaShare(it) } ?: 0f
        val layered = cut != null && share in 0.03f..0.85f
        var plate = src
        if (layered) {
            onStage("Filling in behind the subject…", 0.1f)
            val m = grownMask(cut!!, max(6, src.width / 40))
            plate = runCatching { EaselTools.erase(context, backend, src, m) }.getOrNull() ?: src
            if (plate.width != src.width || plate.height != src.height)
                plate = Bitmap.createScaledBitmap(plate, src.width, src.height, true)
            // keep the sharp original everywhere except the hole LaMa filled
            val w = src.width; val h = src.height
            val o = IntArray(w * h); val f = IntArray(w * h); val mk = IntArray(w * h)
            src.getPixels(o, 0, w, 0, 0, w, h); plate.getPixels(f, 0, w, 0, 0, w, h); m.getPixels(mk, 0, w, 0, 0, w, h)
            for (i in o.indices) if (mk[i] == Color.WHITE) o[i] = f[i]
            plate = Bitmap.createBitmap(o, w, h, Bitmap.Config.ARGB_8888)
        }
        val (fw, fh) = frameSize(src.width, src.height)
        val n = FPS * seconds
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val file = File(context.cacheDir, "easel_video.mp4").apply { delete() }
        encode(file, fw, fh, n, onProgress = { onStage("Making the video…", 0.2f + 0.78f * it) }) { c, f ->
            val t = loopWave(f, n)            // 0..1..0
            val s = t - 0.5f                  // -0.5..0.5
            if (layered) {
                // background: small move; subject: bigger move and zoom = depth
                drawCover(c, plate, fw, fh, 1.10f + 0.04f * t, -0.025f * s, -0.008f * s, paint)
                drawCover(c, cut!!, fw, fh, 1.10f + 0.10f * t, 0.035f * s, 0.006f * s, paint)
            } else {
                // no clear subject: gentle camera push and drift
                drawCover(c, src, fw, fh, 1.05f + 0.10f * t, 0.03f * s, 0.01f * s, paint)
            }
        }
        onStage("Saving…", 0.99f)
        return saveToMovies(context, file, "easel_living_${System.currentTimeMillis()}")
    }

    /** Plays [frames] in order at [fps] (Easel Motion output), scaled up to 512 px. */
    fun framesVideo(context: Context, frames: List<Bitmap>, fps: Int, name: String): Uri? {
        if (frames.isEmpty()) return null
        val (fw, fh) = frameSize(frames[0].width, frames[0].height, long = 512)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val file = File(context.cacheDir, "easel_video.mp4").apply { delete() }
        encode(file, fw, fh, frames.size, fps = fps) { c, f -> drawCover(c, frames[f], fw, fh, 1f, 0f, 0f, paint) }
        return saveToMovies(context, file, name)
    }

    /** Loop video through [pics] (2..12), each with a slow zoom, cross-fades, back to the first. */
    fun loopVideo(context: Context, pics0: List<Bitmap>, secondsEach: Float = 2.6f, onStage: (String, Float) -> Unit): Uri? {
        val pics = pics0.take(12).map { limit(it, 768) }
        if (pics.size < 2) return null
        val (fw, fh) = frameSize(pics[0].width, pics[0].height)
        val per = (FPS * secondsEach).roundToInt()
        val fade = (FPS * 0.8f).roundToInt()
        val n = per * pics.size
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val fadePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val file = File(context.cacheDir, "easel_video.mp4").apply { delete() }
        fun zoomOf(k: Int, local: Int): Float {
            // alternate push-in / pull-out so cuts feel alive; local runs past per during the fade
            val p = (local.toFloat() / (per + fade)).coerceIn(0f, 1f)
            return if (k % 2 == 0) 1.0f + 0.10f * p else 1.10f - 0.10f * p
        }
        encode(file, fw, fh, n, onProgress = { onStage("Making the video…", 0.02f + 0.96f * it) }) { c, f ->
            val k = f / per
            val local = f - k * per
            val cur = pics[k]
            drawCover(c, cur, fw, fh, zoomOf(k, local + fade), 0f, 0f, paint)
            if (local >= per - fade) {
                // fade into the next picture (the last one fades back to the first = seamless loop)
                val nk = (k + 1) % pics.size
                val a = (local - (per - fade) + 1).toFloat() / fade
                fadePaint.alpha = (255 * min(1f, a)).roundToInt()
                drawCover(c, pics[nk], fw, fh, zoomOf(nk, local - (per - fade)), 0f, 0f, fadePaint)
            }
        }
        onStage("Saving…", 0.99f)
        return saveToMovies(context, file, "easel_loop_${System.currentTimeMillis()}")
    }
}
