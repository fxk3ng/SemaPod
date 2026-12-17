/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.mp3

import java.io.File
import java.io.RandomAccessFile

/**
 * An MP3 file (S5-21): the ID3 tag, then the encoder's frames; at [close] the rest of the frames and the Info frame
 * written over the first, reserved one, so players know the length and the encoder delay. Owns [encoder].
 */
class Mp3FileWriter(file: File, id3: ByteArray, private val encoder: Mp3Encoder) : AutoCloseable {
    private val out = RandomAccessFile(file, "rw").apply {
        setLength(0)
        write(id3)
    }
    private val audioStart = id3.size.toLong()
    private var closed = false

    fun write(pcm: ShortArray) {
        out.write(encoder.encode(pcm))
    }

    /** Finishes the file. [abandon] skips the flush (the file is being thrown away). */
    fun close(abandon: Boolean) {
        if (closed) return
        closed = true
        try {
            if (!abandon) {
                out.write(encoder.flush())
                val info = encoder.infoFrame()
                if (info.isNotEmpty() && out.length() >= audioStart + info.size) {
                    out.seek(audioStart)
                    out.write(info)
                }
            }
        } finally {
            out.close()
            encoder.close()
        }
    }

    override fun close() = close(abandon = false)
}
