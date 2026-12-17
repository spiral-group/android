/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.platformsync.test

import io.element.android.libraries.platformsync.api.PlatformSyncEngine

/** Records what it was told, in order: `start(background)`, `start`, `stop`, `foreground(true)`, `language(uk)`, `retry`. */
class FakePlatformSyncEngine(
    val calls: MutableList<String> = mutableListOf(),
) : PlatformSyncEngine {
    override fun start(inBackground: Boolean) {
        calls += if (inBackground) "start(background)" else "start"
    }

    override fun stop() {
        calls += "stop"
    }

    override fun setForeground(isForeground: Boolean) {
        calls += "foreground($isForeground)"
    }

    override fun setLanguage(language: String?) {
        calls += "language($language)"
    }

    override fun retryNow() {
        calls += "retry"
    }
}
