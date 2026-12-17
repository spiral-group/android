/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.spiral

/**
 * Runs while a person is in the app with this session: started with the session's screens, cancelled when the last of them goes, and
 * started again with the next (`SpiralSessionEnterpriseService`). Contributed into the session's set of them.
 *
 * A task keeps its state in its session-scoped object, so a run started again goes on from it; a write in flight runs in `NonCancellable`.
 * It handles its own failures: one that escapes is logged and ends only that task.
 */
fun interface SpiralSessionTask {
    suspend fun run()
}
