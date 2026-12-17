/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallFailure
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.audio.AudioRoute
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.IconToggleButton
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The 1:1 call (W7 § 2, § 9; iOS `NativeCallScreen`, laid out as the approved board D's «Дзвінок»): the minimise chevron and
 * REC on top; the stage, the peer's picture or their avatar with name, status, timer and signal; our own camera small; the
 * controls in the shape of the tab bar (AD32): microphone, camera, sound and, while the camera is on, flip, in one pill with
 * hang-up beside it. No assistant or translation button in v1 (AD1 C). [video] draws one picture of the call (the previews a
 * stand-in); the timer reads [elapsedRealtime].
 */
@Composable
fun CallScreenView(
    state: CallScreenState,
    onMinimise: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    elapsedRealtime: () -> Long = android.os.SystemClock::elapsedRealtime,
    /** In picture-in-picture: only the stage (K1–K3 § 6.7). */
    isInPip: Boolean = false,
    /** Where the video stage is in the window, for PiP's shape and its animation. */
    onStageBounds: (android.graphics.Rect) -> Unit = {},
    video: @Composable (VideoSource, VideoLook, Modifier) -> Unit,
) {
    val group = state.group
    val isVideo = group?.hasVideo ?: (state.remoteVideo != null || state.localVideo != null)
    if (isInPip) return PipStage(state, elapsedRealtime, modifier, video)
    CompositionLocalProvider(LocalCallColors provides if (isVideo) CallColors.dark else null) {
        CallBackground(modifier = modifier) {
            Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
                Header(state, onMinimise, title = if (isVideo) {
                    { StatusBlock(state, elapsedRealtime, compact = true) }
                } else {
                    null
                })
                state.heldCall?.let { held ->
                    HeldCallPill(
                        held = held,
                        onSwap = { state.eventSink(CallScreenEvent.Swap) },
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        group != null && group.hasVideo -> GroupFocusStage(group, state.isOwnPictureMirrored, Modifier.fillMaxSize(), onStageBounds, video)
                        group != null -> GroupSpotlight(group, Modifier.fillMaxSize()) { StatusBlock(state, elapsedRealtime) }
                        isVideo -> VideoStage(
                            state,
                            Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .onGloballyPositioned { coordinates ->
                                    val bounds = coordinates.boundsInWindow().roundToIntRect()
                                    onStageBounds(android.graphics.Rect(bounds.left, bounds.top, bounds.right, bounds.bottom))
                                },
                            video,
                        )
                        else -> Stage(state, elapsedRealtime, Modifier.align(Alignment.Center))
                    }
                    // Over the stage's top, under the header: the call goes on behind it
                    state.waitingRing?.let { ring ->
                        WaitingRingBanner(
                            ring = ring,
                            onDecline = { state.eventSink(CallScreenEvent.DeclineWaiting) },
                            onAccept = { state.eventSink(CallScreenEvent.AnswerWaiting) },
                            modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                Controls(state, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 24.dp, start = 16.dp, end = 16.dp))
            }
            if (state.isRoutePickerShown) RoutePicker(state)
            state.alert?.let { CallAlertDialog(it, state.eventSink, onOpenSettings) }
        }
    }
}

/**
 * A video call's stage (iOS's): the peer's picture in a rounded frame, their avatar there while they have none, a veil over it
 * while the SFU pauses it; our own camera small in its corner. Fill for cameras, our own mirrored (W7 § 9). One TalkBack node:
 * the peer's name, and «Video paused» while it is (iOS `NativeCallVideoTileView`'s label); nothing announced as it changes.
 */
@Suppress("ContentSlotReused") // Two pictures, the peer's and ours, each drawn once
@Composable
private fun VideoStage(state: CallScreenState, modifier: Modifier = Modifier, video: @Composable (VideoSource, VideoLook, Modifier) -> Unit) {
    val colors = callColors()
    val frame = RoundedCornerShape(28.dp) // raw: iOS's call shapes
    val description = listOfNotNull(
        state.title.ifEmpty { null },
        stringResource(SpiralStrings.screen_native_call_video_paused).takeIf { state.isRemoteVideoPaused },
    ).joinToString(", ")
    Box(
        modifier = modifier
            .clip(frame)
            .background(colors.control)
            .clearAndSetSemantics { if (description.isNotEmpty()) contentDescription = description },
    ) {
        val remote = state.remoteVideo
        if (remote != null) {
            video(remote, VideoLook(mirror = false, inFrame = false), Modifier.fillMaxSize())
            if (state.isRemoteVideoPaused) PausedVeil(isCompact = false, modifier = Modifier.fillMaxSize())
        } else {
            CallAvatar(state, Modifier.align(Alignment.Center))
        }
        state.localVideo?.let { own ->
            video(
                own,
                VideoLook(mirror = state.isOwnPictureMirrored, inFrame = true),
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .size(width = 96.dp, height = 136.dp)
                    .clip(RoundedCornerShape(16.dp)), // raw: iOS's call shapes
            )
        }
    }
}

/**
 * The PiP window (W7 § 9): the peer's picture filling it; without one, or while the SFU pauses it (a frozen frame in a small
 * window reads as a hung call, as a group's window already says), their avatar, name and the timer. No controls: the window's
 * own actions mute and hang up.
 */
@Composable
private fun PipStage(
    state: CallScreenState,
    elapsedRealtime: () -> Long,
    modifier: Modifier = Modifier,
    video: @Composable (VideoSource, VideoLook, Modifier) -> Unit,
) {
    CompositionLocalProvider(LocalCallColors provides CallColors.dark) {
        val colors = callColors()
        Box(modifier = modifier.fillMaxSize().background(colors.control), contentAlignment = Alignment.Center) {
            val remote = state.remoteVideo.takeUnless { state.isRemoteVideoPaused }
            if (remote != null) {
                video(remote, VideoLook(mirror = false, inFrame = false), Modifier.fillMaxSize())
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(8.dp)) {
                    if (state.avatarId.isNotEmpty()) {
                        Avatar(
                            avatarData = AvatarData(
                                id = state.avatarId,
                                name = state.title.ifEmpty { null },
                                url = state.avatarUrl,
                                size = AvatarSize.RoomListItem,
                            ),
                            avatarType = AvatarType.User,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    StatusBlock(state, elapsedRealtime, compact = true)
                }
            }
        }
    }
}

@Composable
private fun Header(state: CallScreenState, onMinimise: () -> Unit, title: (@Composable () -> Unit)?) {
    val colors = callColors()
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledIconButton(
            onClick = onMinimise,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.control, contentColor = colors.controlIcon),
            modifier = Modifier.size(48.dp),
        ) {
            Icon(imageVector = CompoundIcons.ChevronDown(), contentDescription = stringResource(SpiralStrings.a11y_native_call_minimize))
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) { title?.invoke() }
        // The chevron's width on the other side keeps the title centred
        if (!state.isRecording) Spacer(Modifier.width(48.dp))
        if (state.isRecording) {
            val recording = stringResource(SpiralStrings.a11y_native_call_recording)
            Text(
                text = stringResource(SpiralStrings.screen_native_call_recording_badge),
                style = ElementTheme.typography.fontBodySmMedium,
                color = colors.onSolid,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .background(colors.hangUp, RoundedCornerShape(6.dp)) // raw: iOS's call shapes
                    .padding(horizontal = 8.dp, vertical = 2.dp)
                    .clearAndSetSemantics { contentDescription = recording },
            )
        }
    }
}

/** The other side's avatar; while the call is still set up there is nobody to draw yet, so its place stays empty. */
@Composable
private fun CallAvatar(state: CallScreenState, modifier: Modifier = Modifier) {
    if (state.avatarId.isEmpty()) {
        Spacer(modifier.size(AvatarSize.IncomingCall.dp))
    } else {
        Avatar(
            avatarData = AvatarData(id = state.avatarId, name = state.title.ifEmpty { null }, url = state.avatarUrl, size = AvatarSize.IncomingCall),
            avatarType = AvatarType.User,
            modifier = modifier,
        )
    }
}

@Composable
private fun Stage(state: CallScreenState, elapsedRealtime: () -> Long, modifier: Modifier = Modifier) {
    val colors = callColors()
    // Scrolls when a long name at large type is taller than the stage, rather than run under the controls
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.border(3.dp, colors.ring, CircleShape).padding(10.dp),
        ) {
            CallAvatar(state)
        }
        Spacer(Modifier.height(24.dp))
        StatusBlock(state, elapsedRealtime)
    }
}

/** The name, then «🔒 status · 4:12 ▂▄▆», then the detail line. A blank name keeps its height while the call is set up. */
@Composable
private fun StatusBlock(state: CallScreenState, elapsedRealtime: () -> Long, modifier: Modifier = Modifier, compact: Boolean = false) {
    val colors = callColors()
    Column(modifier = modifier.padding(horizontal = if (compact) 4.dp else 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // The screen's heading: the other side's name, whole at any size; while the call is set up, the status says it
        val starting = statusText(state.status)
        Text(
            text = state.title.ifEmpty { " " },
            // A long name breaks between words, a word too long for the line with a hyphen
            style = (if (compact) ElementTheme.typography.fontHeadingSmMedium else ElementTheme.typography.fontHeadingLgBold)
                .copy(lineBreak = LineBreak.Heading, hyphens = Hyphens.Auto),
            color = colors.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics {
                heading()
                if (state.title.isEmpty()) contentDescription = starting
            },
        )
        Spacer(Modifier.height(if (compact) 2.dp else 8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        ) {
            if (state.isEncrypted) {
                Icon(imageVector = CompoundIcons.LockSolid(), contentDescription = null, tint = colors.secondaryInk, modifier = Modifier.size(16.dp))
            }
            Text(
                text = statusLine(state, elapsedRealtime),
                style = ElementTheme.typography.fontBodyLgRegular,
                color = colors.secondaryInk,
                textAlign = TextAlign.Center,
            )
            state.signalBars?.let { SignalBars(it, colors.secondaryInk) }
        }
        detailLine(state)?.let { detail ->
            Spacer(Modifier.height(6.dp))
            Text(text = detail, style = ElementTheme.typography.fontBodyMdRegular, color = colors.secondaryInk, textAlign = TextAlign.Center)
        }
    }
}

/** The status (W7 § 2) and, from the first `connected`, the timer; after the end its length, standing still. */
@Composable
private fun statusLine(state: CallScreenState, elapsedRealtime: () -> Long): String {
    val status = statusText(state.status)
    val ended = state.status as? CallStatus.Ended
    val start = state.connectedAtMs
    if (ended != null) return listOfNotNull(status, ended.durationMs?.let(::formatCallDuration)).joinToString(SEPARATOR)
    if (start == null) return status
    return status + SEPARATOR + formatCallDuration(tickingNow(start, elapsedRealtime) - start)
}

private const val SEPARATOR = " · "

@Composable
private fun statusText(status: CallStatus): String = when (status) {
    is CallStatus.Connecting -> stringResource(SpiralStrings.screen_native_call_status_connecting)
    CallStatus.Ringing -> stringResource(SpiralStrings.screen_native_call_status_ringing)
    is CallStatus.Waiting -> listOfNotNull(
        stringResource(SpiralStrings.screen_native_call_status_waiting),
        status.agents.takeIf { it > 0 }?.let { pluralStringResource(SpiralPlurals.screen_native_call_status_agent_count, it, it) },
    ).joinToString(SEPARATOR)
    is CallStatus.Present -> listOfNotNull(
        status.people.takeIf { it > 0 }?.let { pluralStringResource(SpiralPlurals.screen_native_call_status_people_count, it, it) },
        status.agents.takeIf { it > 0 }?.let { pluralStringResource(SpiralPlurals.screen_native_call_status_agent_count, it, it) },
    ).joinToString(SEPARATOR)
    CallStatus.OnHold -> stringResource(SpiralStrings.screen_native_call_status_on_hold)
    CallStatus.Reconnecting -> stringResource(SpiralStrings.screen_native_call_status_reconnecting)
    is CallStatus.Ended -> stringResource(
        when (status.end) {
            CallEnd.Declined -> SpiralStrings.screen_native_call_status_declined
            CallEnd.Unanswered -> SpiralStrings.screen_native_call_status_no_answer
            CallEnd.EveryoneLeft -> SpiralStrings.screen_native_call_status_everyone_left
            CallEnd.ConnectionLost -> SpiralStrings.screen_native_call_status_connection_lost
            CallEnd.UserHungUp, CallEnd.RemoteEnded, is CallEnd.Failed -> SpiralStrings.screen_native_call_status_ended
        }
    )
}

@Composable
private fun detailLine(state: CallScreenState): String? {
    val status = when (val status = state.status) {
        is CallStatus.Connecting -> if (status.isEncrypted) stringResource(SpiralStrings.screen_native_call_status_connecting_detail) else null
        CallStatus.OnHold -> stringResource(SpiralStrings.screen_native_call_status_on_hold_detail)
        CallStatus.Reconnecting -> stringResource(SpiralStrings.screen_native_call_status_reconnecting_detail)
        else -> null
    }
    // A peer whose media can't be decrypted is otherwise only silence (iOS's face says it under the name)
    val keys = if (state.isPeerWaitingForKeys) stringResource(SpiralStrings.screen_native_call_participant_waiting_for_keys) else null
    // The camera stopped in the background is said too, never instead of a hold or a reconnect
    val camera = if (state.didStopCameraInBackground) stringResource(SpiralStrings.spiral_call_camera_stopped_in_background) else null
    return listOfNotNull(status, keys, camera).joinToString("\n").ifEmpty { null }
}

/** The tab bar's shape (AD32): a pill of toggles, the red hang-up beside it. */
@Composable
private fun Controls(state: CallScreenState, modifier: Modifier = Modifier) {
    val colors = callColors()
    val enabled = !state.isOver
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .background(colors.control, RoundedCornerShape(percent = 50)) // raw: iOS's call shapes
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Each a switch named by its label, as iOS's labels: TalkBack says its state, never the action as the state
            ControlToggle(
                checked = state.isMuted || state.isMicrophoneBlocked,
                icon = if (state.isMuted || state.isMicrophoneBlocked) CompoundIcons.MicOffSolid() else CompoundIcons.MicOnSolid(),
                label = stringResource(SpiralStrings.screen_native_call_control_mute),
                // Android records silence for us: the microphone isn't muted, it's blocked, and TalkBack says so (W7 § 10.2)
                state = if (state.isMicrophoneBlocked) stringResource(SpiralStrings.spiral_call_microphone_blocked) else null,
                enabled = enabled,
                onClick = { state.eventSink(CallScreenEvent.ToggleMicrophone) },
            )
            ControlToggle(
                checked = state.isCameraOn,
                icon = if (state.isCameraOn) CompoundIcons.VideoCallSolid() else CompoundIcons.VideoCallOffSolid(),
                label = stringResource(SpiralStrings.screen_native_call_control_video),
                enabled = enabled,
                onClick = { state.eventSink(CallScreenEvent.ToggleCamera) },
            )
            if (state.audioRoutes.hasExternal) {
                // With a headset or a car the sound button opens the picker: a button, not a switch
                ControlButton(
                    icon = if (state.audioRoutes.selected is AudioRoute.External) CompoundIcons.HeadphonesSolid() else CompoundIcons.VolumeOnSolid(),
                    label = stringResource(SpiralStrings.a11y_native_call_audio_routes),
                    enabled = enabled,
                    onClick = { state.eventSink(CallScreenEvent.ToggleSpeaker) },
                )
            } else {
                ControlToggle(
                    checked = state.isSpeakerOn,
                    icon = CompoundIcons.VolumeOnSolid(),
                    label = stringResource(SpiralStrings.screen_native_call_control_sound),
                    enabled = enabled,
                    onClick = { state.eventSink(CallScreenEvent.ToggleSpeaker) },
                )
            }
            if (state.isCameraOn) {
                ControlButton(
                    icon = CompoundIcons.SwitchCameraSolid(),
                    label = stringResource(SpiralStrings.a11y_native_call_switch_camera),
                    enabled = enabled,
                    onClick = { state.eventSink(CallScreenEvent.SwitchCamera) },
                )
            }
        }
        FilledIconButton(
            onClick = { state.eventSink(CallScreenEvent.HangUp) },
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.hangUp, contentColor = colors.onSolid),
            modifier = Modifier.size(64.dp),
        ) {
            Icon(imageVector = CompoundIcons.EndCall(), contentDescription = stringResource(SpiralStrings.a11y_native_call_end))
        }
    }
}

@Composable
private fun ControlToggle(checked: Boolean, icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit, state: String? = null) {
    val colors = callColors()
    IconToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        enabled = enabled,
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(if (checked) colors.controlOn else colors.control)
            .semantics {
                contentDescription = label
                role = Role.Switch
                if (state != null) stateDescription = state
            },
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = if (checked) colors.controlIconOn else colors.controlIcon)
    }
}

@Composable
private fun ControlButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = callColors()
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.control, contentColor = colors.controlIcon),
        modifier = Modifier.size(52.dp),
    ) {
        Icon(imageVector = icon, contentDescription = label)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoutePicker(state: CallScreenState) {
    ModalBottomSheet(onDismissRequest = { state.eventSink(CallScreenEvent.DismissRoutes) }, scrollable = false) {
        Text(
            text = stringResource(SpiralStrings.screen_native_call_audio_routes_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
        )
        state.audioRoutes.available.forEach { route ->
            val selected = route == state.audioRoutes.selected
            ListItem(
                leadingContent = ListItemContent.Icon(IconSource.Vector(routeIcon(route))),
                trailingContent = if (selected) ListItemContent.Icon(IconSource.Vector(CompoundIcons.Check())) else null,
                onClick = { state.eventSink(CallScreenEvent.SelectRoute(route)) },
                modifier = Modifier.semantics {
                    role = Role.RadioButton
                    this.selected = selected
                },
            ) {
                Text(routeName(route))
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun routeName(route: AudioRoute): String = when (route) {
    // The phone's own earpiece: Android has no «iPhone»; the name is the operator's to decide (W7 Q6)
    AudioRoute.Earpiece -> stringResource(SpiralStrings.screen_native_call_audio_route_iphone)
    AudioRoute.Speaker -> stringResource(SpiralStrings.screen_native_call_audio_route_speaker)
    is AudioRoute.External -> route.name
}

@Composable
private fun routeIcon(route: AudioRoute): ImageVector = when (route) {
    AudioRoute.Earpiece -> CompoundIcons.Earpiece()
    AudioRoute.Speaker -> CompoundIcons.VolumeOnSolid()
    is AudioRoute.External -> CompoundIcons.HeadphonesSolid()
}

@Composable
private fun CallAlertDialog(alert: CallAlert, eventSink: (CallScreenEvent) -> Unit, onOpenSettings: () -> Unit) {
    val dismiss = { eventSink(CallScreenEvent.DismissAlert) }
    when (alert) {
        is CallAlert.Failed -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_native_call_error_title),
            content = stringResource(alert.failure.text()),
            onSubmit = dismiss,
        )
        CallAlert.CameraFailed -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_native_call_camera_failed_title),
            content = stringResource(SpiralStrings.screen_native_call_camera_failed_message),
            onSubmit = dismiss,
        )
        CallAlert.CameraDenied -> ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_native_call_camera_denied_title),
            content = stringResource(SpiralStrings.screen_native_call_camera_denied_message),
            submitText = stringResource(SpiralStrings.screen_native_call_camera_denied_settings),
            onSubmitClick = {
                dismiss()
                onOpenSettings()
            },
            onDismiss = dismiss,
        )
        CallAlert.MicrophoneDenied -> ConfirmationDialog(
            title = stringResource(SpiralStrings.spiral_call_microphone_denied_title),
            content = stringResource(SpiralStrings.spiral_call_microphone_denied_message),
            submitText = stringResource(SpiralStrings.screen_native_call_camera_denied_settings),
            onSubmitClick = {
                dismiss()
                onOpenSettings()
            },
            onDismiss = dismiss,
        )
        CallAlert.PhoneCallActive -> ErrorDialog(
            title = stringResource(SpiralStrings.screen_native_call_error_title),
            content = stringResource(SpiralStrings.spiral_call_phone_call_active),
            submitText = stringResource(CommonStrings.action_ok),
            onSubmit = dismiss,
        )
    }
}

fun CallFailure.text(): Int = when (this) {
    CallFailure.COULD_NOT_JOIN -> SpiralStrings.screen_native_call_failure_join
    CallFailure.COULD_NOT_CONNECT_TO_CALL -> SpiralStrings.screen_native_call_failure_join_connection
    CallFailure.COULD_NOT_CONNECT_TO_JOIN -> SpiralStrings.screen_native_call_failure_joining_connection
    CallFailure.SERVER_UNREACHABLE -> SpiralStrings.screen_native_call_failure_server
    CallFailure.COULD_NOT_CONNECT -> SpiralStrings.screen_native_call_failure_connect
    CallFailure.DISCONNECTED -> SpiralStrings.screen_native_call_failure_disconnected
}
