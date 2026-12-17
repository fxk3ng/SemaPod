/*
 * Copyright 2026 Felix Knauff
 * SPDX-License-Identifier: Apache-2.0
 */
package app.semapod.ui.setup

import app.semapod.ai.api.ModelState
import app.semapod.ui.settings.ModelRow

/** What the setup page shows: the two permissions and the models. */
internal data class SetupState(
    val notifications: Boolean,
    val microphone: Boolean,
    /** Denied for good: only Android's app settings can allow it now. */
    val microphoneBlocked: Boolean,
    val models: List<ModelRow>,
) {
    /** Something "Set up everything" would still do. */
    val pending: Boolean
        get() = !notifications || !microphone ||
            models.any { it.state == ModelState.DOWNLOADABLE && it.progress == null }
}
