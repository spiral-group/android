/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.test

import io.element.android.libraries.spiralcontacts.api.PhoneBookChanges
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/** The phone book's change notices, sent by the test; [observers] counts who listens, as the content observer would be registered. */
class FakePhoneBookChanges : PhoneBookChanges {
    private val notices = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    val observers get() = notices.subscriptionCount.value

    fun change() {
        check(notices.tryEmit(Unit))
    }

    override fun changes(): Flow<Unit> = notices
}
