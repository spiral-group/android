/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

/**
 * The parts of a link, as `links.rs` and `invites-core.ts` have them on the server. The expressions match whole values only.
 */
internal object LinkGrammar {
    private val userLocalpart = Regex("[a-z0-9._=-]{1,255}")
    private val opaqueLocalpart = Regex("[A-Za-z0-9_-]{1,255}")
    private val inviteToken = Regex("[A-Za-z0-9_-]{4,64}")

    // The code and the nonce of the phone page: 32 bytes each (API.md). A forged link of another shape costs none of the account's ten tries
    private val phoneCode = Regex("[A-Za-z0-9_-]{43}")
    private val templateId = Regex("[a-z0-9]+(-[a-z0-9]+)*")

    // Not UUID.fromString, which also takes "1-1-1-1-1".
    private val feedPostId = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

    private const val MAX_TEMPLATE_ID_LENGTH = 64

    fun isUserLocalpart(value: String) = userLocalpart.matches(value)
    fun isAliasLocalpart(value: String) = userLocalpart.matches(value)
    fun isRoomLocalpart(value: String) = opaqueLocalpart.matches(value)
    fun isEventLocalpart(value: String) = opaqueLocalpart.matches(value)
    fun isInviteToken(value: String) = inviteToken.matches(value)
    fun isPhoneCode(value: String) = phoneCode.matches(value)

    // The length comes first: the expression may backtrack on a long value.
    fun isTemplateId(value: String) = value.length <= MAX_TEMPLATE_ID_LENGTH && templateId.matches(value)
    fun isFeedPostId(value: String) = feedPostId.matches(value)
}
