/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ai.fake

import app.semapod.ai.api.EnhancerStream
import app.semapod.ai.api.LanguageTag
import app.semapod.ai.api.SpeechEnhancer

/**
 * A speech enhancer that delays by [latencyFrames] and scales by [gain] (S3-06a): output sample k is
 * input sample k − latency × gain, so tests can tell wet from dry and check the alignment. [opened] counts streams.
 */
class FakeSpeechEnhancer(
    private val latencyFrames: Int = 64,
    private val gain: Float = 0.5f,
    private val behavior: FakeBehavior = FakeBehavior("fake-enhancer"),
) : SpeechEnhancer {
    var opened = 0
        private set

    override val id get() = behavior.id
    override val tier get() = behavior.tier

    override suspend fun supports(lang: LanguageTag?) = behavior.support(lang)

    override fun open(sampleRate: Int, attenuationLimitDb: Float): EnhancerStream {
        opened++
        return Stream(latencyFrames, gain)
    }

    private class Stream(override val latencyFrames: Int, private val gain: Float) : EnhancerStream {
        private val line = FloatArray(latencyFrames.coerceAtLeast(1))
        private var at = 0

        override fun process(input: FloatArray, output: FloatArray, n: Int) {
            for (i in 0 until n) {
                if (latencyFrames == 0) {
                    output[i] = input[i] * gain
                } else {
                    output[i] = line[at] * gain
                    line[at] = input[i]
                    at = (at + 1) % latencyFrames
                }
            }
        }

        override fun reset() {
            line.fill(0f)
            at = 0
        }

        override fun close() = Unit
    }
}
