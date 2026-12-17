/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.impl.spiral

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralrules.people.SpiralAgentId

/** Block is offered to a person at once; to an agent once whose it is is read (W10 § 7.4), `null` until then. */
internal fun blockOfferBeforeRead(userId: UserId): Boolean? = if (SpiralAgentId.kind(userId.value) == null) true else null
