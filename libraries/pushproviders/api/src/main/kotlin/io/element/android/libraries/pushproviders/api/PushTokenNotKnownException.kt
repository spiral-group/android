/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.pushproviders.api

/** The push service hasn't given this phone its token yet, so the server was asked nothing. The registration is made again as the token comes. */
class PushTokenNotKnownException(message: String) : IllegalStateException(message)
