/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.test

import io.element.android.features.spiralpost.api.SpiralPostPlayability
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import kotlinx.coroutines.flow.MutableStateFlow

class FakeSpiralPostPlayability(phone: SpiralPostFallback? = null) : SpiralPostPlayability {
    override val phone = MutableStateFlow(phone)
}
