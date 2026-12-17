/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

/**
 * ID3v2.3 / v2.4 chapter frames (ID3 "Chapter Frame Addendum" v1.0): `CHAP` (element id, start/end ms, byte
 * offsets, embedded TIT2/TIT3/WXXX) ordered by the top-level `CTOC` when present.
 *
 * Handles: tag-level unsynchronisation (v2.3) and frame-level unsynchronisation / data-length indicator (v2.4),
 * extended headers, v2.4 frame sizes written non-syncsafe (an old iTunes bug), all four text encodings.
 * Skips compressed and encrypted frames. v2.2 has no CHAP frame and yields an empty list.
 */
@Suppress("TooManyFunctions") // small byte-level helpers of one binary format, kept private in one place
object Id3Chapters {
    /** Bytes needed to know the full tag length; read this much first, then [tagSize] bytes. */
    const val HEADER_BYTES = 10

    /** Total tag length (header + body + footer) from the first 10 bytes, or null if there's no ID3v2 tag. */
    fun tagSize(head: ByteArray): Int? {
        if (head.size < HEADER_BYTES || head.decodeLatin1(0, MAGIC.length) != MAGIC) return null
        val footer = if (head[3].toInt() == V24 && head[5].toInt() and FLAG_FOOTER != 0) HEADER_BYTES else 0
        return HEADER_BYTES + syncsafe(head, SIZE_OFFSET) + footer
    }

    /** Chapters from a buffer starting at the tag (e.g. the first [tagSize] bytes of an MP3). */
    @Suppress("ReturnCount") // guard clauses: no tag, unsupported version
    fun parse(bytes: ByteArray): List<Chapter> {
        val size = tagSize(bytes) ?: return emptyList()
        val version = bytes[3].toInt()
        if (version != V23 && version != V24) return emptyList()
        val flags = bytes[5].toInt()
        val end = minOf(size, bytes.size) - if (version == V24 && flags and FLAG_FOOTER != 0) HEADER_BYTES else 0
        var body = bytes.copyOfRange(HEADER_BYTES, maxOf(HEADER_BYTES, end))
        if (version == V23 && flags and FLAG_UNSYNC != 0) body = deUnsync(body)
        var pos = 0
        if (flags and FLAG_EXTENDED != 0 && body.size >= INT_BYTES) {
            // v2.3: the size excludes its own 4 bytes; v2.4: it includes them.
            pos = if (version == V23) INT_BYTES + u32(body, 0) else syncsafe(body, 0)
        }
        val frames = Frames(
            version,
            globalUnsync = version == V24 && flags and FLAG_UNSYNC != 0,
        ).read(body, pos, body.size)
        val chapters = frames.filter { it.id == "CHAP" }.mapNotNull { chap(it.data, version) }
        val order = frames.filter { it.id == "CTOC" }.mapNotNull { toc(it.data) }
            .firstOrNull { it.topLevel }?.children
        val sorted = if (order != null) {
            val byId = chapters.associateBy { it.first }
            order.mapNotNull { byId[it]?.second } + chapters.filter { it.first !in order }.map { it.second }
        } else {
            chapters.map { it.second }
        }
        return sorted.normalised()
    }

    private class Frame(val id: String, val data: ByteArray)

    private class Toc(val topLevel: Boolean, val children: List<String>)

    /** Reads frames of one tag version; also used for frames embedded in CHAP/CTOC. */
    private class Frames(private val version: Int, private val globalUnsync: Boolean) {
        /** Stops at padding, a non-frame id, or a frame running past [to] (truncated or corrupt tag). */
        fun read(buf: ByteArray, from: Int, to: Int): List<Frame> {
            val out = mutableListOf<Frame>()
            var pos = from
            while (pos + FRAME_HEADER <= to && isFrameId(buf, pos)) {
                val size = frameSize(buf, pos, to)
                val start = pos + FRAME_HEADER
                val stop = start + size
                if (size < 0 || stop > to) break
                val formatFlags = buf[pos + FORMAT_FLAGS_OFFSET].toInt() and BYTE_MASK
                val data = decode(buf.copyOfRange(start, stop), formatFlags)
                if (data != null) out += Frame(buf.decodeLatin1(pos, pos + ID_BYTES), data)
                pos = stop
            }
            return out
        }

        /**
         * v2.4 sizes are syncsafe, but some writers (old iTunes) used plain integers. A high bit set in any size
         * byte means plain; otherwise prefer syncsafe unless only the plain size lands on a frame boundary.
         */
        private fun frameSize(buf: ByteArray, pos: Int, to: Int): Int {
            val plain = u32(buf, pos + ID_BYTES)
            val safe = syncsafe(buf, pos + ID_BYTES)
            val anyHighBit = (0 until INT_BYTES).any { buf[pos + ID_BYTES + it].toInt() and SYNCSAFE_HIGH_BIT != 0 }
            val plainOnly = plain != safe && !landsOnFrame(buf, pos + FRAME_HEADER + safe, to) &&
                landsOnFrame(buf, pos + FRAME_HEADER + plain, to)
            return if (version == V23 || anyHighBit || plainOnly) plain else safe
        }

        private fun landsOnFrame(buf: ByteArray, at: Int, to: Int): Boolean = when {
            at == to -> true

            at > to || at < 0 -> false

            buf[at].toInt() == 0 -> true

            // padding
            else -> at + ID_BYTES <= to && isFrameId(buf, at)
        }

        /** Strips per-frame prefixes and unsynchronisation; null for compressed/encrypted frames (skipped). */
        @Suppress("ReturnCount") // one exit per version and per skipped kind
        private fun decode(raw: ByteArray, formatFlags: Int): ByteArray? {
            var data = raw
            if (version == V23) {
                if (formatFlags and V23_COMPRESSED != 0 || formatFlags and V23_ENCRYPTED != 0) return null
                if (formatFlags and V23_GROUPED != 0) data = data.copyOfRange(1, data.size)
                return data
            }
            if (formatFlags and V24_COMPRESSED != 0 || formatFlags and V24_ENCRYPTED != 0) return null
            var skip = 0
            if (formatFlags and V24_GROUPED != 0) skip += 1
            if (formatFlags and V24_DATA_LENGTH != 0) skip += INT_BYTES
            data = data.copyOfRange(minOf(skip, data.size), data.size)
            if (globalUnsync || formatFlags and V24_UNSYNC != 0) data = deUnsync(data)
            return data
        }
    }

    /** CHAP: id\0, start ms, end ms, start offset, end offset, sub-frames. Returns (elementId, chapter). */
    @Suppress("ReturnCount") // guard clauses for truncated frames
    private fun chap(d: ByteArray, version: Int): Pair<String, Chapter>? {
        val idEnd = d.indexOfZero(0).takeIf { it >= 0 } ?: return null
        val elementId = d.decodeLatin1(0, idEnd)
        val t = idEnd + 1
        if (t + CHAP_TIMES > d.size) return null
        val startMs = u32(d, t).toLong() and U32_MASK
        val endMs = (u32(d, t + INT_BYTES).toLong() and U32_MASK).takeIf { it != U32_MASK && it > startMs }
        val sub = Frames(version, globalUnsync = false).read(d, t + CHAP_TIMES, d.size)
        val title = sub.firstOrNull { it.id == "TIT2" }?.let { text(it.data) }
        val description = sub.firstOrNull { it.id == "TIT3" }?.let { text(it.data) }
        val url = sub.firstOrNull { it.id == "WXXX" }?.let { wxxx(it.data) }
        return elementId to Chapter(
            startMs = startMs,
            endMs = endMs,
            title = title ?: elementId,
            source = ChapterSource.PUBLISHER,
            summary = description,
            url = url,
        )
    }

    /** CTOC: id\0, flags (0x02 top-level, 0x01 ordered), entry count, child ids\0..., sub-frames. */
    @Suppress("ReturnCount") // guard clauses for truncated frames
    private fun toc(d: ByteArray): Toc? {
        val idEnd = d.indexOfZero(0).takeIf { it >= 0 } ?: return null
        if (idEnd + 2 >= d.size) return null
        val flags = d[idEnd + 1].toInt()
        val count = d[idEnd + 2].toInt() and BYTE_MASK
        var pos = idEnd + 3
        val children = buildList {
            repeat(count) {
                val z = d.indexOfZero(pos).takeIf { it >= 0 } ?: return@buildList
                add(d.decodeLatin1(pos, z))
                pos = z + 1
            }
        }
        return Toc(topLevel = flags and CTOC_TOP_LEVEL != 0, children = children)
    }

    /** Text frame: encoding byte + string(s); v2.4 may hold several, null-separated: take the first. */
    private fun text(d: ByteArray): String? {
        if (d.isEmpty()) return null
        return decodeText(d[0].toInt(), d, 1).first.trim().takeIf { it.isNotEmpty() }
    }

    /** WXXX: encoding, description (encoded, terminated), URL (always ISO-8859-1). */
    private fun wxxx(d: ByteArray): String? {
        if (d.isEmpty()) return null
        val (_, next) = decodeText(d[0].toInt(), d, 1)
        return d.decodeLatin1(next, d.indexOfZero(next).takeIf { it >= 0 } ?: d.size).trim().takeIf { it.isNotEmpty() }
    }

    /** Decodes one terminated string from [from]; returns it and the index after its terminator. */
    internal fun decodeText(encoding: Int, d: ByteArray, from: Int): Pair<String, Int> = when (encoding) {
        ENC_UTF16, ENC_UTF16BE -> {
            var end = from
            while (end + 1 < d.size && !(d[end].toInt() == 0 && d[end + 1].toInt() == 0)) end += 2
            val s = utf16(d, from, minOf(end, d.size), bigEndianDefault = encoding == ENC_UTF16BE)
            s to minOf(end + 2, d.size)
        }

        else -> {
            val end = d.indexOfZero(from).takeIf { it >= 0 } ?: d.size
            val s = if (encoding == ENC_UTF8) d.decodeToString(from, end) else d.decodeLatin1(from, end)
            s to minOf(end + 1, d.size)
        }
    }

    private fun utf16(d: ByteArray, from: Int, to: Int, bigEndianDefault: Boolean): String {
        var start = from
        var bigEndian = bigEndianDefault
        if (to - start >= 2) {
            val b0 = d[start].toInt() and BYTE_MASK
            val b1 = d[start + 1].toInt() and BYTE_MASK
            if (b0 == BOM_FE && b1 == BOM_FF) {
                bigEndian = true
                start += 2
            } else if (b0 == BOM_FF && b1 == BOM_FE) {
                bigEndian = false
                start += 2
            }
        }
        val chars = CharArray((to - start) / 2) { i ->
            val hi = d[start + 2 * i].toInt() and BYTE_MASK
            val lo = d[start + 2 * i + 1].toInt() and BYTE_MASK
            (if (bigEndian) (hi shl BITS_PER_BYTE) or lo else (lo shl BITS_PER_BYTE) or hi).toChar()
        }
        return chars.concatToString()
    }

    /** Removes the 0x00 inserted after every 0xFF by unsynchronisation. */
    internal fun deUnsync(b: ByteArray): ByteArray {
        val out = ByteArray(b.size)
        var n = 0
        var i = 0
        while (i < b.size) {
            out[n++] = b[i]
            if (b[i].toInt() and BYTE_MASK == UNSYNC_FF && i + 1 < b.size && b[i + 1].toInt() == 0) i++
            i++
        }
        return out.copyOf(n)
    }

    private fun syncsafe(b: ByteArray, at: Int): Int =
        (0 until INT_BYTES).fold(0) { acc, i -> (acc shl SYNCSAFE_BITS) or (b[at + i].toInt() and SYNCSAFE_MASK) }

    private fun u32(b: ByteArray, at: Int): Int =
        (0 until INT_BYTES).fold(0) { acc, i -> (acc shl BITS_PER_BYTE) or (b[at + i].toInt() and BYTE_MASK) }

    private fun isFrameId(b: ByteArray, at: Int): Boolean = (0 until ID_BYTES).all {
        val c = (b[at + it].toInt() and BYTE_MASK).toChar()
        c in 'A'..'Z' || c in '0'..'9'
    }

    private fun ByteArray.indexOfZero(from: Int): Int = (from until size).firstOrNull { this[it].toInt() == 0 } ?: -1

    private fun ByteArray.decodeLatin1(from: Int, to: Int): String =
        CharArray(maxOf(0, to - from)) { (this[from + it].toInt() and BYTE_MASK).toChar() }.concatToString()

    private const val MAGIC = "ID3"
    private const val SIZE_OFFSET = 6
    private const val INT_BYTES = 4
    private const val ID_BYTES = 4
    private const val FORMAT_FLAGS_OFFSET = 9
    private const val V23 = 3
    private const val V24 = 4
    private const val FLAG_UNSYNC = 0x80
    private const val FLAG_EXTENDED = 0x40
    private const val FLAG_FOOTER = 0x10
    private const val FRAME_HEADER = 10
    private const val CHAP_TIMES = 16
    private const val V23_COMPRESSED = 0x80
    private const val V23_ENCRYPTED = 0x40
    private const val V23_GROUPED = 0x20
    private const val V24_GROUPED = 0x40
    private const val V24_COMPRESSED = 0x08
    private const val V24_ENCRYPTED = 0x04
    private const val V24_UNSYNC = 0x02
    private const val V24_DATA_LENGTH = 0x01
    private const val CTOC_TOP_LEVEL = 0x02
    private const val ENC_UTF16 = 1
    private const val ENC_UTF16BE = 2
    private const val ENC_UTF8 = 3
    private const val BOM_FE = 0xFE
    private const val BOM_FF = 0xFF
    private const val UNSYNC_FF = 0xFF
    private const val BYTE_MASK = 0xFF
    private const val BITS_PER_BYTE = 8
    private const val SYNCSAFE_BITS = 7
    private const val SYNCSAFE_MASK = 0x7F
    private const val SYNCSAFE_HIGH_BIT = 0x80
    private const val U32_MASK = 0xFFFFFFFFL
}
