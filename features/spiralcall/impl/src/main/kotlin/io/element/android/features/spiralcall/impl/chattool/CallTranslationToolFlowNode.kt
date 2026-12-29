/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.annotations.ContributesNode
import io.element.android.features.aiconsent.api.AiConsentEntryPoint
import io.element.android.features.spiralcall.api.CallTranslationToolEntryPoint
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.childNode
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.parcelize.Parcelize

/** The page, and the AI consent over it when the person's assistant is to translate and AI isn't allowed yet. */
@ContributesNode(SessionScope::class)
@AssistedInject
class CallTranslationToolFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val aiConsentEntryPoint: AiConsentEntryPoint,
) : BaseFlowNode<CallTranslationToolFlowNode.NavTarget>(
    backstack = BackStack(initialElement = NavTarget.Tool, savedStateMap = buildContext.savedStateMap),
    buildContext = buildContext,
    plugins = plugins,
) {
    sealed interface NavTarget : Parcelable {
        @Parcelize
        data object Tool : NavTarget

        @Parcelize
        data object AiConsent : NavTarget
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node = when (navTarget) {
        NavTarget.Tool -> createNode<CallTranslationToolNode>(
            buildContext,
            listOf(inputs<CallTranslationToolEntryPoint.Params>(), CallTranslationToolNode.Callback { backstack.push(NavTarget.AiConsent) }),
        )
        NavTarget.AiConsent -> aiConsentEntryPoint.createToolNode(
            parentNode = this,
            buildContext = buildContext,
            toolName = SpiralStrings.screen_native_call_translation_tool_title,
            callback = { isAllowed ->
                (childNode(NavTarget.Tool) as? CallTranslationToolNode)?.aiConsentAnswered(isAllowed)
                backstack.pop()
            },
        )
    }

    @Composable
    override fun View(modifier: Modifier) {
        BackstackView()
    }
}

@ContributesBinding(AppScope::class)
class DefaultCallTranslationToolEntryPoint : CallTranslationToolEntryPoint {
    override fun createNode(parentNode: Node, buildContext: BuildContext, params: CallTranslationToolEntryPoint.Params): Node =
        parentNode.createNode<CallTranslationToolFlowNode>(buildContext, listOf(params))
}
