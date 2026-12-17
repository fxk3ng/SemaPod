/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
// ID3v2.3 layout: field sizes and byte shifts as id3.org gives them.
@file:Suppress("MagicNumber")

package app.semapod.feature.clips.audio

import java.io.ByteArrayOutputStream

/**
 * An ID3v2.3 tag for MP3 clips: title, artist (the podcast), album (the episode), a comment with where the clip is
 * from, and the episode's link. v2.3 with UTF-16 text, which more players read than v2.4's UTF-8.
 */
object Id3 {
    fun v23(title: String?, artist: String?, album: String?, comment: String?, url: String?): ByteArray {
        val frames = ByteArrayOutputStream()
        title?.let { frames.frame("TIT2", text(it)) }
        artist?.let { frames.frame("TPE1", text(it)) }
        album?.let { frames.frame("TALB", text(it)) }
        comment?.let {
            frames.frame(
                "COMM",
                byteArrayOf(UTF16) + "und".toByteArray(Charsets.ISO_8859_1) + BOM + ZERO2 + utf16(it),
            )
        }
        url?.let { frames.frame("WXXX", byteArrayOf(LATIN1, 0) + latin1(it)) }
        val body = frames.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("ID3".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(VERSION, 0, 0))
        out.write(syncsafe(body.size))
        out.write(body)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.frame(id: String, data: ByteArray) {
        write(id.toByteArray(Charsets.ISO_8859_1))
        for (i in 0 until 4) write(data.size ushr (24 - 8 * i))
        write(byteArrayOf(0, 0))
        write(data)
    }

    private fun text(s: String) = byteArrayOf(UTF16) + utf16(s)

    private fun utf16(s: String) = BOM + s.toByteArray(Charsets.UTF_16LE)

    private fun latin1(s: String) = s.map { if (it.code in 0x20..0xFF) it.code.toByte() else '?'.code.toByte() }
        .toByteArray()

    private fun syncsafe(n: Int) = ByteArray(4) { ((n ushr (21 - 7 * it)) and SEVEN).toByte() }

    private const val VERSION: Byte = 3
    private const val LATIN1: Byte = 0
    private const val UTF16: Byte = 1
    private const val SEVEN = 0x7F
    private val BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val ZERO2 = byteArrayOf(0, 0)
}
