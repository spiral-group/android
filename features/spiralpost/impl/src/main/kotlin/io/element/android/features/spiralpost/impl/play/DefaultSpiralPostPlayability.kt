/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.play

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralPostPlayability
import io.element.android.features.spiralpost.host.client.SpiralPostsConnection
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import io.element.android.libraries.spiralrules.posts.SpiralPostsVerdict
import io.element.android.libraries.spiralrules.posts.SpiralWebViewPackage
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import timber.log.Timber

/**
 * [SpiralPostPlayability] from what this process can see without loading WebView (the Android version, the WebView package
 * [WebViewPackageSource] names) and `:posts`' verdict as its relay holds it. `:posts` is started by whoever plays posts (I3d), never by
 * this.
 *
 * It also tells the connection when the app leaves the foreground and comes back, so a transient failure's retry waits for a reader.
 *
 * The package is read again each time the app comes to the foreground: a WebView update kills only the processes that loaded WebView,
 * and this one never does, so a person who tapped Update and came back from the store must see the new verdict without a restart. A
 * `:posts` that refused the old WebView before loading it wasn't killed either, so it is asked to judge the new one.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultSpiralPostPlayability(
    private val connection: SpiralPostsConnection,
    foreground: AppForegroundStateService,
    private val source: WebViewPackageSource,
    @AppCoroutineScope scope: CoroutineScope,
) : SpiralPostPlayability {
    // None until read, and none again only if no read has ever succeeded: a failed read keeps what is known
    private val webView = MutableStateFlow(read(known = null))

    init {
        // A transient failure's retry binds `:posts` only while someone can see a post (I3d review, 2026-12-05)
        foreground.isInForeground.onEach(connection::setForeground).launchIn(scope)
        foreground.isInForeground
            .drop(1)
            .filter { it }
            .onEach {
                webView.value = read(known = webView.value)
                // A `:posts` that refused the WebView before loading it outlived the update: it judges the new one
                webView.value?.version?.let(connection::onWebViewVersion)
            }
            .launchIn(scope)
    }

    override val phone: StateFlow<SpiralPostFallback?> = combine(webView, connection.relay.state, ::decide)
        .stateIn(scope, SharingStarted.Eagerly, decide(webView.value, connection.relay.state.value))

    // Below the floor nothing asks for the package: posts can't run there whatever it is
    private fun read(known: SpiralWebViewPackage?): SpiralWebViewPackage? {
        if (source.sdk < SpiralPostPlay.MIN_SDK) return null
        val read = runCatchingExceptions { source.read() }
            .onFailure { Timber.w("The WebView package couldn't be read") }
            .getOrNull()
        return read ?: known
    }

    private fun decide(webView: SpiralWebViewPackage?, state: SpiralPostsRelay.State): SpiralPostFallback? {
        val posts = when (state) {
            SpiralPostsRelay.State.Off, SpiralPostsRelay.State.Connecting -> SpiralPostsVerdict.Unknown
            SpiralPostsRelay.State.Live -> SpiralPostsVerdict.Live
            is SpiralPostsRelay.State.NotLive -> when {
                state.isWebViewRefused -> SpiralPostsVerdict.WebViewRefused
                state.isTransient -> SpiralPostsVerdict.Retrying
                else -> SpiralPostsVerdict.Unavailable
            }
        }
        return SpiralPostPlay.phone(source.sdk, webView, posts)
    }
}
