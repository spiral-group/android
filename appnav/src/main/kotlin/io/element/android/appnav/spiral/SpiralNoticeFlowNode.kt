/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import android.os.Parcelable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.Remove
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.appnav.NotLoggedInFlowNode
import io.element.android.appnav.session.MatrixSessionCache
import io.element.android.features.agecheck.api.AgeClosedEntryPoint
import io.element.android.features.agecheck.api.AgeClosedEntryPoint.AccountPage
import io.element.android.features.agecheck.api.AppClosed
import io.element.android.features.preferences.api.PreferencesEntryPoint
import io.element.android.features.signedout.api.SignedOutEntryPoint
import io.element.android.libraries.androidutils.toast.ToastHelper
import io.element.android.libraries.architecture.BackstackView
import io.element.android.libraries.architecture.BaseFlowNode
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.createNode
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.ui.common.nodes.emptyNode
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize

/**
 * All there is of a closed app (age-signal-check.md § 3): its screen, and from it the export, the sign-out and the deletion of each account
 * on the phone, or a sign-in to get to them. It takes the place of the logged-in flow, so no chat is under it and nothing of one runs.
 *
 * Its name and its targets' say nothing, as the log has them and a crash report the last ones.
 */
@ContributesNode(AppScope::class)
@AssistedInject
class SpiralNoticeFlowNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    private val ageClosedEntryPoint: AgeClosedEntryPoint,
    private val preferencesEntryPoint: PreferencesEntryPoint,
    private val matrixSessionCache: MatrixSessionCache,
    private val sessionStore: SessionStore,
    private val signedOutEntryPoint: SignedOutEntryPoint,
    private val toastHelper: ToastHelper,
    private val appClosed: AppClosed,
) : BaseFlowNode<SpiralNoticeFlowNode.NavTarget>(
    backstack = BackStack(
        initialElement = NavTarget.Root,
        // Never from a saved state: an account's page needs its session, which a process that starts closed doesn't restore
        savedStateMap = null,
    ),
    buildContext = buildContext,
    plugins = plugins,
) {
    interface Callback : Plugin {
        fun navigateToBugReport()
    }

    private val callback: Callback = callback()

    sealed interface NavTarget : Parcelable {
        @Parcelize data object Root : NavTarget

        @Parcelize data object SignIn : NavTarget

        @Parcelize data class Account(val sessionId: SessionId, val page: AccountPage) : NavTarget

        /** From the sign-out's question, for someone whose messages have no other copy yet. */
        @Parcelize data class SecureBackup(val sessionId: SessionId) : NavTarget

        /** An account whose session has ended: none of its pages can work, and a new sign-in needs it gone first. */
        @Parcelize data class SignedOut(val sessionId: SessionId) : NavTarget

        @Parcelize data object DeveloperSettings : NavTarget
    }

    override fun onBuilt() {
        super.onBuilt()
        observeSessions()
        observeAccountPages()
    }

    /** A closed app syncs only while an account's page is open ([AppClosed.isAccountOpen]). */
    private fun observeAccountPages() {
        backstack.elements
            .onEach { elements ->
                appClosed.isAccountOpen.value = elements.any {
                    it.targetState != BackStack.State.DESTROYED && (it.key.navTarget is NavTarget.Account || it.key.navTarget is NavTarget.SecureBackup)
                }
            }
            .onCompletion { appClosed.isAccountOpen.value = false }
            .launchIn(lifecycleScope)
    }

    /** The pages of an account that is gone go with it, and the sign-in once it made a session. */
    private fun observeSessions() {
        var known: Set<SessionId>? = null
        sessionStore.sessionsFlow()
            .map { sessions -> sessions.mapTo(mutableSetOf()) { SessionId(it.userId) } }
            .onEach { current ->
                val hasNewSession = known?.let { (current - it).isNotEmpty() } ?: false
                known = current
                backstack.elements.value
                    .filter { element ->
                        when (val navTarget = element.key.navTarget) {
                            is NavTarget.Account -> navTarget.sessionId !in current
                            is NavTarget.SecureBackup -> navTarget.sessionId !in current
                            is NavTarget.SignedOut -> navTarget.sessionId !in current
                            NavTarget.SignIn -> hasNewSession
                            NavTarget.Root, NavTarget.DeveloperSettings -> false
                        }
                    }
                    .forEach { backstack.accept(Remove(it.key)) }
            }
            .launchIn(lifecycleScope)
    }

    private fun openAccount(sessionId: SessionId, page: AccountPage) {
        lifecycleScope.launch {
            if (sessionStore.getSession(sessionId.value)?.isTokenValid == false) return@launch open(NavTarget.SignedOut(sessionId))
            matrixSessionCache.getOrRestore(sessionId)
                .onSuccess { open(NavTarget.Account(sessionId, page)) }
                .onFailure { toastHelper.show(CommonStrings.error_unknown) }
        }
    }

    private fun open(navTarget: NavTarget) {
        if (backstack.elements.value.none { it.key.navTarget == navTarget }) backstack.push(navTarget)
    }

    override fun resolve(navTarget: NavTarget, buildContext: BuildContext): Node = when (navTarget) {
        NavTarget.Root -> ageClosedEntryPoint.createNode(
            parentNode = this,
            buildContext = buildContext,
            callback = object : AgeClosedEntryPoint.Callback {
                override fun navigateToAccount(sessionId: SessionId, page: AccountPage) = openAccount(sessionId, page)

                override fun navigateToSignIn() = backstack.push(NavTarget.SignIn)

                override fun navigateToDeveloperSettings() = backstack.push(NavTarget.DeveloperSettings)
            },
        )
        NavTarget.SignIn -> createNode<NotLoggedInFlowNode>(
            buildContext = buildContext,
            plugins = listOf(
                object : NotLoggedInFlowNode.Callback {
                    override fun navigateToBugReport() = callback.navigateToBugReport()

                    override fun onDone() = backstack.pop()
                }
            ),
        )
        is NavTarget.Account -> accountNode(navTarget.sessionId, SpiralNoticeAccountFlowNode.NavTarget.Page(navTarget.page), buildContext)
        is NavTarget.SecureBackup -> accountNode(navTarget.sessionId, SpiralNoticeAccountFlowNode.NavTarget.SecureBackup, buildContext)
        is NavTarget.SignedOut -> signedOutEntryPoint.createNode(
            parentNode = this,
            buildContext = buildContext,
            params = SignedOutEntryPoint.Params(sessionId = navTarget.sessionId),
        )
        NavTarget.DeveloperSettings -> preferencesEntryPoint.createAppDeveloperSettingsNode(
            parentNode = this,
            buildContext = buildContext,
            callback = object : PreferencesEntryPoint.DeveloperSettingsCallback {
                override fun onDone() = backstack.pop()
            },
        )
    }

    private fun accountNode(sessionId: SessionId, page: SpiralNoticeAccountFlowNode.NavTarget, buildContext: BuildContext): Node {
        // Put in the cache before the page is opened; the account is gone if it isn't there
        val matrixClient = matrixSessionCache.getOrNull(sessionId) ?: return emptyNode(buildContext)
        return createNode<SpiralNoticeAccountFlowNode>(
            buildContext = buildContext,
            plugins = listOf(
                SpiralNoticeAccountFlowNode.Inputs(matrixClient, page),
                object : SpiralNoticeAccountFlowNode.Callback {
                    override fun navigateToSecureBackup() = backstack.push(NavTarget.SecureBackup(sessionId))

                    override fun onDone() = backstack.pop()
                },
            ),
        )
    }

    @Composable
    override fun View(modifier: Modifier) {
        BackstackView(modifier)
    }
}
