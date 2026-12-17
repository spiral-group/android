/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.permalink

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.appconfig.MatrixConfiguration
import io.element.android.libraries.matrix.api.permalink.MatrixToConverter

/**
 * Only `https://matrix.to/#/…` is a Matrix permalink (W2, § 7). Upstream also reads `/#/room/`, `/#/user/` and `/#/group/` of any host
 * and the `element://` links of the matrix.to page, so `https://evil.example/#/user/@a:spiral.md` would open a profile.
 */
@ContributesBinding(AppScope::class, replaces = [DefaultMatrixToConverter::class])
class SpiralMatrixToConverter : MatrixToConverter {
    override fun convert(uri: Uri): Uri? = uri.takeIf { it.toString().startsWith(MatrixConfiguration.MATRIX_TO_PERMALINK_BASE_URL) }
}
