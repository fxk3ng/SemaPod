/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.sema.dsp

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

/**
 * Tells [processor] the media time of the first buffer after a flush. DefaultAudioSink (1.11.1) flushes its
 * processors with position 0 on a seek; the presentation time of the next buffer, less the stream offset, is the
 * position the processor's frame count starts from. A new stream's own flush carries the right position anyway.
 */
@UnstableApi
class AnchoringAudioSink(sink: AudioSink, private val processor: LoudnessProcessor) : ForwardingAudioSink(sink) {
    private var offsetUs = 0L
    private var pending = true

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        offsetUs = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun flush() {
        super.flush()
        pending = true
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (pending) {
            processor.anchor(presentationTimeUs - offsetUs)
            pending = false
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }
}
