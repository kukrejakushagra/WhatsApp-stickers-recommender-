package app.stickersearch.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class WebpWriterInspectTest {
    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
    private fun chunk(fourcc: String, payload: ByteArray) = ByteArrayOutputStream().apply {
        write(fourcc.toByteArray()); write(le32(payload.size)); write(payload); if (payload.size % 2 == 1) write(0)
    }.toByteArray()
    private fun riff(vararg chunks: ByteArray): ByteArray {
        val body = ByteArrayOutputStream().apply { write("WEBP".toByteArray()); chunks.forEach { write(it) } }.toByteArray()
        return "RIFF".toByteArray() + le32(body.size) + body
    }

    /** A fake still: only the chunk layout matters to the writer and the parser. */
    private val still = riff(chunk("VP8X", ByteArray(10)), chunk("ALPH", ByteArray(5) { 1 }), chunk("VP8 ", ByteArray(9) { 2 }))

    @Test fun imageChunksKeepsAlphaAndPicture() {
        val c = WebpWriter.imageChunks(still)!!
        assertEquals("ALPH", String(c, 0, 4))
        assertEquals(8 + 6 + 8 + 10, c.size) // both chunks, each padded to even
        assertNull(WebpWriter.imageChunks("nope".toByteArray()))
    }

    @Test fun animatedRoundTripsThroughParser() {
        val c = WebpWriter.imageChunks(still)!!
        val out = WebpWriter.animated(512, 512, listOf(WebpWriter.Frame(c, 40), WebpWriter.Frame(c, 120)))
        assertEquals(out.size - 8, out[4].toInt() and 0xFF or ((out[5].toInt() and 0xFF) shl 8) or ((out[6].toInt() and 0xFF) shl 16))
        val a = WebpAnim.parse(out)!!
        assertEquals(512, a.canvasWidth)
        assertEquals(512, a.canvasHeight)
        assertEquals(listOf(40, 120), a.frames.map { it.durationMs })
        assertTrue(a.frames.all { it.width == 512 && it.height == 512 && !it.blend })
        assertNotNull(WebpAnim.standaloneFrame(a.frames[0]))
        assertTrue(WebpInspect.extras(out).isEmpty())
    }

    @Test fun findsSoundInUnknownChunk() {
        val ogg = "OggS".toByteArray() + ByteArray(30)
        val file = riff(chunk("VP8X", ByteArray(10)), chunk("VP8 ", ByteArray(9)), chunk("SND ", ogg))
        val e = WebpInspect.extras(file).single()
        assertTrue(e.isAudio)
        assertEquals(ogg.size, e.size)
        assertEquals("ogg", WebpInspect.extension(e.kind))
        assertEquals("OggS", String(file, e.offset, 4))
    }

    @Test fun findsSoundAfterThePicture() {
        val m4a = le32(0) + "ftypM4A ".toByteArray() + ByteArray(20)
        val file = riff(chunk("VP8 ", ByteArray(9))) + m4a
        val e = WebpInspect.extras(file).single()
        assertTrue(e.isAudio)
        assertEquals(m4a.size, e.size)
        assertEquals("m4a", WebpInspect.extension(e.kind))
    }

    @Test fun unknownChunkWithoutSoundIsListedButNotAudio() {
        val file = riff(chunk("VP8 ", ByteArray(9)), chunk("ABCD", ByteArray(6)))
        val e = WebpInspect.extras(file).single()
        assertEquals(false, e.isAudio)
    }
}

class SoundSniffTest {
    @Test fun randomPictureBytesAreNotSound() {
        val rnd = java.util.Random(7)
        repeat(20) {
            val b = ByteArray(200_000).also { rnd.nextBytes(it) }
            // Plant loose signatures the strict check must reject.
            "OggS".toByteArray().copyInto(b, 5000); b[5004] = 1
            "ftyp".toByteArray().copyInto(b, 9000)
            assertEquals("", WebpInspect.soundKind(b))
        }
    }

    @Test fun oggFirstPageInsideFileIsSound() {
        val b = ByteArray(5000)
        "OggS".toByteArray().copyInto(b, 1200); b[1204] = 0; b[1205] = 2
        assertEquals("Ogg (Opus/Vorbis) audio", WebpInspect.soundKind(b))
    }
}
