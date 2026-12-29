/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.fixtures.fakes

import io.element.android.libraries.matrix.impl.fixtures.factories.anEventTimelineItemDebugInfo
import org.matrix.rustcomponents.sdk.EventTimelineItemDebugInfo
import org.matrix.rustcomponents.sdk.LazyTimelineItemProvider
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.SendHandle
import org.matrix.rustcomponents.sdk.ShieldState

class FakeFfiLazyTimelineItemProvider(
    private val debugInfo: EventTimelineItemDebugInfo = anEventTimelineItemDebugInfo(),
    private val shieldsState: ShieldState = ShieldState.None,
    private val sendHandle: SendHandle? = null, // AGENT-PLATFORM
    private val strictShieldsState: ShieldState = shieldsState, // AGENT-PLATFORM: what a strict read sees, the weaker problems too
    private val cameInClear: Boolean = false, // AGENT-PLATFORM: the event reached this device without encryption
) : LazyTimelineItemProvider(NoHandle) {
    override fun getShields(strict: Boolean) = if (strict) strictShieldsState else shieldsState // AGENT-PLATFORM
    override fun debugInfo() = debugInfo
    override fun getSendHandle(): SendHandle? = sendHandle // AGENT-PLATFORM
    override fun cameInClear() = cameInClear // AGENT-PLATFORM
}
