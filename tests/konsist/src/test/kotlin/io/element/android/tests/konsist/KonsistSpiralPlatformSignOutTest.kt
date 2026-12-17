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
 * R1's hard requirement: Spiral's platform sync stops before every logout request. The SDK keeps its tokens after a logout and says
 * nothing of a local one, so without the stop its stream goes on telling the signed-out account's changes. `RustMatrixClient` holds the
 * sync and is the only place that asks the server to end the session (its sign-out, and the account's deletion): each of its
 * functions that does pauses the sync first, and nothing else in the app sends the SDK's logout for a session.
 */
class KonsistSpiralPlatformSignOutTest {
    private val pause = "spiralPlatform.pauseForSignOut()"

    /** The requests that end a session on the server: the SDK's logout and deactivation, and the account deletion the caller hands in. */
    private val requests = listOf("innerClient.logout()", "innerClient.deactivateAccount(", "endAccount()")

    @Test
    fun `every request that ends the session comes after the platform sync's pause`() {
        val functions = Konsist.scopeFromFile("libraries/matrix/impl/src/main/kotlin/io/element/android/libraries/matrix/impl/RustMatrixClient.kt")
            .functions()
            .filter { function -> requests.any { function.text.contains(it) } }
        assertWithMessage("no function of RustMatrixClient sends a logout request").that(functions.map { it.name })
            .containsAtLeast("logout", "logoutAfter", "deactivateAccount")
        val late = functions.filter { function ->
            val text = function.text
            val firstRequest = requests.map { text.indexOf(it) }.filter { it >= 0 }.min()
            text.indexOf(pause) !in 0 until firstRequest
        }
        assertWithMessage("a logout request without the platform sync's pause before it").that(late.map { it.name }).isEmpty()
    }

    @Test
    fun `only RustMatrixClient sends the SDK's logout for a session`() {
        val callers = Konsist.scopeFromDirectory("libraries/matrix/impl/src/main").files
            .filter { file -> Regex("""\b\w*[Cc]lient\.(logout\(\)|deactivateAccount\()""").containsMatchIn(file.text) }
            .map { it.name }
        // RustMatrixAuthenticationService signs out a client it just logged in, before any session or platform sync exists.
        assertWithMessage("the SDK's logout sent from elsewhere").that(callers)
            .containsExactly("RustMatrixClient", "RustMatrixAuthenticationService")
    }
}
