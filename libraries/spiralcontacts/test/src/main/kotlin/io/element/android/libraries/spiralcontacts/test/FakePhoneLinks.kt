/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.test

import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralcontacts.api.PhoneLinkAccounts
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.spiralcontacts.api.PhoneLinkState
import io.element.android.libraries.spiralcontacts.api.PhoneLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

/** Keeps what it was asked; the test moves [state]. */
class FakePhoneLinks(
    var startResult: suspend () -> String? = { null },
    var unaskedResult: suspend () -> PhoneLinkEnd? = { null },
) : PhoneLinks {
    override val state = MutableStateFlow<PhoneLinkState>(PhoneLinkState.Idle)
    val finished = mutableListOf<String>()
    val unasked = mutableListOf<String>()
    var sentAgain = 0
        private set

    override suspend fun start(): String? = startResult()

    override fun finish(code: String) {
        finished += code
    }

    override suspend fun finishUnasked(code: String): PhoneLinkEnd? {
        unasked += code
        return unaskedResult()
    }

    override fun sendAgain() {
        sentAgain++
    }

    override fun dismiss() {
        state.value = PhoneLinkState.Idle
    }
}

class FakePhoneLinkAccounts(val byNonce: MutableMap<String, SessionId> = mutableMapOf()) : PhoneLinkAccounts {
    override suspend fun remember(sessionId: SessionId, nonce: String, sessionScope: CoroutineScope) {
        byNonce[nonce] = sessionId
    }

    override suspend fun accountOf(nonce: String): SessionId? = byNonce[nonce]
}
