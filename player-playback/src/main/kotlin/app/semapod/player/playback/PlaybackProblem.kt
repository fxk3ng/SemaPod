/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.playback

import androidx.media3.common.PlaybackException

/**
 * Why playback stopped, in the listener's terms (S5-02). The UI words each one; Media3's codes are grouped by
 * thousands (1xxx misc, 2xxx I/O, 3xxx parsing, 4xxx decoding, 5xxx audio output, 6xxx DRM).
 */
enum class PlaybackProblem {
    /** No connection, or it timed out: [ResumeOnNetwork] tries again once a network is up. */
    OFFLINE,

    /** The server refused the file (HTTP error, gone, wrong type) or a local file vanished. */
    UNAVAILABLE,

    /** The file isn't audio this phone can decode. */
    UNPLAYABLE,

    OTHER,
    ;

    companion object {
        private const val PARSING = 3000
        private const val OUTPUT_END = 5999

        fun of(errorCode: Int): PlaybackProblem = when (errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_TIMEOUT,
            -> OFFLINE

            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            -> UNAVAILABLE

            in PARSING..OUTPUT_END -> UNPLAYABLE

            else -> OTHER
        }
    }
}
