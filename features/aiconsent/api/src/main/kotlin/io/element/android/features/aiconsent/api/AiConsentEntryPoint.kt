/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.api

import androidx.annotation.StringRes
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import io.element.android.libraries.architecture.FeatureEntryPoint

/**
 * The question about third-party AI, as a page of the first run or a cover over the app. It has no way back: it ends when
 * [AiConsentService.requirement] stops being [AiConsentRequirement.Required], which the answer does.
 */
interface AiConsentEntryPoint : FeatureEntryPoint {
    fun createNode(parentNode: Node, buildContext: BuildContext): Node

    /**
     * The same question over a room tool's arm (operator, 2026-12-03: «Питати перед увімкненням»), with one line naming [toolName] on
     * top. Allow records the grant; «Not now» and Back record nothing and leave the tool off. Either way [callback] hears it once.
     */
    fun createToolNode(parentNode: Node, buildContext: BuildContext, @StringRes toolName: Int, callback: ToolCallback): Node

    fun interface ToolCallback : Plugin {
        /** True once the grant is recorded on the server; false for «Not now» or Back, where nothing is. */
        fun onAnswered(isAllowed: Boolean)
    }
}
