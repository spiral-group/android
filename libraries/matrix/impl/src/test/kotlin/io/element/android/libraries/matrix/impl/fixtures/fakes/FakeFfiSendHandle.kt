/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.SendHandle

class FakeFfiSendHandle : SendHandle(NoHandle) {
    override suspend fun abort(reason: String?): Boolean = true
    override suspend fun tryResend() = Unit
}
