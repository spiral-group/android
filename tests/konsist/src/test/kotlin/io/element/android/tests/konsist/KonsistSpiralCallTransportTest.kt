/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertWithMessage
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/**
 * The call transport is the seam (K1–K3 § 4.2): in Spiral's calls only its package imports LiveKit or LiveKit's WebRTC, so the
 * session, the registry and the screens above it work against `CallTransport` and its fakes.
 */
class KonsistSpiralCallTransportTest {
    @Test
    fun `only the transport package imports LiveKit`() {
        val files = Konsist.scopeFromDirectory("features/spiralcall/impl/src/main").files
        assertWithMessage("no files read").that(files).isNotEmpty()
        val outside = files
            .filter { it.packagee?.name != "io.element.android.features.spiralcall.impl.transport" }
            .filter { file -> file.imports.any { it.name.startsWith("io.livekit.") || it.name.startsWith("livekit.") } }
            .map { it.path }
        assertWithMessage("LiveKit imported outside impl.transport").that(outside).isEmpty()
    }
}
