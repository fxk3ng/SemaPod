/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.mp3

/** 16-bit PCM in, MP3 frames out (S5-21). [LameEncoder] on the phone; fakes in tests. */
interface Mp3Encoder : AutoCloseable {
    val channels: Int

    /** Encodes interleaved [pcm] and returns the MP3 bytes ready so far (often fewer than one frame's worth). */
    fun encode(pcm: ShortArray): ByteArray

    /** The rest, once all PCM is in. */
    fun flush(): ByteArray

    /**
     * The Xing/Info frame with LAME's header (frame count, size, encoder delay and padding for gapless playback).
     * It goes where the encoder's first, reserved frame is; empty if the encoder has none.
     */
    fun infoFrame(): ByteArray
}
