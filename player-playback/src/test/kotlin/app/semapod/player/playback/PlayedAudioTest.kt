/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayedAudioTest {
    /** Answers every open with [remaining], as a source that knows (or not) what is left from the position. */
    private class Upstream(private val remaining: Long) : BaseDataSource(true) {
        private var uri: Uri? = null

        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            return remaining
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) = C.RESULT_END_OF_INPUT

        override fun getUri() = uri

        override fun close() = Unit
    }

    private fun open(played: PlayedAudio, remaining: Long, spec: DataSpec) =
        played.dataSources { Upstream(remaining) }.createDataSource().open(spec)

    private fun spec(uri: String, position: Long = 0, length: Long = C.LENGTH_UNSET.toLong(), id: Long? = 7) =
        DataSpec.Builder().setUri(uri).setPosition(position).setLength(length)
            .setKey(id?.let(PlayedAudio::keyOf)).build()

    @Test
    fun aStreamOpenedMidwayCountsWhereItStartedPlusWhatIsLeft() = runTest {
        val played = PlayedAudio()
        assertEquals(30_000_000L, open(played, 30_000_000, spec("https://example.org/a.mp3", position = 20_000_000)))
        assertEquals(OpenedAudio(50_000_000, local = false), played.observe(7).first())
    }

    @Test
    fun aDownloadedFileIsLocal() = runTest {
        val played = PlayedAudio()
        open(played, 1_000, spec("file:///data/a.mp3"))
        assertEquals(OpenedAudio(1_000, local = true), played.observe(7).first())
    }

    @Test
    fun unknownLengthsBoundedReadsAndForeignItemsAreNotRecorded() = runTest {
        val played = PlayedAudio()
        open(played, C.LENGTH_UNSET.toLong(), spec("https://example.org/a.mp3"))
        open(played, 4_096, spec("https://example.org/a.mp3", length = 4_096))
        open(played, 1_000, spec("https://example.org/b.mp3", id = null))
        assertNull(played.observe(7).first())
        assertNull(PlayedAudio.idOf("other-7"))
    }
}
