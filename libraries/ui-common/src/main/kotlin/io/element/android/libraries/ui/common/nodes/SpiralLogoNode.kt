/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.ui.common.nodes

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.node
import io.element.android.libraries.designsystem.spiral.SpiralLogoScreen

/** The wait between two screens, drawn as the screens before and after it draw theirs. */
fun spiralLogoNode(buildContext: BuildContext): Node = node(buildContext) { modifier ->
    SpiralLogoScreen(modifier = modifier)
}
