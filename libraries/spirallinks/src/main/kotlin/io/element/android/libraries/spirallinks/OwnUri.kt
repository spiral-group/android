/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

/** Whether a URI is this build's own, and what becomes of one that [SpiralLinks.parse] refuses (W2, § 5.5). */
enum class OwnUri {
    /** Somebody else's: opened as any other. */
    None,

    /** An https URL on our host: refused, it goes to a named browser. A plain view intent would come straight back to the app. */
    Web,

    /** A `spiral:` URL: refused, it is ignored. */
    Scheme,
}
