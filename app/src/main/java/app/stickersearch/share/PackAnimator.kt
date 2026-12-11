package app.stickersearch.share

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import app.stickersearch.media.WebpAnim
import app.stickersearch.media.WebpAnimation
import app.stickersearch.media.WebpWriter
import java.io.ByteArrayOutputStream

/**
 * Makes an animated sticker fit WhatsApp's rules for third-party packs: a 512×512 canvas, at most
 * 500 KB and 10 seconds, every frame at least 8 ms. Stickers WhatsApp itself makes (from a video, or
 * received in chats) often don't: e.g. 304×304 and 676 KB. Each frame is drawn as WhatsApp would
 * show it, scaled to fit 512×512, encoded as a lossy still, and the stills are put back together
 * as an animation. Quality, then frame rate, goes down until it fits.
 */
object PackAnimator {
    const val SIZE = 512
    const val MAX_BYTES = 500 * 1024
    private const val MAX_MS = 10_000
    private const val MIN_FRAME_MS = 8
    // Room under the limit, so WhatsApp's own check never trips on rounding.
    private const val TARGET = MAX_BYTES - 12 * 1024

    /** A pack-ready animated WebP, or null if it can't be made to fit. */
    fun toPackSticker(bytes: ByteArray): ByteArray? {
        val anim = WebpAnim.parse(bytes) ?: return null
        for ((step, quality) in listOf(1 to 80, 1 to 60, 2 to 60, 2 to 40, 3 to 40, 4 to 30)) {
            val out = encode(anim, quality, step) ?: return null
            if (out.size <= TARGET) return out
        }
        return null
    }

    /** Draws every frame onto the canvas, keeps every [step]th one (its time added up), encodes each. */
    private fun encode(anim: WebpAnimation, quality: Int, step: Int): ByteArray? {
        val cw = anim.canvasWidth.takeIf { it > 0 } ?: anim.frames.maxOf { it.x + it.width }
        val ch = anim.canvasHeight.takeIf { it > 0 } ?: anim.frames.maxOf { it.y + it.height }
        val src = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val srcCanvas = Canvas(src)
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(out)
        val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        val overwrite = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
        val blend = Paint(Paint.FILTER_BITMAP_FLAG)
        val scale = minOf(SIZE / cw.toFloat(), SIZE / ch.toFloat())
        val dw = cw * scale
        val dh = ch * scale
        val dst = RectF((SIZE - dw) / 2, (SIZE - dh) / 2, (SIZE + dw) / 2, (SIZE + dh) / 2)
        val frames = mutableListOf<WebpWriter.Frame>()
        var elapsed = 0
        var pendingMs = 0
        try {
            anim.frames.forEachIndexed { i, f ->
                if (elapsed >= MAX_MS) return@forEachIndexed
                val rect = Rect(f.x, f.y, f.x + f.width, f.y + f.height)
                WebpAnim.standaloneFrame(f)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.let { still ->
                    srcCanvas.drawBitmap(still, null, rect, if (f.blend) blend else overwrite)
                    still.recycle()
                }
                val ms = f.durationMs.coerceAtLeast(MIN_FRAME_MS).coerceAtMost(MAX_MS - elapsed)
                pendingMs += ms
                elapsed += ms
                val last = i == anim.frames.lastIndex || elapsed >= MAX_MS
                if (i % step == 0 || last) {
                    outCanvas.drawRect(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), clear)
                    outCanvas.drawBitmap(src, null, dst, overwrite)
                    val still = ByteArrayOutputStream().also { out.compress(lossy(), quality, it) }.toByteArray()
                    val chunks = WebpWriter.imageChunks(still) ?: return null
                    frames += WebpWriter.Frame(chunks, pendingMs)
                    pendingMs = 0
                }
                if (f.disposeToBackground) srcCanvas.drawRect(rect, clear)
            }
            // A dropped tail's time belongs to the frame before it.
            if (pendingMs > 0 && frames.isNotEmpty()) {
                val lastFrame = frames.removeAt(frames.lastIndex)
                frames += WebpWriter.Frame(lastFrame.imageChunks, lastFrame.durationMs + pendingMs)
            }
            if (frames.isEmpty()) return null
            return WebpWriter.animated(SIZE, SIZE, frames)
        } finally {
            src.recycle()
            out.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun lossy() = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
}
