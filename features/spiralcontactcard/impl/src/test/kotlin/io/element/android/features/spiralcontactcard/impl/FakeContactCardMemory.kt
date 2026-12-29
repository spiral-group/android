/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import io.element.android.libraries.matrix.api.core.SessionId

class FakeContactCardMemory(
    override var accountWritten: Boolean = false,
    override var declined: Set<SessionId> = emptySet(),
) : ContactCardMemory
