/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.view.Display
import io.element.android.features.spiralpost.host.client.SpiralPostsConnection
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.impl.spiral.posts.RustSpiralPostBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * A main process of its own (`:client`) for the test of the main process dying: it binds `:posts` and plays a post there, and the test
 * kills it.
 */
class SpiralPostsTestClientService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder {
        val connection = SpiralPostsConnection(this, scope, RustSpiralPostBridge(), CoroutineDispatchers.Default)
        connection.connect()
        scope.launch {
            if (!connection.awaitLive()) return@launch
            connection.relay.open(0, SpiralPostOpen(Display.DEFAULT_DISPLAY, 400, 300, false, null, 0xFFF2F2F7.toInt()))
            val source = "export default function App() { return <div>client</div>; }"
            val binding = SpiralPostsRelay.Binding(SpiralPostsTestSession(), SpiralPostsTestInstance(), testArtifact(source), "1.3", "c", "@c:x", "en", 1f)
            connection.relay.mount(0, binding)
        }
        return Binder()
    }
}
