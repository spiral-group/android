/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabContribution
import io.element.android.features.hometabs.api.HomeTabFab
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.features.preferences.impl.root.PreferencesRootEvent
import io.element.android.features.preferences.impl.root.PreferencesRootPresenter
import io.element.android.features.preferences.impl.root.PreferencesRootState
import io.element.android.features.preferences.impl.root.VersionFormatter
import io.element.android.features.preferences.impl.spiral.report.SpiralLogReportState
import io.element.android.features.preferences.impl.spiral.report.SpiralLogReportView
import io.element.android.features.preferences.impl.spiral.report.reportProblem
import io.element.android.libraries.agentplatform.api.AgentPlatformAvailability
import io.element.android.libraries.androidutils.system.startSharePlainTextIntent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.emoji.api.picker.EmojiPickerRenderer
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlin.coroutines.CoroutineContext
import io.element.android.libraries.androidutils.R as AndroidUtilsR

/**
 * The settings as a tab of Home. Its pages open over Home.
 *
 * The presenter lives as long as Home and not as the tab's root, which leaves the composition on each change of tab: the theme and the
 * rows that depend on an answer would move on each visit. Two things are the visit's: the person's profile, which the server does not
 * push, is read again, a failed check of user status is asked again, and the version is written in the language of now.
 */
@SingleIn(SessionScope::class)
@ContributesIntoSet(SessionScope::class)
class SettingsHomeTab(
    private val presenter: PreferencesRootPresenter,
    private val matrixClient: MatrixClient,
    private val versionFormatter: VersionFormatter,
    private val spiralLinks: SpiralLinks,
    private val platformAvailability: AgentPlatformAvailability,
    private val emojiPickerRenderer: EmojiPickerRenderer,
    private val logReportPresenter: Presenter<SpiralLogReportState>,
    private val ownPhoneNumber: OwnPhoneNumber,
) : HomeTabContribution {
    private var stateFlow: StateFlow<PreferencesRootState>? = null

    override val tab = HomeTab.Settings
    override val badgeCount: Flow<Int> = flowOf(0)
    override val fab: HomeTabFab? = null

    /**
     * Where the presenter recomposes: on Android's frames, as Element's nodes do (`Node.launchMolecule`). In Molecule's Immediate mode
     * on Home's `Dispatchers.Main.immediate`, Molecule's snapshot observer sent every write's apply notification inline, also in the
     * middle of a draw, and while the presenter was alive every list of the app kept its stretch after a pull to an end: the stretch
     * never went back and each tap was taken as catching it (Home's chats, Settings, every page over them; a Redmi and the emulator
     * with animations on, 2026-12-17). On Android's frame clock that work is posted, after the draw. Tests drive it on their own
     * dispatcher.
     */
    internal var recomposition: Pair<CoroutineContext, RecompositionMode> = AndroidUiDispatcher.Main to RecompositionMode.ContextClock

    override fun onHomeBuilt(homeScope: CoroutineScope) {
        val (context, mode) = recomposition
        stateFlow = (homeScope + context).launchMolecule(mode) { presenter.present() }
    }

    @Composable
    override fun Render(scope: HomeTabScope, modifier: Modifier) {
        val state by checkNotNull(stateFlow) { "Home was not built" }.collectAsState()
        LaunchedEffect(Unit) {
            state.eventSink(PreferencesRootEvent.Visit)
            matrixClient.getUserProfile()
        }
        // The number may have gone meanwhile, to another account or on another device
        LifecycleStartEffect(ownPhoneNumber) {
            val read = lifecycleScope.launch { ownPhoneNumber.refresh() }
            onStopOrDispose { read.cancel() }
        }
        val phoneNumber by ownPhoneNumber.state.collectAsState()
        val configuration = LocalConfiguration.current
        val version = remember(configuration) { versionFormatter.get() }
        val context = LocalContext.current
        val ownLink = remember { spiralLinks.userRoute(matrixClient.sessionId.value)?.let(spiralLinks::webUrl) }
        // The visit's: a report left half way when the person changes tab is dropped with it
        val logReportState = logReportPresenter.present()
        SpiralSettingsRootView(
            state = state.copy(version = version),
            scope = scope,
            onOpen = { scope.open(HomeRoute.Settings(it)) },
            onReportProblem = { reportProblem(context, logReportState) },
            modifier = modifier,
            deviceId = matrixClient.deviceId.value,
            hasPlatform = platformAvailability.isAvailable(),
            showsPhoneNumber = phoneNumber is OwnPhoneNumberState.Known,
            onShareProfile = ownLink?.let { link -> { shareProfile(context, link) } },
            emojiPickerRenderer = emojiPickerRenderer,
        )
        SpiralLogReportView(logReportState)
    }

    /** The person's Spiral link, as a profile's Share hands over (W2, § 8). */
    private fun shareProfile(context: Context, link: String) {
        context.startSharePlainTextIntent(
            activityResultLauncher = null,
            chooserTitle = context.getString(CommonStrings.action_share),
            text = link,
            noActivityFoundMessage = context.getString(AndroidUtilsR.string.error_no_compatible_app_found),
        )
    }
}
