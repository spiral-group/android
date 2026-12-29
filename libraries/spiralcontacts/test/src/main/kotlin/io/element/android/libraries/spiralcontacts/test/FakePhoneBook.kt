/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.test

import io.element.android.libraries.spiralcontacts.api.PhoneBook
import io.element.android.libraries.spiralcontacts.api.PhoneBookNumber

class FakePhoneBook(
    var canRead: Boolean = true,
    var numbersResult: () -> Result<List<PhoneBookNumber>> = { Result.success(emptyList()) },
) : PhoneBook {
    var reads = 0
        private set

    override fun canRead(): Boolean = canRead

    override suspend fun numbers(): Result<List<PhoneBookNumber>> {
        reads++
        return numbersResult()
    }
}
