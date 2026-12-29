/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.platformsync.impl

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import timber.log.Timber

/** The network the phone sends by now. */
interface DefaultNetwork {
    /**
     * Its handle, the one there already first. Another one comes after a time with none, and when another network takes over with no gap (from
     * Wi-Fi to mobile data), which `NetworkMonitor` doesn't tell, as it says only whether there is a network. Under a VPN it is the VPN, and
     * nothing is told of what is under it.
     */
    val handles: Flow<Long>
}

@ContributesBinding(AppScope::class)
class AndroidDefaultNetwork(
    @ApplicationContext private val context: Context,
) : DefaultNetwork {
    override val handles: Flow<Long> = callbackFlow {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(network.networkHandle)
            }
        }
        // The system refuses an app that holds too many callbacks: the stream then finds a dead network by its silence
        val isRegistered = runCatchingExceptions { manager.registerDefaultNetworkCallback(callback) }
            .onFailure { Timber.w("The phone's network isn't followed: %s", it.javaClass.simpleName) }
            .isSuccess
        awaitClose { if (isRegistered) manager.unregisterNetworkCallback(callback) }
    }.conflate()
}
