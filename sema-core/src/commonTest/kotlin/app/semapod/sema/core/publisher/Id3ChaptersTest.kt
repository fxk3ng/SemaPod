/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.core.publisher

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Id3ChaptersTest {
    @Test
    fun v23ChaptersInTocOrderWithTitlesAndUrl() {
        val tag = Id3Builder(version = 3).apply {
            frame("TIT2", text(LATIN1, "Episode"))
            // Written out of order on purpose: CTOC defines the order.
            frame("CHAP", chap("ch2", 60_000, 120_000, frame("TIT2", text(LATIN1, "Main topic"))))
            frame(
                "CHAP",
                chap(
                    "ch1",
                    0,
                    60_000,
                    frame("TIT2", text(UTF16, "Intro – hallo")),
                    frame("WXXX", byteArrayOf(LATIN1.toByte(), 0) + "https://example.org/a".encodeToByteArray()),
                ),
            )
            frame("CTOC", ctoc("toc", topLevel = true, "ch1", "ch2"))
        }.build()

        val chapters = Id3Chapters.parse(tag)

        assertEquals(listOf("Intro – hallo", "Main topic"), chapters.map { it.title })
        assertEquals(listOf(0L, 60_000L), chapters.map { it.startMs })
        assertEquals(listOf(60_000L, 120_000L), chapters.map { it.endMs })
        assertEquals("https://example.org/a", chapters[0].url)
        assertTrue(chapters.all { it.source == ChapterSource.PUBLISHER })
    }

    @Test
    fun v24SyncsafeSizesUtf8AndOpenEnd() {
        val tag = Id3Builder(version = 4).apply {
            frame("CHAP", chap("a", 0, 0xFFFFFFFF.toInt(), frame("TIT2", text(UTF8, "Grüße"))))
            frame("CHAP", chap("b", 300_000, 0xFFFFFFFF.toInt(), frame("TIT2", text(UTF8, "Ende"))))
        }.build()

        val chapters = Id3Chapters.parse(tag)

        assertEquals(listOf("Grüße", "Ende"), chapters.map { it.title })
        assertEquals(300_000L, chapters[0].endMs) // 0xFFFFFFFF = unset → closed by the next start
        assertNull(chapters[1].endMs)
    }

    @Test
    fun v24FrameSizesWrittenAsPlainIntegers() {
        // A CHAP body > 127 bytes makes plain and syncsafe sizes differ.
        val longTitle = "x".repeat(200)
        val tag = Id3Builder(version = 4, plainV24FrameSizes = true).apply {
            frame("CHAP", chap("a", 0, 1_000, frame("TIT2", text(LATIN1, longTitle))))
            frame("CHAP", chap("b", 1_000, 2_000, frame("TIT2", text(LATIN1, "second"))))
        }.build()

        assertEquals(listOf(longTitle, "second"), Id3Chapters.parse(tag).map { it.title })
    }

    @Test
    fun v23TagUnsynchronisation() {
        // 0xFF bytes in the start time get a 0x00 stuffed after them when the tag is unsynchronised.
        val tag = Id3Builder(version = 3, unsync = true).apply {
            frame("CHAP", chap("a", 0x00FF00FF, 0x01000000, frame("TIT2", text(LATIN1, "stuffed"))))
        }.build()

        val chapters = Id3Chapters.parse(tag)

        assertEquals(1, chapters.size)
        assertEquals(0x00FF00FFL, chapters[0].startMs)
        assertEquals("stuffed", chapters[0].title)
    }

    @Test
    fun noTagOrOldVersionGivesNothing() {
        assertNull(Id3Chapters.tagSize("RIFF0000000000".encodeToByteArray()))
        assertEquals(emptyList(), Id3Chapters.parse(byteArrayOf(0x49, 0x44, 0x33, 2, 0, 0, 0, 0, 0, 0)))
    }

    @Test
    fun tagSizeIncludesHeader() {
        val tag = Id3Builder(version = 4).apply { frame("TIT2", text(LATIN1, "t")) }.build()
        assertEquals(tag.size, Id3Chapters.tagSize(tag.copyOf(Id3Chapters.HEADER_BYTES)))
    }

    @Test
    fun deUnsyncOnlyDropsStuffedZeros() {
        val raw = byteArrayOf(0xFF.toByte(), 0, 0xE0.toByte(), 0, 0xFF.toByte(), 0)
        assertEquals(listOf(0xFF, 0xE0, 0, 0xFF), Id3Chapters.deUnsync(raw).map { it.toInt() and 0xFF })
    }

    private companion object {
        const val LATIN1 = 0
        const val UTF16 = 1
        const val UTF8 = 3
    }
}

/** Builds ID3v2.3/2.4 tags byte by byte for tests. */
internal class Id3Builder(
    private val version: Int,
    private val unsync: Boolean = false,
    private val plainV24FrameSizes: Boolean = false,
) {
    private val frames = mutableListOf<ByteArray>()

    fun frame(id: String, body: ByteArray): ByteArray {
        val size = if (version == 4 && !plainV24FrameSizes) syncsafe(body.size) else u32(body.size)
        val f = id.encodeToByteArray() + size + byteArrayOf(0, 0) + body
        frames += f
        return f
    }

    /** Sub-frames passed in were also appended to the top level by [frame]; take them back out. */
    fun chap(id: String, startMs: Int, endMs: Int, vararg sub: ByteArray): ByteArray {
        sub.forEach { s -> frames.removeAll { it === s } }
        return id.encodeToByteArray() + 0 + u32(startMs) + u32(endMs) + u32(-1) + u32(-1) +
            sub.fold(ByteArray(0)) { a, b -> a + b }
    }

    fun ctoc(id: String, topLevel: Boolean, vararg children: String): ByteArray {
        val flags = (if (topLevel) 0x02 else 0) or 0x01
        return id.encodeToByteArray() + 0 + byteArrayOf(flags.toByte(), children.size.toByte()) +
            children.fold(ByteArray(0)) { a, c -> a + c.encodeToByteArray() + 0 }
    }

    fun text(encoding: Int, s: String): ByteArray = byteArrayOf(encoding.toByte()) + when (encoding) {
        1 -> byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            s.flatMap { listOf(it.code.toByte(), (it.code shr 8).toByte()) }

        3 -> s.encodeToByteArray()

        else -> s.map { it.code.toByte() }.toByteArray()
    }

    fun build(): ByteArray {
        var body = frames.fold(ByteArray(0)) { a, b -> a + b } + ByteArray(PADDING)
        if (unsync) body = stuff(body)
        val flags = if (unsync) 0x80 else 0
        return byteArrayOf(0x49, 0x44, 0x33, version.toByte(), 0, flags.toByte()) + syncsafe(body.size) + body
    }

    private fun stuff(b: ByteArray): ByteArray = buildList {
        b.forEachIndexed { i, x ->
            add(x)
            if (x.toInt() and 0xFF == 0xFF && needsStuffing(b.getOrNull(i + 1)?.toInt()?.and(0xFF))) add(0)
        }
    }.toByteArray()

    /** Spec: a 0x00 goes after 0xFF when the next byte would look like a sync (≥ 0xE0) or is 0x00 or the end. */
    private fun needsStuffing(next: Int?) = next == null || next == 0 || next >= 0xE0

    private operator fun ByteArray.plus(b: Int): ByteArray = this + byteArrayOf(b.toByte())

    private fun u32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun syncsafe(v: Int) = byteArrayOf(
        (v shr 21 and 0x7F).toByte(),
        (v shr 14 and 0x7F).toByte(),
        (v shr 7 and 0x7F).toByte(),
        (v and 0x7F).toByte(),
    )

    private companion object {
        const val PADDING = 16
    }
}
