package app.stickersearch.media

/**
 * Looks for data in a sticker file beyond the picture: unknown RIFF chunks, or bytes after the RIFF
 * container ends. WhatsApp's newer sound stickers have to keep their sound somewhere, and this is
 * how to find out where (and to play it, when it's a format Android can play).
 */
object WebpInspect {

    /** Something extra in the file: where it is, how big, and what it looks like. */
    data class Extra(val where: String, val offset: Int, val size: Int, val kind: String?) {
        val isAudio get() = kind != null && kind in AUDIO
    }

    private val KNOWN = setOf("VP8 ", "VP8L", "VP8X", "ALPH", "ANIM", "ANMF", "ICCP", "EXIF", "XMP ")
    private val AUDIO = setOf("Ogg (Opus/Vorbis) audio", "MP4/M4A audio or video", "MP3 audio", "FLAC audio", "WAV audio", "AMR audio", "AAC audio")

    fun extras(b: ByteArray): List<Extra> {
        if (b.size < 12 || String(b, 0, 4, Charsets.US_ASCII) != "RIFF") return sniffAnywhere(b)
        val out = mutableListOf<Extra>()
        val riffEnd = (le32(b, 4).toLong() + 8).coerceAtMost(b.size.toLong()).toInt()
        var pos = 12
        while (pos + 8 <= riffEnd) {
            val fourcc = String(b, pos, 4, Charsets.ISO_8859_1)
            val size = le32(b, pos + 4)
            if (size < 0 || pos + 8 + size > b.size) break
            if (fourcc !in KNOWN) out += Extra("“${fourcc.trim()}” chunk", pos + 8, size, sniff(b, pos + 8, size))
            pos += 8 + size + (size and 1)
        }
        if (riffEnd < b.size) out += Extra("after the picture", riffEnd, b.size - riffEnd, sniff(b, riffEnd, b.size - riffEnd))
        // Audio tucked inside a known chunk (e.g. XMP/EXIF) still shows up by its signature.
        if (out.none { it.isAudio }) sniffAnywhere(b).firstOrNull()?.let { out += it }
        return out
    }

    /** Where a recognisable audio stream starts inside the file, if anywhere. */
    private fun sniffAnywhere(b: ByteArray): List<Extra> {
        val ogg = indexOf(b, "OggS".toByteArray())
        if (ogg >= 0) return listOf(Extra("inside the file", ogg, b.size - ogg, "Ogg (Opus/Vorbis) audio"))
        val ftyp = indexOf(b, "ftyp".toByteArray())
        if (ftyp >= 4) return listOf(Extra("inside the file", ftyp - 4, b.size - ftyp + 4, "MP4/M4A audio or video"))
        return emptyList()
    }

    fun sniff(b: ByteArray, at: Int, len: Int): String? {
        fun has(s: String, off: Int = 0) = at + off + s.length <= b.size && len >= off + s.length &&
            String(b, at + off, s.length, Charsets.ISO_8859_1) == s
        return when {
            has("OggS") -> "Ogg (Opus/Vorbis) audio"
            has("ftyp", 4) -> "MP4/M4A audio or video"
            has("ID3") -> "MP3 audio"
            // MPEG frame sync: layer bits set = MP3, layer 00 = AAC in ADTS.
            len >= 2 && (b[at].toInt() and 0xFF) == 0xFF && (b[at + 1].toInt() and 0xF0) == 0xF0 ->
                if ((b[at + 1].toInt() and 0x06) == 0) "AAC audio" else "MP3 audio"
            has("fLaC") -> "FLAC audio"
            has("RIFF") && has("WAVE", 8) -> "WAV audio"
            has("#!AMR") -> "AMR audio"
            has("ADIF") -> "AAC audio"
            else -> null
        }
    }

    /** The file extension Android's player needs for an extra of this kind. */
    fun extension(kind: String?) = when (kind) {
        "Ogg (Opus/Vorbis) audio" -> "ogg"
        "MP4/M4A audio or video" -> "m4a"
        "MP3 audio" -> "mp3"
        "FLAC audio" -> "flac"
        "WAV audio" -> "wav"
        "AMR audio" -> "amr"
        "AAC audio" -> "aac"
        else -> "bin"
    }

    private fun indexOf(b: ByteArray, pat: ByteArray): Int {
        outer@ for (i in 0..b.size - pat.size) {
            for (j in pat.indices) if (b[i + j] != pat[j]) continue@outer
            return i
        }
        return -1
    }

    private fun le32(b: ByteArray, i: Int) =
        (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)
}
