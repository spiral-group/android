/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.lookup

import kotlinx.coroutines.flow.MutableStateFlow

class FakeContactsWords(accepted: Boolean = true) : ContactsWords {
    override val wereAccepted = MutableStateFlow(accepted)

    override suspend fun accept() {
        wereAccepted.value = true
    }
}
