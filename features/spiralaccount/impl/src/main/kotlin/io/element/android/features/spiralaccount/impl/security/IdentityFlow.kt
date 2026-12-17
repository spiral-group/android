/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.features.links.api.IdentityPageReturns
import io.element.android.libraries.core.data.tryOrNull
import kotlinx.coroutines.CompletableDeferred
import java.net.URI
import java.net.URLDecoder

/** The identity flows of Security (W10 § 8.2, google-sign-in § 7). */
enum class IdentityFlow(
    /** The return's host: `spiral://<host>?result=…&nonce=…`. */
    val returnHost: String,
    /** New phrase shares nothing with the browser's session; Apple and Google share it on purpose (the browser's own sign-in). */
    val isEphemeral: Boolean,
) {
    NewPhrase(returnHost = "phrase-changed", isEphemeral = true),
    AddPhrase(returnHost = "phrase-changed", isEphemeral = true),
    AddApple(returnHost = "apple-linked", isEphemeral = false),
    AddGoogle(returnHost = "google-linked", isEphemeral = false),
}

/** How a flow ended; each picks one snackbar or none (W10 § 8.2's table). */
enum class IdentityFlowEnd {
    Changed,
    Linked,
    Taken,
    NoDeviceCredential,
    Failed,
    Cancelled,
}

/** `result=changed|cancelled` for a phrase, `linked|cancelled|taken` for Apple and Google; anything else is a cancel, as on iOS. */
internal fun IdentityFlow.endFor(result: String?): IdentityFlowEnd = when (this) {
    IdentityFlow.NewPhrase,
    IdentityFlow.AddPhrase -> if (result == "changed") IdentityFlowEnd.Changed else IdentityFlowEnd.Cancelled
    IdentityFlow.AddApple,
    IdentityFlow.AddGoogle -> when (result) {
        "linked" -> IdentityFlowEnd.Linked
        "taken" -> IdentityFlowEnd.Taken
        else -> IdentityFlowEnd.Cancelled
    }
}

/** A one-time link the app may open: https with a host. */
internal fun String.isOpenablePage(): Boolean = tryOrNull { URI(this) }?.let { it.scheme == "https" && !it.host.isNullOrEmpty() } == true

/** Where the open flow waits for its return. */
fun interface IdentityPageReturnsWaiter {
    /** Starts waiting for a return to [host] that carries [nonce], the flow's `return_nonce`; an earlier wait is dropped. */
    fun expect(host: String, nonce: String): IdentityPageReturn
}

/** The return the open flow waits for. */
interface IdentityPageReturn {
    /** The `result` parameter; null when the URL carried none. */
    suspend fun await(): String?

    /** The flow is over: a return that comes later is not ours any more. */
    fun close()
}

/**
 * Holds the one return the open flow waits for, by its host and its `return_nonce` (backend `2581e0b2`). App-wide, because the return comes
 * through the activity's intent. Any app can send a `spiral://` URL, so only a return carrying the flow's nonce ends it with its result,
 * once. One with no nonce or another is refused, but it still brings MainActivity (singleTask) to the front, and singleTask finishes every
 * activity above it: the Custom Tab holding the page is gone before the intent reaches the app. So the open flow rightly ends 5 s later
 * (`RETURN_AFTER_RESUME_BOUND`) as a silent cancel, rather than waiting for a page that no longer exists: a forged return can end a flow,
 * never say anything false. The nonce says where a return came from, not that its result is true: the screen re-reads the sign-in methods
 * after every flow.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<IdentityPageReturns>())
@ContributesBinding(AppScope::class, binding = binding<IdentityPageReturnsWaiter>())
class DefaultIdentityPageReturns : IdentityPageReturns, IdentityPageReturnsWaiter {
    private val lock = Any()
    private var open: Expected? = null

    private inner class Expected(val host: String, val nonce: String) : IdentityPageReturn {
        val result = CompletableDeferred<String?>()

        override suspend fun await(): String? = result.await()

        override fun close() {
            synchronized(lock) { if (open === this) open = null }
        }
    }

    override fun expect(host: String, nonce: String): IdentityPageReturn = synchronized(lock) {
        Expected(host, nonce).also { open = it }
    }

    override fun offer(uri: String): Boolean {
        val parsed = tryOrNull { URI(uri) } ?: return false
        if (parsed.scheme != SCHEME || parsed.host == null) return false
        val nonce = parsed.queryParameter("nonce")?.takeIf { it.isNotBlank() } ?: return false
        val expected = synchronized(lock) {
            open?.takeIf { it.host == parsed.host && it.nonce == nonce }?.also { open = null }
        } ?: return false
        expected.result.complete(parsed.queryParameter("result"))
        return true
    }

    /** The first [name] parameter, decoded; null when there is none or it doesn't decode. */
    private fun URI.queryParameter(name: String): String? = rawQuery.orEmpty().split('&')
        .map { it.substringBefore('=') to it.substringAfter('=', missingDelimiterValue = "") }
        .firstOrNull { (key, _) -> key == name }
        ?.let { (_, value) -> tryOrNull { URLDecoder.decode(value, Charsets.UTF_8.name()) } }

    private companion object {
        const val SCHEME = "spiral"
    }
}
