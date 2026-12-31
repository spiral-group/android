/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.login.impl.screens.start

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.login.impl.R
import io.element.android.features.login.impl.login.LoginModeView
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.LocalSpiralLaunchCurtain
import io.element.android.libraries.designsystem.spiral.SpiralLightSystemBarIcons
import io.element.android.libraries.designsystem.spiral.SpiralLogoScreen
import io.element.android.libraries.designsystem.spiral.SpiralStartColors
import io.element.android.libraries.designsystem.spiral.spiralLaunchTarget
import io.element.android.libraries.designsystem.spiral.spiralLogoHairline
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.spiral.spiralStartColors
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.utils.HideOverlays
import io.element.android.libraries.designsystem.utils.ObscuredTouchConfirmationDialog
import io.element.android.libraries.designsystem.utils.ObscuredTouchNotice
import io.element.android.libraries.designsystem.utils.OnLifecycleEvent
import io.element.android.libraries.designsystem.utils.rememberObscuredTouchNotice
import io.element.android.libraries.matrix.api.auth.OAuthDetails
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds
import io.element.android.libraries.designsystem.R as DesignSystemR

/** The first screen: what Spiral does, in stories, and the two ways in. */
@Composable
fun SpiralStartView(
    state: SpiralStartState,
    onOAuthDetails: (OAuthDetails) -> Unit,
    onLearnMoreClick: () -> Unit,
    onDeveloperSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    obscuredTouches: ObscuredTouchNotice = rememberObscuredTouchNotice(),
) {
    val isBehindWeb = isBehindWeb(state)
    var index by rememberSaveable { mutableIntStateOf(0) }
    val clock = remember { StartStoryClock() }
    if (state.phase == StartPhase.Exchanging || isBehindWeb) {
        SpiralLogoScreen(modifier = modifier)
    } else {
        StartContent(
            state = state,
            index = index,
            onIndexChange = { index = it },
            clock = clock,
            onDeveloperSettingsClick = onDeveloperSettingsClick,
            modifier = modifier,
        )
    }
    state.offeredInvite?.let { offered ->
        OfferedInviteDialog(offered = offered, hasCurrent = state.invite != null, obscuredTouches = obscuredTouches, eventSink = state.eventSink)
    }
    if (state.isAgeUnknown) {
        ConfirmationDialog(
            content = stringResource(SpiralStrings.screen_age_check_failed),
            submitText = stringResource(SpiralStrings.screen_age_check_try_again),
            onSubmitClick = { state.eventSink(SpiralStartEvent.TryAgeCheckAgain) },
            onDismiss = { state.eventSink(SpiralStartEvent.ClearError) },
        )
    }
    if (state.hasNoAnswer) {
        ConfirmationDialog(
            content = stringResource(SpiralStrings.screen_start_no_connection),
            submitText = stringResource(SpiralStrings.screen_start_no_connection_try_again),
            onSubmitClick = { state.eventSink(SpiralStartEvent.TryAgain) },
            onDismiss = { state.eventSink(SpiralStartEvent.ClearError) },
        )
    } else {
        LoginModeView(
            loginMode = state.loginModeState.loginMode,
            onClearError = { state.eventSink(SpiralStartEvent.ClearError) },
            onLearnMoreClick = onLearnMoreClick,
            onOAuthDetails = {
                state.eventSink(SpiralStartEvent.WebOpened)
                onOAuthDetails(it)
            },
            // The presenter makes an error of it
            onNeedLoginPassword = {},
        )
    }
}

/**
 * Whether the screen comes back from behind the browser's page: it then draws the logo, so that nothing of the start is seen between
 * the page and the exchange. Tells the presenter when the screen is in front again.
 */
@Composable
private fun isBehindWeb(state: SpiralStartState): Boolean {
    val eventSink by rememberUpdatedState(state.eventSink)
    val phase by rememberUpdatedState(state.phase)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // An activity that is made anew behind the page is behind it
    var isBehind by remember { mutableStateOf(state.phase == StartPhase.WebOpen) }
    var resumes by remember { mutableIntStateOf(0) }
    OnLifecycleEvent { _, event ->
        when (event) {
            // Before the first frame after the page, so that the logo's wait starts with it
            Lifecycle.Event.ON_START -> if (phase == StartPhase.WebOpen) isBehind = true
            Lifecycle.Event.ON_RESUME -> resumes++
            else -> Unit
        }
    }
    LaunchedEffect(resumes) {
        if (resumes > 0) {
            // The callback of the page comes just before the activity is resumed, and is posted by then
            repeat(2) { withFrameNanos {} }
            eventSink(SpiralStartEvent.Resumed)
        }
    }
    LaunchedEffect(state.phase) {
        if (state.phase == StartPhase.WebOpen) {
            // No page came in front of this screen, so none will close
            delay(5.seconds)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) eventSink(SpiralStartEvent.Resumed)
        } else {
            isBehind = false
        }
    }
    val activity = LocalActivity.current as? ComponentActivity
    DisposableEffect(activity) {
        onDispose {
            // Behind the page only an activity that Android takes away goes. Another screen, or Back, is in front of nothing
            if (activity == null || activity.isFinishing || activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                eventSink(SpiralStartEvent.Left)
            }
        }
    }
    return isBehind && state.phase == StartPhase.WebOpen
}

@Composable
private fun StartContent(
    state: SpiralStartState,
    index: Int,
    onIndexChange: (Int) -> Unit,
    clock: StartStoryClock,
    onDeveloperSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = spiralStartColors()
    SpiralLightSystemBarIcons()
    // The launch is fully drawn once the start screen is (TTFD)
    ReportDrawn()
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        StartPage(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .spiralReadableWidth()
                .padding(horizontal = 16.dp),
            head = {
                Column {
                    StartStoryBars(
                        index = index,
                        clock = clock,
                        colors = colors,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    StartBrand(
                        applicationName = state.applicationName,
                        environmentName = state.environmentName,
                        colors = colors,
                        modifier = Modifier.padding(top = 20.dp),
                    )
                }
            },
            story = {
                StartStory(
                    index = index,
                    onIndexChange = onIndexChange,
                    clock = clock,
                    colors = colors,
                )
            },
            foot = {
                StartFoot(
                    state = state,
                    colors = colors,
                    onDeveloperSettingsClick = onDeveloperSettingsClick,
                )
            },
        )
    }
}

/** The story has what the head and the foot leave of the screen, and the page is higher than the screen when that is not enough. */
@Composable
private fun StartPage(
    head: @Composable () -> Unit,
    story: @Composable () -> Unit,
    foot: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier,
        contents = listOf(head, story, foot),
    ) { (headMeasurables, storyMeasurables, footMeasurables), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val headPlaceable = headMeasurables.single().measure(loose)
        val footPlaceable = footMeasurables.single().measure(loose)
        val rest = (constraints.minHeight - headPlaceable.height - footPlaceable.height).coerceAtLeast(0)
        val storyPlaceable = storyMeasurables.single().measure(constraints.copy(minHeight = rest))
        val height = headPlaceable.height + storyPlaceable.height + footPlaceable.height
        layout(constraints.maxWidth, constraints.constrainHeight(height)) {
            headPlaceable.placeRelative(0, 0)
            storyPlaceable.placeRelative(0, headPlaceable.height)
            footPlaceable.placeRelative(0, headPlaceable.height + storyPlaceable.height)
        }
    }
}

@Composable
private fun StartBrand(
    applicationName: String,
    environmentName: String?,
    colors: SpiralStartColors,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(DesignSystemR.drawable.spiral_logo),
            contentDescription = null,
            // A cold start's logo moves into this one (cold-start-research.md § 4); its edge is decision 370's, hidden with it
            modifier = Modifier
                .size(32.dp)
                .spiralLaunchTarget(LocalSpiralLaunchCurtain.current)
                .spiralLogoHairline(ElementTheme.isLightTheme),
        )
        Text(
            modifier = Modifier.semantics { heading() },
            text = applicationName,
            style = ElementTheme.typography.fontHeadingMdBold,
            color = colors.text,
        )
        if (environmentName != null) {
            Text(
                text = environmentName,
                style = ElementTheme.typography.fontBodySmMedium,
                color = colors.secondaryText,
            )
        }
    }
}

@Composable
private fun StartFoot(
    state: SpiralStartState,
    colors: SpiralStartColors,
    onDeveloperSettingsClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.invite != null) {
            StartInviteBanner(
                invite = state.invite,
                colors = colors,
            )
            Spacer(Modifier.height(16.dp))
        } else if (state.deadInvite != null) {
            DeadInviteNote(
                why = state.deadInvite,
                colors = colors,
            )
            Spacer(Modifier.height(16.dp))
        }
        StartButtons(
            canStart = state.canStart,
            startingFlow = state.startingFlow,
            onCreateAccountClick = { state.eventSink(SpiralStartEvent.CreateAccount) },
            onSignInClick = { state.eventSink(SpiralStartEvent.SignIn) },
            colors = colors,
        )
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.showDeveloperSettings) Spacer(Modifier.size(48.dp))
            Text(
                text = stringResource(R.string.screen_onboarding_app_version, state.version),
                style = ElementTheme.typography.fontBodySmRegular,
                color = colors.secondaryText,
            )
            if (state.showDeveloperSettings) {
                IconButton(
                    onClick = onDeveloperSettingsClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = CompoundIcons.SettingsSolid(),
                        contentDescription = stringResource(CommonStrings.common_developer_options),
                        tint = colors.secondaryText,
                    )
                }
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralStartViewPreview(@PreviewParameter(SpiralStartStatePreviewParam::class) state: SpiralStartState) = ElementPreview {
    SpiralStartView(
        state = state,
        onOAuthDetails = {},
        onLearnMoreClick = {},
        onDeveloperSettingsClick = {},
    )
}

@Preview(fontScale = 2f)
@Composable
internal fun SpiralStartViewLargeFontPreview() = ElementPreview {
    ContentToPreview(index = 0)
}

@Preview
@Composable
internal fun SpiralStartViewRtlPreview() = ElementPreview {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        ContentToPreview(index = 1)
    }
}

@Preview(widthDp = 320, heightDp = 568)
@Composable
internal fun SpiralStartViewSmallPreview() = ElementPreview {
    ContentToPreview(index = 2, state = aSpiralStartState(invite = aStartInvitePerson()))
}

@Preview(widthDp = 900, heightDp = 1200)
@Composable
internal fun SpiralStartViewWidePreview() = ElementPreview {
    ContentToPreview(index = 3)
}

@Composable
private fun ContentToPreview(
    index: Int,
    state: SpiralStartState = aSpiralStartState(),
) {
    StartContent(
        state = state,
        index = index,
        onIndexChange = {},
        clock = remember { StartStoryClock() },
        onDeveloperSettingsClick = {},
    )
}

/**
 * Another invitation replaces the current one, or a sign-in in progress, only on the person's tap (operator, 2026-11-27). With no invitation
 * yet, nothing is replaced: only the sign-in that has started stops.
 */
@Composable
private fun OfferedInviteDialog(
    offered: StartInvite,
    hasCurrent: Boolean,
    obscuredTouches: ObscuredTouchNotice,
    eventSink: (SpiralStartEvent) -> Unit,
) {
    // One tap decides whose invitation the account is made with: no other app draws over it (security baseline F13)
    HideOverlays()
    // Its tap is protected, and says inside the dialog why it did nothing; Keep dropping an obscured touch too costs nothing
    ObscuredTouchConfirmationDialog(
        notice = obscuredTouches,
        title = when (offered) {
            is StartInvite.Person -> stringResource(SpiralStrings.screen_start_invite_replace_title, offered.name)
            StartInvite.Campaign -> stringResource(
                if (hasCurrent) SpiralStrings.screen_start_invite_replace_title_unnamed else SpiralStrings.screen_start_invite_offer_title_unnamed
            )
        },
        content = stringResource(if (hasCurrent) SpiralStrings.screen_start_invite_replace_message else SpiralStrings.screen_start_invite_offer_message),
        submitText = stringResource(SpiralStrings.screen_start_invite_replace_open),
        cancelText = stringResource(if (hasCurrent) SpiralStrings.screen_start_invite_replace_keep else CommonStrings.action_not_now),
        onSubmitClick = { eventSink(SpiralStartEvent.OpenOfferedInvite) },
        onDismiss = { eventSink(SpiralStartEvent.KeepCurrentInvite) },
    )
}

/** Below Android 12 before anything is dropped: the reason's place is held under the offer's words. */
@Preview
@Composable
internal fun SpiralStartViewObscuredTouchHiddenPreview() = ElementPreview {
    SpiralStartView(
        state = aSpiralStartState(invite = aStartInvitePerson(), offeredInvite = aStartInvitePerson(name = "Bob")),
        onOAuthDetails = {},
        onLearnMoreClick = {},
        onDeveloperSettingsClick = {},
        obscuredTouches = rememberObscuredTouchNotice(previewBelowAndroid12 = true),
    )
}

/** Below Android 12, after a touch through another app's window was dropped on the offered invitation. */
@PreviewsDayNight
@Composable
internal fun SpiralStartViewObscuredTouchPreview() = ElementPreview {
    SpiralStartView(
        state = aSpiralStartState(invite = aStartInvitePerson(), offeredInvite = aStartInvitePerson(name = "Bob")),
        onOAuthDetails = {},
        onLearnMoreClick = {},
        onDeveloperSettingsClick = {},
        obscuredTouches = rememberObscuredTouchNotice(isShown = true),
    )
}
