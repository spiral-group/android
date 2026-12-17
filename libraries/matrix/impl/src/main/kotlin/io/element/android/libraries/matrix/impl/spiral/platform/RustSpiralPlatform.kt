/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.platform

import io.element.android.libraries.agents.api.core.AgentsCoreFactory
import io.element.android.libraries.agents.api.core.AgentsEffect
import io.element.android.libraries.feed.api.core.FeedCoreFactory
import io.element.android.libraries.feed.api.core.FeedEffect
import io.element.android.libraries.platformsync.api.PlatformSyncEngine
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.SpiralAgentsAnswerWriter
import org.matrix.rustcomponents.sdk.SpiralAgentsCore
import org.matrix.rustcomponents.sdk.SpiralAgentsEffect
import org.matrix.rustcomponents.sdk.SpiralAgentsOutcome
import org.matrix.rustcomponents.sdk.SpiralFeedEffect
import org.matrix.rustcomponents.sdk.SpiralPlatformConfig
import org.matrix.rustcomponents.sdk.SpiralPlatformEffects
import org.matrix.rustcomponents.sdk.SpiralPlatformSync
import org.matrix.rustcomponents.sdk.SpiralVerdict
import org.matrix.rustcomponents.sdk.TaskHandle
import timber.log.Timber
import java.util.Locale

/**
 * The SDK's platform sync of this client (R1), made when the session first asks for it: the stream and the cores of both stores.
 *
 * `RustMatrixClient` holds it, so that every sign-out stops it before the logout request ([pauseForSignOut]): the SDK keeps its tokens
 * after a logout, and the sync can't see a local one by itself. A sign-out the server refused, or an account that wasn't deleted, takes
 * up where it was ([resumeAfterFailedSignOut]). It is destroyed with the client.
 */
class RustSpiralPlatform(
    private val client: Client,
    private val me: String,
) {
    private val lock = Any()
    private val effects = Effects()
    private var sync: SpiralPlatformSync? = null
    private var opened: RustPlatformSync? = null
    private var isDestroyed = false

    // What the session asked for, so that a sign-out that didn't happen gives it back.
    private var isStarted = false
    private var isForeground = false
    private var isSigningOut = false

    /** The session's sync over [baseUrl]: the first call makes it, later ones (screens made anew) get the same. */
    fun open(baseUrl: String): RustPlatformSync = synchronized(lock) {
        check(!isDestroyed) { "The session is gone" }
        opened ?: client.spiralPlatformSync(
            config = SpiralPlatformConfig(baseUrl = baseUrl, language = Locale.getDefault().toLanguageTag(), userAgent = null),
            me = me,
            effects = effects,
        ).let { made ->
            sync = made
            RustPlatformSync(made).also { opened = it }
        }
    }

    /** Before any logout request, the account's deletion included. Nothing opens the stream again until [resumeAfterFailedSignOut]. */
    fun pauseForSignOut() = synchronized(lock) {
        isSigningOut = true
        sync?.stop()
    }

    /** The server refused the sign-out, or the account is still there: the session goes on as it was. */
    fun resumeAfterFailedSignOut() = synchronized(lock) {
        isSigningOut = false
        if (isStarted) sync?.start(inBackground = !isForeground)
    }

    fun destroy() {
        val destroyed = synchronized(lock) {
            isDestroyed = true
            opened = null
            sync.also { sync = null }
        } ?: return
        destroyed.stop()
        effects.release()
        destroyed.destroy()
    }

    /** One per client, whatever session graph asks for it. */
    inner class RustPlatformSync internal constructor(made: SpiralPlatformSync) : PlatformSyncEngine {
        // Taken now: the cores are objects of their own, which stay usable once the sync object is destroyed with the client.
        private val feed = made.feed()
        private val agents = made.agents().also { effects.agentsCore = it }

        val feedCores = FeedCoreFactory { sink ->
            // The sink first: a batch whose delivery began before the forget may still come, and its tickets are answered to nothing.
            effects.feed = sink
            feed.forget()
            RustFeedCore(feed)
        }

        val agentsCores = AgentsCoreFactory { sink ->
            effects.agents = sink
            agents.forget()
            RustAgentsCore(agents)
        }

        override fun start(inBackground: Boolean) = live { sync ->
            isStarted = true
            isForeground = !inBackground
            if (!isSigningOut) sync.start(inBackground)
        }

        override fun stop() = live { sync ->
            isStarted = false
            sync.stop()
        }

        override fun setForeground(isForeground: Boolean) = live { sync ->
            this@RustSpiralPlatform.isForeground = isForeground
            if (!isSigningOut) sync.setForeground(isForeground)
        }

        override fun setLanguage(language: String?) = live { it.setLanguage(language) }

        override fun retryNow() = live { it.retryNow() }
    }

    /** With the session's sync, under [lock]; nothing once the client is gone (the screens end after a sign-out destroyed it). */
    private inline fun live(block: (SpiralPlatformSync) -> Unit) = synchronized(lock) {
        sync?.let(block)
        Unit
    }

    /** Where the SDK's task delivers what the cores ask for: to the stores' sinks of now. It must not throw, or the batch is lost. */
    private class Effects : SpiralPlatformEffects {
        @Volatile var feed: (List<FeedEffect>) -> Unit = {}

        @Volatile var agents: (List<AgentsEffect>) -> Unit = {}

        @Volatile var agentsCore: SpiralAgentsCore? = null

        /**
         * The client is gone: the sinks let go of the last stores. The SDK's task keeps this object in UniFFI's handle map while the cores
         * live, so a sink kept here would keep the session's graph, the feed's maps and the HTTP client after every sign-out.
         */
        fun release() {
            feed = {}
            agents = {}
            agentsCore = null
        }

        override fun onFeedEffects(effects: List<SpiralFeedEffect>) = delivering("feed") { feed(effects.map { it.toEffect() }) }

        override fun onAgentsEffects(effects: List<SpiralAgentsEffect>) = delivering("Agents tab") {
            val known = effects.mapNotNull { effect ->
                effect.toEffect().also { if (it == null) answerUnknown(effect) }
            }
            if (known.isNotEmpty()) agents(known)
        }

        /** Every ticket is answered once: a read this app has no reader for fails at once. */
        private fun answerUnknown(effect: SpiralAgentsEffect) {
            if (effect !is SpiralAgentsEffect.Read) return
            agentsCore?.finish(effect.ticket, SpiralAgentsOutcome.Failed(UNKNOWN_RESOURCE), false, NoWrite)
        }

        private inline fun delivering(what: String, block: () -> Unit) {
            try {
                block()
            } catch (e: Exception) {
                Timber.tag("SpiralPlatform").e("A batch of the $what's effects broke: ${e.javaClass.simpleName}")
            }
        }
    }

    private object NoWrite : SpiralAgentsAnswerWriter {
        override fun write(verdict: SpiralVerdict) = Unit
    }

    private companion object {
        const val UNKNOWN_RESOURCE = "unknown_resource"
    }
}

/** Ends a subscription: the SDK's task stops, and the handle is freed. */
internal fun TaskHandle.closing() = AutoCloseable {
    cancel()
    destroy()
}
