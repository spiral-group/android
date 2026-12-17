/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.platformsync.api

import androidx.compose.runtime.Immutable

/** The line at the top of the screens that follow the platform: the SDK's platform sync says which (R1). */
@Immutable
enum class SyncLine { Updating, NoConnection }
