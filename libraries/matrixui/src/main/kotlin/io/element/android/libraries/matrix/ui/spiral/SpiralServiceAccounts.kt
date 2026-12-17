/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralrules.people.PeopleSearch

/** The rules of who is a person, for this session's server: every account lives on it. */
fun MatrixClient.peopleSearch() = PeopleSearch(ownServerName = sessionId.value.substringAfter(':'))

/** False for an agent, a bridge's bot or puppet, and Spiral's own accounts (operator, 2026-11-19). */
fun MatrixClient.isPerson(userId: UserId): Boolean = !peopleSearch().isServiceAccount(userId.value)
