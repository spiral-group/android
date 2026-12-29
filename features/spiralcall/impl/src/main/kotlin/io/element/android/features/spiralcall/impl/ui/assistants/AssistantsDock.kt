/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.impl.R
import io.element.android.features.spiralcall.impl.ui.textWidth
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.calls.AssistantDockButton
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The four buttons (W8 § 10.2, iOS `NativeCallAssistantDockView`): filled while on, ringed while asked for, red where refused, a spinner in
 * the glyph's place while Rust works on a tap. Every state has the same size. At a large text size they stand two by two, so that no name
 * is cut.
 */
@Composable
internal fun AssistantsDock(state: AssistantsDockState, onTap: (AssistantJob) -> Unit, modifier: Modifier = Modifier) {
    val rows = if (textWidth() < STACKED_BELOW_DP) state.buttons.chunked(2) else listOf(state.buttons)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in rows) {
            Row(Modifier.fillMaxWidth()) {
                for (button in row) JobButton(button, state, onTap = { onTap(button.job) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun JobButton(button: AssistantDockButton, dock: AssistantsDockState, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val coverAgent = dock.coverAgent
    val isCovered = button.cover == RecordingCover.Phase.Recording
    // The covered «Recording» says whose it is; a busy switch takes the newer tap
    val takesTaps = dock.isInteractive && (button.isEnabled || isCovered) && (!button.isBusy || button.takesTapsWhileBusy)
    val name = stringResource(button.job.title)
    val label = when (button.cover) {
        RecordingCover.Phase.Recording -> stringResource(SpiralStrings.screen_native_call_assistants_recording_covered_button)
        RecordingCover.Phase.Stopped -> stringResource(SpiralStrings.screen_native_call_assistants_recording_continue)
        null -> name
    }
    val busy = stringResource(CommonStrings.common_please_wait)
    val value = when {
        button.isBusy -> busy
        button.cover != null -> label
        // On, off and these are all a screen reader has of a ring and a red mark
        button.isRefused -> dock.refusedFor?.words()
        button.isPending -> dock.waitsFor?.words()
        else -> null
    }
    // What can't be done now is dim, on the way and while it is read too; what is on, asked for or refused never is
    val hasState = listOf(button.isOn, button.isPending, button.isRefused, button.isBusy).any { it }
    val ink = if (hasState || button.isEnabled && dock.isInteractive) 1f else UNAVAILABLE
    Column(
        modifier = modifier
            .clearAndSetSemantics {
                contentDescription = name
                // On and off as TalkBack says them
                role = Role.Switch
                toggleableState = ToggleableState(button.isOn)
                if (value != null) stateDescription = value
                if (takesTaps) {
                    onClick {
                        onTap()
                        true
                    }
                } else {
                    disabled()
                }
            }
            .clip(RoundedCornerShape(16.dp)) // raw: the ripple of a round button and its name
            .clickable(enabled = takesTaps, onClick = onTap)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            JobCircle(button, Modifier.alpha(ink))
            if (isCovered && coverAgent != null) {
                Box(Modifier.align(Alignment.BottomEnd).background(ElementTheme.colors.bgCanvasDefault, CircleShape).padding(2.dp)) {
                    AgentAvatar(coverAgent, AvatarSize.SpaceMember)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            style = ElementTheme.typography.fontBodySmMedium,
            color = if (button.isRefused) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alpha(ink),
        )
    }
}

@Composable
private fun JobCircle(button: AssistantDockButton, modifier: Modifier = Modifier) {
    val isFilled = button.isOn && !button.isRefused
    val ink = when {
        button.isRefused -> ElementTheme.colors.iconCriticalPrimary
        isFilled -> ElementTheme.colors.iconOnSolidPrimary
        else -> ElementTheme.colors.iconPrimary
    }
    val ring = when {
        button.isRefused -> ElementTheme.colors.borderCriticalPrimary
        button.isPending -> ElementTheme.colors.bgAccentRest
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .size(56.dp)
            .background(if (isFilled) ElementTheme.colors.bgAccentRest else ElementTheme.colors.bgSubtleSecondary, CircleShape)
            .border(2.dp, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (button.isBusy) {
            CircularProgressIndicator(Modifier.size(24.dp), color = ink, strokeWidth = 2.dp)
        } else {
            Icon(if (button.isRefused) CompoundIcons.Error() else button.job.icon.vector(), contentDescription = null, tint = ink)
        }
    }
}

private val AssistantJob.title: Int
    get() = when (this) {
        AssistantJob.Translation -> SpiralStrings.screen_native_call_assistants_job_translation
        AssistantJob.Summary -> SpiralStrings.screen_native_call_assistants_job_summary
        AssistantJob.Recording -> SpiralStrings.screen_native_call_assistants_recording
        AssistantJob.Conversation -> SpiralStrings.screen_native_call_assistants_job_conversation
    }

private val AssistantJob.icon: AssistantsIcon
    get() = when (this) {
        AssistantJob.Translation -> AssistantsIcon.Translate
        AssistantJob.Summary -> AssistantsIcon.Notes
        AssistantJob.Recording -> AssistantsIcon.Recording
        AssistantJob.Conversation -> AssistantsIcon.Talk
    }

@Composable
internal fun AssistantsIcon.vector(): ImageVector = when (this) {
    AssistantsIcon.Translate -> CompoundIcons.Translate()
    AssistantsIcon.Notes -> CompoundIcons.Edit()
    AssistantsIcon.Recording -> ImageVector.vectorResource(R.drawable.ic_call_record)
    AssistantsIcon.Talk -> ImageVector.vectorResource(R.drawable.ic_call_talk)
    AssistantsIcon.Listening -> CompoundIcons.Earpiece()
    AssistantsIcon.Error -> CompoundIcons.Error()
    AssistantsIcon.Paused -> CompoundIcons.Pause()
    AssistantsIcon.People -> CompoundIcons.Group()
    AssistantsIcon.Lock -> CompoundIcons.Lock()
    AssistantsIcon.Limit -> CompoundIcons.Time()
    AssistantsIcon.Muted -> CompoundIcons.MicOff()
    AssistantsIcon.Offline -> CompoundIcons.Offline()
    AssistantsIcon.Remove -> CompoundIcons.Leave()
}

private const val UNAVAILABLE = 0.4f
