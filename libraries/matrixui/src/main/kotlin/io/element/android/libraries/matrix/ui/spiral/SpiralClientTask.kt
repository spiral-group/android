/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

import io.element.android.libraries.matrix.api.MatrixClient

/**
 * What an account does as soon as it is open in this process, with a screen or without one: a push, a worker and a sign-in open it too.
 * Contributed into the app's set of them. [SpiralSessionTask] is for what needs a person in the app.
 */
fun interface SpiralClientTask {
    /** [matrixClient] was just opened. Nothing here blocks: what takes time goes into the client's own scope. */
    fun onClientOpened(matrixClient: MatrixClient)
}
