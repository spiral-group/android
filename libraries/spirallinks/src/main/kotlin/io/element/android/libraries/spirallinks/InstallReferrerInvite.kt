/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

/**
 * The invitation Google Play carries across the install (AD17). The referrer holds a token: never log it.
 */
object InstallReferrerInvite {
    private const val PARAMETER = "spiral_invite="
    private const val LIFETIME_SECONDS = 7L * 24 * 60 * 60

    /** The token [referrer] carries, or null. The first `spiral_invite` counts. */
    fun token(referrer: String): String? = referrer
        .split('&')
        .firstOrNull { it.startsWith(PARAMETER) }
        ?.let { percentDecode(it.removePrefix(PARAMETER)) }
        ?.takeIf(LinkGrammar::isInviteToken)

    /**
     * The token to remember, or null.
     *
     * @param referrer as Play gave it.
     * @param clickSeconds when the link was tapped; 0 when Play doesn't say, which counts as fresh, as does a time in the future.
     * @param nowSeconds the time now.
     * @param hasSession somebody is signed in already.
     * @param stored an invitation from a link opened first, which wins.
     */
    fun adopt(referrer: String, clickSeconds: Long, nowSeconds: Long, hasSession: Boolean, stored: PendingInvite?): String? {
        val isFresh = clickSeconds == 0L || clickSeconds > nowSeconds - LIFETIME_SECONDS
        return if (hasSession || stored != null || !isFresh) null else token(referrer)
    }
}
