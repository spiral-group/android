/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.deeplink.impl

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.androidutils.text.urlDecoded
import io.element.android.libraries.androidutils.text.urlEncoded
import io.element.android.libraries.deeplink.api.DeeplinkData
import io.element.android.libraries.deeplink.api.SpiralDeepLinkCreator
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralTarget

/** `elementx://spiral/<session>/<approval|verification|post>/<id>`, `…/<session>/notices`, or `…/<session>` alone. */
internal const val SPIRAL_HOST = "spiral"

private const val APPROVAL = "approval"
private const val VERIFICATION = "verification"
private const val POST = "post"
private const val NOTICES = "notices"
private const val ACTIVITY = "activity"

@ContributesBinding(AppScope::class)
class DefaultSpiralDeepLinkCreator : SpiralDeepLinkCreator {
    override fun create(sessionId: SessionId, target: SpiralTarget?): String = buildString {
        append("$SCHEME://$SPIRAL_HOST/")
        append(sessionId.value.urlEncoded())
        when (target) {
            is SpiralTarget.Approval -> append("/$APPROVAL/${target.id.urlEncoded()}")
            is SpiralTarget.Verification -> append("/$VERIFICATION/${target.id.urlEncoded()}")
            is SpiralTarget.Post -> append("/$POST/${target.id.urlEncoded()}")
            SpiralTarget.Notices -> append("/$NOTICES")
            SpiralTarget.Activity -> append("/$ACTIVITY")
            null -> Unit
        }
    }
}

/** A part that is missing, blank or unknown opens the app as it was in that session; no session, nothing. */
internal fun Uri.toSpiralDeeplinkData(): DeeplinkData? {
    val parts = encodedPath.orEmpty().split("/").drop(1).map { it.urlDecoded() }
    // Any app can send this link (MainActivity is exported, security baseline F5): an id that isn't an MXID drops it, in every build
    val sessionId = parts.getOrNull(0)?.takeIf(MatrixPatterns::isUserId)?.let(::SessionId) ?: return null
    val id = parts.getOrNull(2)?.takeIf { it.isNotBlank() }
    val target = when (parts.getOrNull(1)) {
        APPROVAL -> id?.let(SpiralTarget::Approval)
        VERIFICATION -> id?.let(SpiralTarget::Verification)
        POST -> id?.let(SpiralTarget::Post)
        NOTICES -> SpiralTarget.Notices
        ACTIVITY -> SpiralTarget.Activity
        else -> null
    }
    return DeeplinkData.Spiral(sessionId, target)
}
