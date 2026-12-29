/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.text

import android.text.style.URLSpan

/** A link to a help line: the app's own, so it is drawn whatever stands before it, a bracket or a quote. */
class HelpLineSpan(url: String) : URLSpan(url)
