package app.stickersearch.media

import java.io.ByteArrayOutputStream

/**
 * Builds animated WebP files from already-encoded frames (pure Kotlin, no native code).
 * Android can encode a single still WebP but not an animation, so each frame is encoded as a
 * still and its image chunks are wrapped into ANMF frames here.
 */
object WebpWriter {

    /** One finished frame: its image chunks (ALPH + "VP8 ", or "VP8L"), full-canvas, and how long it shows. */
    class Frame(val imageChunks: ByteArray, val durationMs: Int)

    /** The image chunks of a still WebP, ready to go inside an ANMF frame; null if it isn't a WebP. */
    fun imageChunks(still: ByteArray): ByteArray? {
        if (still.size < 20 || String(still, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(still, 8, 4, Charsets.US_ASCII) != "WEBP") return null
        val out = ByteArrayOutputStream()
        var pos = 12
        var image = false
        while (pos + 8 <= still.size) {
            val fourcc = String(still, pos, 4, Charsets.US_ASCII)
            val size = le32(still, pos + 4)
            val end = pos + 8 + size + (size and 1)
            if (size < 0 || pos + 8 + size > still.size) return null
            if (fourcc == "ALPH" || fourcc == "VP8 " || fourcc == "VP8L") {
                out.write(still, pos, minOf(end, still.size) - pos)
                if (end > still.size) out.write(0) // odd-sized last chunk without its pad byte
                if (fourcc != "ALPH") image = true
            }
            pos = end
        }
        return if (image) out.toByteArray() else null
    }

    /** An animated WebP of [frames], each covering the whole [width]×[height] canvas, looping forever. */
    fun animated(width: Int, height: Int, frames: List<Frame>, hasAlpha: Boolean = true): ByteArray {
        require(frames.isNotEmpty()) { "no frames" }
        val body = ByteArrayOutputStream()
        body.write("WEBP".toByteArray(Charsets.US_ASCII))
        val vp8x = ByteArray(10)
        vp8x[0] = ((if (hasAlpha) 0x10 else 0) or 0x02).toByte() // alpha, animation
        put24(vp8x, 4, width - 1)
        put24(vp8x, 7, height - 1)
        body.write(chunk("VP8X", vp8x))
        body.write(chunk("ANIM", ByteArray(6))) // transparent background, loop forever
        for (f in frames) {
            val head = ByteArray(16)
            // x/2 and y/2 are 0; width-1, height-1, duration; flags: don't blend (frames are complete), no dispose.
            put24(head, 6, width - 1)
            put24(head, 9, height - 1)
            put24(head, 12, f.durationMs.coerceIn(0, 0xFFFFFF))
            head[15] = 0x02
            body.write(chunk("ANMF", head + f.imageChunks))
        }
        val all = body.toByteArray()
        return "RIFF".toByteArray(Charsets.US_ASCII) + le32Bytes(all.size) + all
    }

    private fun chunk(fourcc: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(fourcc.toByteArray(Charsets.US_ASCII))
        out.write(le32Bytes(payload.size))
        out.write(payload)
        if (payload.size and 1 == 1) out.write(0)
        return out.toByteArray()
    }

    private fun le32(b: ByteArray, i: Int) =
        (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)
    private fun le32Bytes(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
    private fun put24(b: ByteArray, i: Int, v: Int) { b[i] = v.toByte(); b[i + 1] = (v shr 8).toByte(); b[i + 2] = (v shr 16).toByte() }
}
