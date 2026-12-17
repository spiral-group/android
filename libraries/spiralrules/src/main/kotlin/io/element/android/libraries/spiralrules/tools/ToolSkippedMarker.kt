/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.tools

/**
 * The cleartext event an agent sends under a message its translation Tool skipped (docs/DESIGNS/skipped-translation-marker.md): the
 * timeline draws «Not translated» from it, and every client builder names it silent so it never notifies.
 */
const val TOOL_SKIPPED_EVENT_TYPE = "com.spiral.tool.skipped"
