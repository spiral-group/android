/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.binding
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask

/**
 * When a session's screens start: the voice catalog, read unless the kept one is younger than a day ([VoiceLanguageCatalog.load]),
 * so the first call after an install joins with the person's language. A read that fails waits for the next start, or the call's own.
 */
@ContributesIntoSet(SessionScope::class, binding = binding<SpiralSessionTask>())
class VoiceCatalogAtSessionStart(
    private val catalog: VoiceLanguageCatalog,
    private val matrixClient: MatrixClient,
) : SpiralSessionTask {
    override suspend fun run() {
        catalog.load(matrixClient.sessionId)
    }
}
