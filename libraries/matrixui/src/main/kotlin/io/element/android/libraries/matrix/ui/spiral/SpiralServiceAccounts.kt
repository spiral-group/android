/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.spiralrules.people.PeopleSearch

/** How this session's search reads a typed handle: every account lives on the session's server. */
fun MatrixClient.peopleSearch() = PeopleSearch(ownServerName = sessionId.value.substringAfter(':'))

/**
 * Whether search, suggestions and the pickers of people show [id] (operator, 2026-11-19): only a person, as Rust answers it
 * (`spiral_account_kind`). Another server's account and a string that isn't a user ID are people.
 */
fun MatrixClient.isPerson(id: String): Boolean = spiral.accountKind(id) == SpiralAccountKind.PERSON

/** [isPerson] of [userId]. */
fun MatrixClient.isPerson(userId: UserId): Boolean = isPerson(userId.value)
