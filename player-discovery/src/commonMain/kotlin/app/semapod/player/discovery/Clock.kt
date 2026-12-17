/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.player.discovery

import kotlin.time.Clock

internal fun systemEpochSeconds(): Long = Clock.System.now().epochSeconds
