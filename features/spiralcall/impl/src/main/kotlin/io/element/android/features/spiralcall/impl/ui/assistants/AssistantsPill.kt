/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.impl.ui.CapsuleAgent
import io.element.android.features.spiralcall.impl.ui.LineAndTail
import io.element.android.features.spiralcall.impl.ui.callColors
import io.element.android.features.spiralcall.impl.ui.voice.FaceInAura
import io.element.android.features.spiralcall.impl.ui.voice.LocalCallVoices
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.calls.AgentPill
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * The assistants' pill (W8 § 8, over the controls; iOS `NativeCallAgentBlock`): one line on what the assistant Rust names does for the
 * call, its voice round its face, and on the face's corner the second assistant's, or «+N» for more. A tap opens the sheet. It is there
 * while an assistant is in the call or mine is on its way; its row over the controls opens for it. Recording is the head's REC, never said here.
 *
 * [isAcross]: over the controls it takes all the width it is given, theirs, so that nothing it says changes it: the face and the words keep to
 * its start, what the assistant works with to its end. Large text may take two lines there, and the pill is taller. Beside the controls it is
 * as wide as its words, in one line.
 */
@Composable
internal fun AssistantsPill(
    state: AssistantsPillState,
    onClick: () -> Unit,
    isAcross: Boolean,
    modifier: Modifier = Modifier,
    /** Whose voice the stage draws already: one voice moves one drawing. */
    stageVoice: String? = null,
    /** An event stands in its place: it is neither tapped nor read out. */
    isCovered: Boolean = false,
) {
    val colors = callColors()
    val spoken = state.spoken.words()
    val hint = stringResource(SpiralStrings.a11y_native_call_agent_block_hint)
    Box(
        modifier = modifier
            .clearAndSetSemantics {
                if (isCovered) return@clearAndSetSemantics
                contentDescription = spoken
                role = Role.Button
                onClick(label = hint) {
                    onClick()
                    true
                }
            },
    ) {
        // The pill's shape is the tap's light alone: a voice at its loudest crosses the edge, as on iOS
        Box(Modifier.matchParentSize().clip(CircleShape).background(colors.control).clickable(enabled = !isCovered, onClick = onClick))
        Row(
            modifier = Modifier.heightIn(min = 48.dp).padding(start = 8.dp, end = 16.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Under an event its voice is the event's to draw
            CompositionLocalProvider(LocalCallVoices provides LocalCallVoices.current.takeUnless { isCovered }) { PillSlot(state, stageVoice) }
            // The languages in full are what a screen reader hears
            LineAndTail(
                line = { PillLine(state, isAcross) },
                tail = {
                    state.chip?.let { PillChip(it) }
                    if (isAcross) state.chip?.shorter()?.let { PillChip(it) }
                },
                gap = 8.dp,
                modifier = Modifier.weight(1f, fill = isAcross),
            )
        }
    }
}

@Composable
private fun PillLine(state: AssistantsPillState, isAcross: Boolean) {
    AnimatedContent(
        targetState = state.line,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "pill",
    ) { line ->
        // Two lines shrink with their letters
        val style = ElementTheme.typography.fontBodyMdMedium.let { if (isAcross) it.copy(lineHeight = 1.25.em) else it }
        // Words too long for their place give up what the large text added, and no more than that
        val smallest = with(LocalDensity.current) { style.fontSize.value.dp.toSp() }
        BasicText(
            text = line.words(),
            style = style.copy(color = callColors().ink),
            modifier = if (isAcross) Modifier.padding(vertical = 3.dp).heightIn(max = TWO_LINES) else Modifier,
            maxLines = if (isAcross) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = if (smallest < style.fontSize) TextAutoSize.StepBased(minFontSize = smallest, maxFontSize = style.fontSize) else null,
        )
    }
}

/** The picture and what stands on its corner, in the same 32 dp whatever they are: the words beside them never move. */
@Composable
private fun PillSlot(state: AssistantsPillState, stageVoice: String?) {
    Box(Modifier.size(32.dp)) {
        AnimatedContent(
            targetState = state,
            contentKey = { Triple(it.slot == AgentPill.Slot.Failure, it.slot == AgentPill.Slot.Paused, it.agent.userId) },
            transitionSpec = { fadeIn(tween(SLOT_FADE_MS)) togetherWith fadeOut(tween(SLOT_FADE_MS)) using null },
            label = "slot",
        ) { PillPicture(it, stageVoice) }
        val corner = Modifier.align(Alignment.BottomEnd).offset(x = 5.dp, y = 3.dp)
        val second = state.second
        when {
            second != null -> SecondFace(second, stageVoice, corner)
            state.others > 0 -> OthersCount(state.others, corner)
        }
    }
}

@Composable
private fun PillPicture(state: AssistantsPillState, stageVoice: String?) {
    val colors = callColors()
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        val agent = state.agent
        when {
            state.slot == AgentPill.Slot.Failure ->
                Icon(CompoundIcons.ErrorSolid(), contentDescription = null, tint = colors.critical)
            state.slot == AgentPill.Slot.Paused -> Icon(CompoundIcons.PauseSolid(), contentDescription = null, tint = colors.controlIcon)
            else -> {
                val strength by animateFloatAsState(if (state.slot == AgentPill.Slot.DimmedAvatar) DIMMED else 1f, tween(SLOT_FADE_MS), label = "dimmed")
                VoicedAgent(agent, stageVoice) { AgentAvatar(agent, AvatarSize.UserListItem, Modifier.graphicsLayer { alpha = strength }) }
            }
        }
    }
}

/** [face] of [agent] in its Halo: a small Aura, of which nothing is left in silence. */
@Composable
internal fun VoicedAgent(agent: CapsuleAgent, stageVoice: String?, modifier: Modifier = Modifier, face: @Composable () -> Unit) =
    FaceInAura(agent.userId.takeUnless { it == stageVoice }, modifier, restingVisibility = 0f, face = face)

/** The second assistant's, cut out of the first one's. */
@Composable
private fun SecondFace(agent: CapsuleAgent, stageVoice: String?, modifier: Modifier = Modifier) {
    VoicedAgent(agent, stageVoice, modifier) {
        Avatar(
            avatarData = AvatarData(id = agent.userId, name = agent.name, url = agent.avatarUrl, size = AvatarSize.UserListItem),
            avatarType = AvatarType.User,
            forcedAvatarSize = CORNER,
            showsAgentBadge = false,
            modifier = Modifier.cutOut(),
        )
    }
}

/** A count, written the same in every language, and in the same size: it is a mark on a picture. */
@Composable
private fun OthersCount(count: Int, modifier: Modifier = Modifier) {
    val ink = callColors().ink
    Box(modifier.size(CORNER).cutOut().background(ink.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
        val size = with(LocalDensity.current) { (if (count < 10) 9.dp else 7.dp).toSp() }
        Text(text = "+$count", style = ElementTheme.typography.fontBodyXsMedium.copy(fontSize = size, lineHeight = size), color = ink, maxLines = 1)
    }
}

@Composable
private fun Modifier.cutOut(): Modifier {
    val ground = callColors().control
    return drawBehind { drawCircle(ground, size.minDimension / 2 + CUT.toPx()) }
}

@Composable
private fun PillChip(chip: AgentPill.Chip) {
    val ink = callColors().secondaryInk
    val icon = when (chip) {
        AgentPill.Chip.Listening -> AssistantsIcon.Listening.vector()
        is AgentPill.Chip.Translation -> CompoundIcons.Translate()
        AgentPill.Chip.OriginalVoice -> CompoundIcons.VolumeOn()
        AgentPill.Chip.Notes -> AssistantsIcon.Notes.vector()
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
        if (chip is AgentPill.Chip.Translation) {
            val codes = chip.codes + listOfNotNull("+${chip.more}".takeIf { chip.more > 0 })
            val line = codes.joinToString(" · ") // dot: codes, not words, as iOS in every language
            Text(line, style = ElementTheme.typography.fontBodySmMedium, color = ink, maxLines = 1)
        }
    }
}

/** The first language and how many more: what a narrow phone has room for. */
private fun AgentPill.Chip.shorter(): AgentPill.Chip? =
    (this as? AgentPill.Chip.Translation)?.takeIf { it.codes.size > 1 }?.let { AgentPill.Chip.Translation(it.codes.take(1), it.more + it.codes.size - 1) }

@Composable
internal fun AgentAvatar(agent: CapsuleAgent, size: AvatarSize, modifier: Modifier = Modifier) {
    Avatar(
        avatarData = AvatarData(id = agent.userId, name = agent.name, url = agent.avatarUrl, size = size),
        avatarType = AvatarType.User,
        modifier = modifier,
    )
}

/** Tells a screen reader that mine came, left or failed, whether the sheet is open or not. */
@Composable
internal fun AssistantsNewsTold(news: AssistantsNews?) {
    val words = news?.text?.words() ?: return
    val view = LocalView.current
    // Kept through a rotation: the same news isn't told twice
    var told by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(news.id) {
        if (told == news.id) return@LaunchedEffect
        told = news.id
        // A live region says nothing of a node that is new
        @Suppress("DEPRECATION")
        view.announceForAccessibility(words)
    }
}

private const val DIMMED = 0.45f
private const val SLOT_FADE_MS = 200
private val CORNER = 16.dp

/** Two lines at their largest: the pill is 56 dp then. One line, or two at the normal size, stay in its 48. */
private val TWO_LINES = 46.dp
private val CUT = 1.5.dp
