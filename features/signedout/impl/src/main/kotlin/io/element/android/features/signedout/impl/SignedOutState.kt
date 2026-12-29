/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.signedout.impl

import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.user.MatrixUser

data class SignedOutState(
    val signedOutMatrixUser: MatrixUser,
    val submitAction: AsyncAction<Unit>,
    val eventSink: (SignedOutEvent) -> Unit,
    // AGENT-PLATFORM: the session ended with a deletion of the account this device started (A16-5); null until known
    val isAccountDeletion: Boolean?,
)
