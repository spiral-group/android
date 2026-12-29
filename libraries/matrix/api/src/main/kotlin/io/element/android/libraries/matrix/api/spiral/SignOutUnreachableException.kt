/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

/**
 * The sign-out the person asked for wasn't begun: the server can't be reached, so it couldn't be told, and the device would stay in the
 * account's list. A server that answers and refuses isn't this. The person chooses whether to leave all the same.
 */
class SignOutUnreachableException : Exception("The server can't be reached before the sign-out")
