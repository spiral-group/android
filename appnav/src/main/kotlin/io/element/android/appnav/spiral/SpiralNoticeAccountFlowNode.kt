/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.appnav.di.SessionGraphFactory
import io.element.android.features.agecheck.api.AgeClosedEntryPoint.AccountPage
import io.element.android.features.logout.api.LogoutEntryPoint
import io.element.android.features.securebackup.api.SecureBackupEntryPoint
import io.element.android.features.spiralaccount.api.SpiralAccountEntryPoint
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.DependencyInjectionGraphOwner
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.parcelize.Parcelize

/**
 * One page of one account of a closed app. The pages live in the account's session, whose graph is made here as
 * [io.element.android.appnav.LoggedInAppScopeFlowNode] makes it; nothing else of the session is shown or started.
 */
@ContributesNode(AppScope::class)
@AssistedInject
class SpiralNoticeAccountFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    sessionGraphFactory: SessionGraphFactory,
    private val spiralAccountEntryPoint: SpiralAccountEntryPoint,
    private val logoutEntryPoint: LogoutEntryPoint,
    private val secureBackupEntryPoint: SecureBackupEntryPoint,
) : BaseFlowNode<SpiralNoticeAccountFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = plugins.filterIsInstance<Inputs>().single().navTarget,
        savedStateMap = buildContext.savedStateMap,
    ),
    buildContext = buildContext,
    plugins = plugins,
), DependencyInjectionGraphOwner {
    data class Inputs(val matrixClient: MatrixClient, val navTarget: NavTarget) : NodeInputs

    interface Callback : Plugin {
        /** The sign-out's page is done by then. */
        fun navigateToSecureBackup()

        fun onDone()
    }

    private val callback: Callback = callback()
    override val graph = sessionGraphFactory.create(inputs<Inputs>().matrixClient)

    sealed interface NavTarget : Parcelable {
        @Parcelize data class Page(val page: AccountPage) : NavTarget

        /** From the sign-out, for someone whose messages have no other copy yet. */
        @Parcelize data object SecureBackup : NavTarget
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node = when (navTarget) {
        is NavTarget.Page -> when (navTarget.page) {
            AccountPage.ExportData -> spiralAccountNode(SpiralAccountEntryPoint.Page.YourData, buildContext)
            AccountPage.DeleteAccount -> spiralAccountNode(SpiralAccountEntryPoint.Page.DeleteAccount, buildContext)
            AccountPage.SignOut -> logoutEntryPoint.createNode(
                parentNode = this,
                buildContext = buildContext,
                callback = object : LogoutEntryPoint.Callback {
                    override fun navigateToSecureBackup() = callback.navigateToSecureBackup()

                    override fun onDismiss() = callback.onDone()
                },
            )
        }
        NavTarget.SecureBackup -> secureBackupEntryPoint.createNode(
            parentNode = this,
            buildContext = buildContext,
            params = SecureBackupEntryPoint.Params(initialElement = SecureBackupEntryPoint.InitialTarget.Root),
            callback = object : SecureBackupEntryPoint.Callback {
                override fun onDone() = callback.onDone()

                override fun onSignOut() = Unit
            },
        )
    }

    private fun spiralAccountNode(page: SpiralAccountEntryPoint.Page, buildContext: BuildContext): Node = spiralAccountEntryPoint.createNode(
        parentNode = this,
        buildContext = buildContext,
        page = page,
        callback = object : SpiralAccountEntryPoint.Callback {
            // Both are rows of the Security page, which isn't opened here
            override fun navigateToSecureBackup() = Unit

            override fun navigateToScreenLock() = Unit

            override fun onDone() = callback.onDone()
        },
    )

    @Composable
    override fun View(modifier: Modifier) {
        BackstackView(modifier)
    }
}
