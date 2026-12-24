package org.un1box.android

import java.io.File
import java.io.RandomAccessFile

/**
 * What the device's Music library needs to be told about a track before it will take it.
 *
 * The guest's own helper (`itmedia`, in the guest package) imports through iOS's MusicLibrary, so
 * the device writes its library and artwork databases itself. It does ask, though: a metadata
 * dictionary with at least a title and a duration, and the file staged under a folder whose name is
 * a plain id. This reads those numbers out of the file itself -- nothing here guesses a frame rate –
 * and writes the dictionary as the property list the helper parses.
 */
internal object MusicMetadata {
    /** Extensions `itmedia` imports as a song; anything else in Music would be refused. */
    val SONGS = setOf("mp3", "m4a", "wav")

    fun isSong(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in SONGS

    /** A file name the helper accepts as one path component: no spaces, no punctuation it refuses. */
    fun component(name: String): String {
        val cleaned = name.map { if (it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '-' || it == '_') it else '-' }
            .joinToString("").trimStart('.').take(120)
        return cleaned.ifEmpty { "track" }
    }

    /** Title, artist and album when the file's own tags have them; the name is always a title. */
    class Tags(val title: String, val artist: String?, val album: String?)

    fun tags(file: File, name: String): Tags {
        val fallback = name.substringBeforeLast('.')
        val id3 = try { id3v2(file) } catch (_: Exception) { emptyMap() }
        return Tags(id3["TIT2"]?.takeIf { it.isNotBlank() } ?: fallback,
            id3["TPE1"]?.takeIf { it.isNotBlank() }, id3["TALB"]?.takeIf { it.isNotBlank() })
    }

    /** Length in whole milliseconds, from the file's own headers; null when they don't say. */
    fun durationMs(file: File, name: String): Long? = try {
        when (name.substringAfterLast('.', "").lowercase()) {
            "mp3" -> mp3Duration(file)
            "m4a" -> m4aDuration(file)
            "wav" -> wavDuration(file)
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    /** The metadata dictionary `itmedia` reads: filename, kind, title, duration, and tags if known. */
    fun plist(file: File, stagedName: String, title: String, artist: String?, album: String?, durationMs: Long): String {
        val build = StringBuilder()
        build.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        build.append("<plist version=\"1.0\"><dict>\n")
        fun text(key: String, value: String) {
            build.append("<key>").append(key).append("</key><string>")
            build.append(value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
            build.append("</string>\n")
        }
        text("filename", stagedName)
        text("kind", "song")
        text("title", title)
        artist?.let { text("artist", it) }
        album?.let { text("album", it) }
        build.append("<key>duration_ms</key><integer>").append(durationMs).append("</integer>\n")
        build.append("</dict></plist>\n")
        return build.toString()
    }

    // ---------------------------------------------------------------- the files' own headers

    private fun u32(bytes: ByteArray, at: Int): Long =
        ((bytes[at].toLong() and 0xFF) shl 24) or ((bytes[at + 1].toLong() and 0xFF) shl 16) or
            ((bytes[at + 2].toLong() and 0xFF) shl 8) or (bytes[at + 3].toLong() and 0xFF)

    private fun text(bytes: ByteArray, at: Int, length: Int, encoding: Int): String {
        val slice = bytes.copyOfRange(at, minOf(bytes.size, at + length))
        return when (encoding) {
            0, 3 -> String(slice, Charsets.UTF_8)
            // UTF-16 with a byte order mark in front, or big-endian without one: both end up readable.
            1, 2 -> String(slice, Charsets.UTF_16)
            else -> ""
        }.trimEnd('\u0000')
    }

    /** ID3v2.2/2.3/2.4 text frames, by their four-letter ids; a malformed frame ends the read. */
    private fun id3v2(file: File): Map<String, String> {
        val found = HashMap<String, String>()
        RandomAccessFile(file, "r").use { input ->
            val header = ByteArray(10)
            if (input.read(header) != header.size) return found
            if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) return found
            val version = header[3].toInt() and 0xFF
            val tagSize = ((header[6].toInt() and 0x7F) shl 21) or ((header[7].toInt() and 0x7F) shl 14) or
                ((header[8].toInt() and 0x7F) shl 7) or (header[9].toInt() and 0x7F)
            val body = ByteArray(minOf(tagSize, 1 shl 20))
            if (input.read(body) <= 0) return found
            var at = 0
            while (at + 10 < body.size) {
                val id = String(body, at, if (version == 2) 3 else 4, Charsets.US_ASCII)
                if (id.isEmpty() || id[0] == '\u0000') break
                val size = if (version == 2) ((body[at + 3].toInt() and 0xFF) shl 16) or ((body[at + 4].toInt() and 0xFF) shl 8) or (body[at + 5].toInt() and 0xFF)
                else if (version >= 4) ((body[at + 4].toInt() and 0x7F) shl 21) or ((body[at + 5].toInt() and 0x7F) shl 14) or
                    ((body[at + 6].toInt() and 0x7F) shl 7) or (body[at + 7].toInt() and 0x7F)
                else ((body[at + 4].toInt() and 0xFF) shl 24) or ((body[at + 5].toInt() and 0xFF) shl 16) or
                    ((body[at + 6].toInt() and 0xFF) shl 8) or (body[at + 7].toInt() and 0xFF)
                val headerSize = if (version == 2) 6 else 10
                if (size <= 0 || at + headerSize + size > body.size) break
                val data = at + headerSize
                if (id == "TIT2" || id == "TT2" || id == "TPE1" || id == "TP1" || id == "TALB" || id == "TAL") {
                    val key = when (id) { "TT2" -> "TIT2"; "TP1" -> "TPE1"; "TAL" -> "TALB"; else -> id }
                    found[key] = text(body, data + 1, size - 1, body[data].toInt() and 0xFF)
                }
                at += headerSize + size
            }
        }
        return found
    }

    /**
     * MP3: the first frame's bitrate and the bytes left after the tag. A constant-bitrate file is
     * exact; a VBR one is close, which the helper only uses to show a length in the library.
     */
    private fun mp3Duration(file: File): Long? {
        RandomAccessFile(file, "r").use { input ->
            val header = ByteArray(10)
            var start = 0L
            if (input.read(header) == 10 && header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()) {
                start = 10 + (((header[6].toInt() and 0x7F) shl 21) or ((header[7].toInt() and 0x7F) shl 14) or
                    ((header[8].toInt() and 0x7F) shl 7) or (header[9].toInt() and 0x7F)).toLong()
                if (header[5].toInt() and 0x10 != 0) start += 10 // the footer of v2.4
            }
            input.seek(start)
            val frame = ByteArray(4)
            var scanned = 0
            while (input.read(frame) == 4 && scanned < 1 shl 20) {
                if ((frame[0].toInt() and 0xFF) == 0xFF && (frame[1].toInt() and 0xE0) == 0xE0) {
                    val versionBits = (frame[1].toInt() shr 3) and 0x03
                    val layerBits = (frame[1].toInt() shr 1) and 0x03
                    val bitrateIndex = (frame[2].toInt() shr 4) and 0x0F
                    val sampleIndex = (frame[2].toInt() shr 2) and 0x03
                    val mpeg1 = versionBits == 3
                    val layer3 = layerBits == 1
                    val bitrates = when {
                        !layer3 -> return null
                        mpeg1 -> intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
                        else -> intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
                    }
                    val rates = when {
                        mpeg1 -> intArrayOf(44100, 48000, 32000)
                        versionBits == 2 -> intArrayOf(22050, 24000, 16000)
                        else -> intArrayOf(11025, 12000, 8000)
                    }
                    if (bitrateIndex == 0 || bitrateIndex >= bitrates.size || sampleIndex >= rates.size) return null
                    val bitrate = bitrates[bitrateIndex] * 1000L
                    val frameStart = start + scanned
                    val audio = file.length() - frameStart
                    if (bitrate <= 0 || audio <= 0) return null
                    return audio * 8000L / bitrate
                }
                input.seek(++scanned + start)
            }
        }
        return null
    }

    /** M4A: the movie header's timescale and duration, wherever `moov` sits in the file. */
    private fun m4aDuration(file: File): Long? {
        RandomAccessFile(file, "r").use { input ->
            fun walk(limit: Long, from: Long, depth: Int): Long? {
                var at = from
                while (at + 8 <= limit && depth <= 6) {
                    input.seek(at)
                    val head = ByteArray(8)
                    if (input.read(head) != 8) return null
                    val size = u32(head, 0)
                    val type = String(head, 4, 4, Charsets.US_ASCII)
                    val body = at + 8
                    if (type == "mvhd") {
                        val version = input.read()
                        val fields = ByteArray(if (version == 1) 28 else 16)
                        if (input.read(fields) != fields.size) return null
                        val timescale: Long
                        val duration: Long
                        if (version == 1) {
                            timescale = u32(fields, 16)
                            duration = u32(fields, 20).shl(32) or u32(fields, 24)
                        } else {
                            timescale = u32(fields, 8)
                            duration = u32(fields, 12)
                        }
                        if (timescale <= 0 || duration <= 0) return null
                        return duration * 1000L / timescale
                    }
                    if (type == "moov" || type == "trak" || type == "mdia") {
                        walk(at + size, body, depth + 1)?.let { return it }
                    }
                    if (size < 8) return null
                    at += size
                }
                return null
            }
            return walk(file.length(), 0, 0)
        }
    }

    /** WAV: the data chunk against the format's byte rate. */
    private fun wavDuration(file: File): Long? {
        var byteRate = 0L
        var dataBytes = 0L
        RandomAccessFile(file, "r").use { input ->
            val head = ByteArray(12)
            if (input.read(head) != 12) return null
            if (String(head, 0, 4, Charsets.US_ASCII) !in setOf("RIFF", "RF64")) return null
            var at = 12L
            val chunk = ByteArray(8)
            while (at + 8 <= file.length()) {
                input.seek(at)
                if (input.read(chunk) != 8) break
                val size = (chunk[4].toLong() and 0xFF) or ((chunk[5].toLong() and 0xFF) shl 8) or
                    ((chunk[6].toLong() and 0xFF) shl 16) or ((chunk[7].toLong() and 0xFF) shl 24)
                val id = String(chunk, 0, 4, Charsets.US_ASCII)
                if (id == "fmt " && size >= 12) {
                    val fmt = ByteArray(12)
                    if (input.read(fmt) != 12) break
                    byteRate = (fmt[8].toLong() and 0xFF) or ((fmt[9].toLong() and 0xFF) shl 8) or
                        ((fmt[10].toLong() and 0xFF) shl 16) or ((fmt[11].toLong() and 0xFF) shl 24)
                }
                if (id == "data") {
                    dataBytes = minOf(size, file.length() - at - 8)
                    break
                }
                at += 8 + size + (size and 1)
            }
        }
        if (byteRate <= 0 || dataBytes <= 0) return null
        return dataBytes * 1000L / byteRate
    }
}
