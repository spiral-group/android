/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import androidx.annotation.StringRes
import androidx.lifecycle.Lifecycle
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralaccount.impl.owner.DeviceOwnerCheck
import io.element.android.features.spiralaccount.impl.owner.IdentityPageOpener
import io.element.android.features.spiralaccount.impl.owner.OwnerCheck
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.map
import io.element.android.libraries.agentplatform.api.toResult
import io.element.android.libraries.di.SessionScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** After the owner check, the app must be in front again within this, or the flow is cancelled (W10 § 8.2, as iOS waits for its scene). */
internal val RESUME_AFTER_CHECK_BOUND: Duration = 10.seconds

/** Back from the page with no result within this: the tab was closed, which nobody reports (W10 § 8.2). */
internal val RETURN_AFTER_RESUME_BOUND: Duration = 5.seconds

/**
 * The page's link lives 15 minutes (`AppleLinkResponse`, `GoogleLinkResponse`): a flow still open after that can't end well, also when the activity never left
 * the front (split screen, a tab beside the app), where no return to the app ever starts the 5 s above.
 */
internal val PAGE_OPEN_BOUND: Duration = 15.minutes

/** The one-time page and the `nonce` its return to the app carries (`return_nonce`, backend `2581e0b2`). */
private class IdentityPageLink(val url: String, val returnNonce: String)

/** What a flow needs from the screen it runs on. */
class IdentityFlowUi(
    val lifecycle: StateFlow<Lifecycle.State>,
    val ownerCheck: DeviceOwnerCheck,
    val opener: IdentityPageOpener,
)

/**
 * Runs one identity flow at a time (W10 § 8.2): the owner check, the app back in front, the one-time link (asked after the check, as it is
 * short-lived), the page, its return.
 *
 * The person going to the background before the page opens cancels the flow, and the page never opens by itself when the app comes back;
 * the owner check itself may stop the activity (the credential screen is the system's), so it doesn't count while the check runs.
 */
@SingleIn(SessionScope::class)
@Inject
class IdentityFlowRunner(
    private val client: AgentPlatformClient,
    private val returns: IdentityPageReturnsWaiter,
) {
    private val oneAtATime = Mutex()

    /** Null when another flow is open: this one doesn't start. */
    suspend fun run(flow: IdentityFlow, @StringRes reason: Int, ui: IdentityFlowUi): IdentityFlowEnd? {
        if (!oneAtATime.tryLock()) return null
        try {
            return runOne(flow, reason, ui).also { Timber.i("Identity flow $flow ended: $it") }
        } finally {
            oneAtATime.unlock()
        }
    }

    private suspend fun runOne(flow: IdentityFlow, @StringRes reason: Int, ui: IdentityFlowUi): IdentityFlowEnd {
        when (ui.ownerCheck.check(reason)) {
            OwnerCheck.NoDeviceCredential -> return IdentityFlowEnd.NoDeviceCredential
            OwnerCheck.Cancelled -> return IdentityFlowEnd.Cancelled
            OwnerCheck.Passed -> Unit
        }
        withTimeoutOrNull(RESUME_AFTER_CHECK_BOUND) { ui.lifecycle.first { it == Lifecycle.State.RESUMED } }
            ?: return IdentityFlowEnd.Cancelled
        // Going to the background while the link is asked for cancels; the link isn't used then
        val link = untilStopped(ui.lifecycle) { requestLink(flow) } ?: return IdentityFlowEnd.Cancelled
        val page = link.getOrNull() ?: return IdentityFlowEnd.Failed
        if (!page.url.isOpenablePage()) return IdentityFlowEnd.Failed.also { Timber.w("The identity page's link isn't https") }
        // Without its nonce no return could be told from a forged one, and the flow could only end by timing out
        if (page.returnNonce.isBlank()) return IdentityFlowEnd.Failed.also { Timber.w("The identity page's link came without a return nonce") }
        if (ui.lifecycle.value != Lifecycle.State.RESUMED) return IdentityFlowEnd.Cancelled
        val expected = returns.expect(flow.returnHost, page.returnNonce)
        try {
            if (!ui.opener.open(page.url, ephemeral = flow.isEphemeral)) return IdentityFlowEnd.Failed
            return coroutineScope {
                val returned = async { flow.endFor(expected.await()) }
                val tooLong = async {
                    delay(PAGE_OPEN_BOUND)
                    IdentityFlowEnd.Cancelled
                }
                val closed = async {
                    ui.lifecycle.first { it != Lifecycle.State.RESUMED }
                    ui.lifecycle.first { it == Lifecycle.State.RESUMED }
                    delay(RETURN_AFTER_RESUME_BOUND)
                    IdentityFlowEnd.Cancelled
                }
                select {
                    returned.onAwait { it }
                    closed.onAwait { it }
                    tooLong.onAwait { it }
                }.also {
                    returned.cancel()
                    closed.cancel()
                    tooLong.cancel()
                }
            }
        } finally {
            // A result that comes later finds no flow and does nothing
            expected.close()
        }
    }

    private suspend fun requestLink(flow: IdentityFlow): Result<IdentityPageLink> {
        val answer = when (flow) {
            IdentityFlow.NewPhrase,
            IdentityFlow.AddPhrase -> client.me.createPhraseReset().map { IdentityPageLink(it.url, it.returnNonce) }
            IdentityFlow.AddApple -> client.me.createAppleLink().map { IdentityPageLink(it.url, it.returnNonce) }
            IdentityFlow.AddGoogle -> client.me.createGoogleLink().map { IdentityPageLink(it.url, it.returnNonce) }
        }
        answer.errorOrNull()?.let { Timber.w("No identity page link: ${it.message}") }
        return answer.toResult()
    }

    /** [block]'s answer, or null when the activity stopped first. */
    private suspend fun <T> untilStopped(lifecycle: StateFlow<Lifecycle.State>, block: suspend () -> T): T? = coroutineScope {
        val work = async { block() }
        val stopped = async { lifecycle.first { !it.isAtLeast(Lifecycle.State.STARTED) } }
        select {
            work.onAwait { it }
            stopped.onAwait { null }
        }.also {
            work.cancel()
            stopped.cancel()
        }
    }
}
