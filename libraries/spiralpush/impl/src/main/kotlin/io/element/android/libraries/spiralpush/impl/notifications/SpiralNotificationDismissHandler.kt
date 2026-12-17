/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.content.Intent
import dev.zacsweers.metro.Inject
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.launch
import timber.log.Timber

/** What the dismiss receiver does with its intent: only its own action, with a valid session and one of that session's tags. */
@Inject
class SpiralNotificationDismissHandler(
    private val presenter: SpiralNotificationPresenter,
    @AppCoroutineScope private val coroutineScope: CoroutineScope,
    private val dispatchers: CoroutineDispatchers,
) {
    /**
     * A dismissal of ours takes [goAsync] first and runs off the main thread; the finish it gives runs when the work ends, also when
     * it failed: a failure there is logged and never reaches the app's scope. Anything else is logged and never takes [goAsync].
     */
    @OptIn(DelicateCoroutinesApi::class)
    fun receive(intent: Intent, goAsync: () -> () -> Unit) {
        val dismissal = intent.dismissal() ?: run {
            Timber.w("A notification dismissal that isn't ours was ignored")
            return
        }
        val finish = goAsync()
        // Atomic: the broadcast finishes even when the scope is already cancelled
        coroutineScope.launch(dispatchers.io, start = CoroutineStart.ATOMIC) {
            try {
                // A refused notify or cancel must not end the app's scope, and with it the app
                runCatchingExceptions { presenter.onDismissed(dismissal.first, dismissal.second) }
                    .onFailure { Timber.w("A notification dismissal could not be counted: ${it.javaClass.simpleName}") }
            } finally {
                finish()
            }
        }
    }

    private fun Intent.dismissal(): Pair<SessionId, String>? {
        if (action != SpiralIntentFactory.ACTION_DISMISSED) return null
        val tag = getStringExtra(SpiralIntentFactory.EXTRA_TAG) ?: return null
        // Checked here, not by SessionId, which checks only in debug builds
        val sessionId = getStringExtra(SpiralIntentFactory.EXTRA_SESSION_ID)?.takeIf(MatrixPatterns::isUserId)?.let(::SessionId) ?: return null
        return (sessionId to tag).takeIf { tag.startsWith(SpiralNotificationTags.base(sessionId)) }
    }
}
