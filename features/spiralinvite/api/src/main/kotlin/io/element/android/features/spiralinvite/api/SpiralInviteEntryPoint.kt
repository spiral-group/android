/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.api

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import io.element.android.libraries.architecture.FeatureEntryPoint
import io.element.android.libraries.matrix.api.core.UserId

/** Invite to Spiral (W5 § 14, A16-6): the person's own link, who invited them, and who came by it. */
interface SpiralInviteEntryPoint : FeatureEntryPoint {
    fun createNode(parentNode: Node, buildContext: BuildContext, callback: Callback): Node

    interface Callback : Plugin {
        /** A person of the chain was tapped: their profile. */
        fun openUser(userId: UserId)
    }
}
