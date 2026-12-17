/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.deeplink.impl

import android.content.Intent
import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.androidutils.text.urlDecoded
import io.element.android.libraries.deeplink.api.DeeplinkData
import io.element.android.libraries.deeplink.api.DeeplinkParser
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.ThreadId

@ContributesBinding(AppScope::class)
class DefaultDeeplinkParser : DeeplinkParser {
    override fun getFromIntent(intent: Intent): DeeplinkData? {
        return intent
            .takeIf { it.action == Intent.ACTION_VIEW }
            ?.data
            ?.toDeeplinkData()
    }

    private fun Uri.toDeeplinkData(): DeeplinkData? {
        if (scheme != SCHEME) return null
        if (host == SPIRAL_HOST) return toSpiralDeeplinkData() // AGENT-PLATFORM: a direct notification's tap (A13 § 8)
        if (host != HOST) return null
        val pathBits = encodedPath.orEmpty().split("/").drop(1).map { it.urlDecoded() }
        // AGENT-PLATFORM: security baseline F5. MainActivity is exported, so any app can send this link: an id that isn't one drops the
        // link in every build (upstream built them unchecked, and a debug build crashed on one).
        val sessionId = pathBits.elementAtOrNull(0)?.takeIf(MatrixPatterns::isUserId)?.let(::SessionId) ?: return null

        return when (val screenPathComponent = pathBits.elementAtOrNull(1)) {
            null -> DeeplinkData.Root(sessionId)
            else -> {
                val roomId = screenPathComponent.takeIf(MatrixPatterns::isRoomId)?.let(::RoomId) ?: return null // AGENT-PLATFORM: F5
                val threadId = pathBits.elementAtOrNull(2)?.takeIf { it.isNotBlank() }
                    ?.let { if (MatrixPatterns.isThreadId(it)) ThreadId(it) else return null } // AGENT-PLATFORM: F5
                val eventId = pathBits.elementAtOrNull(3)?.takeIf { it.isNotBlank() }
                    ?.let { if (MatrixPatterns.isEventId(it)) EventId(it) else return null } // AGENT-PLATFORM: F5
                DeeplinkData.Room(sessionId, roomId, threadId, eventId)
            }
        }
    }
}
