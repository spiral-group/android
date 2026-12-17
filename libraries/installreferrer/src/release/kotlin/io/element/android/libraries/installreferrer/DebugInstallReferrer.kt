/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.installreferrer

import android.content.Context
import io.element.android.features.links.api.ReferrerResult

/** A release build reads only what Play says. */
@Suppress("UnusedParameter", "FunctionOnlyReturningConstant")
internal fun debugInstallReferrer(context: Context): ReferrerResult? = null
