/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.icu.text.ListFormatter
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.impl.language.languageName
import io.element.android.features.spiralcall.impl.ui.assistants.AgentAvatar
import io.element.android.features.spiralcall.impl.ui.assistants.VoicedAgent
import io.element.android.features.spiralcall.impl.ui.assistants.windowHeight
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.spiral.strings.SpiralStrings
import java.util.Locale

/**
 * What the call's translation tells, for a moment (W8 § 7.4): it grows out of the assistants' pill and stands in its place (iOS
 * `NativeCallAgentBlock`), or in the head of a phone on its side, which has no height for it there. Nothing round it moves, and it never
 * reaches the controls. TalkBack hears each event once; one that asks something of the person taps the hand, unless the phone is at the ear.
 */
@Composable
internal fun CallCapsule(
    capsule: CapsuleState?,
    eventSink: (CallScreenEvent) -> Unit,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.BottomCenter,
    stageVoice: String? = null,
) {
    AnimatedContent(
        targetState = capsule,
        contentKey = { it?.id },
        transitionSpec = {
            fadeIn(EventFade) + scaleIn(EventSpring, initialScale = EVENT_SCALE) togetherWith
                fadeOut(EventFade) + scaleOut(EventSpring, targetScale = EVENT_SCALE) using null
        },
        contentAlignment = contentAlignment,
        label = "capsule",
        modifier = modifier,
    ) { shown ->
        if (shown != null) CapsuleBody(shown, eventSink, stageVoice)
    }
}

/** iOS's `spring(duration: 0.45, bounce: 0.2)`: the pill and what it tells take each other's place. The fade doesn't bounce. */
internal val EventSpring: FiniteAnimationSpec<Float> = spring(dampingRatio = 0.8f, stiffness = 195f)
internal val EventFade: FiniteAnimationSpec<Float> = spring(stiffness = 195f)
internal const val EVENT_SCALE = 0.92f

/** Told and tapped apart from where it is drawn: a phone turned on its side draws it elsewhere. */
@Composable
internal fun CapsuleArrival(capsule: CapsuleState, isAtEar: Boolean) {
    // Kept through a rotation: the same event isn't told twice
    var told by rememberSaveable { mutableLongStateOf(0L) }
    val words = listOfNotNull(capsuleWho(capsule), capsuleLine(capsule)).joinToString(". ")
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(capsule.id) {
        if (told == capsule.id) return@LaunchedEffect
        told = capsule.id
        // A live region says nothing of a node that is new
        @Suppress("DEPRECATION")
        view.announceForAccessibility(words)
        if (capsule.action != null && !isAtEar) haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
    }
}

@Composable
private fun CapsuleBody(capsule: CapsuleState, eventSink: (CallScreenEvent) -> Unit, stageVoice: String?) {
    val shape = RoundedCornerShape(24.dp) // raw: iOS's call shapes
    val container = Modifier
        .widthIn(max = 480.dp)
        .fillMaxWidth()
        .clip(shape)
        .background(callColors().control)
        .then(
            if (capsule.canOpen) {
                Modifier.clickable(role = Role.Button) { eventSink(CallScreenEvent.OpenOwnAssistant) }
            } else {
                Modifier
            }
        )
        .heightIn(min = 56.dp)
        .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
    val isLow = windowHeight() < LOW_WINDOW
    WordsAndButton(
        words = { CapsuleWords(capsule, stageVoice, whoLines = if (isLow) 3 else 5) },
        button = { CapsuleButton(capsule, eventSink) },
        // Over the controls it is as wide as they are, whatever the window's width; a low window has it as wide as the window lets it
        leastWords = when {
            !isLow -> WORDS_BESIDE * LocalDensity.current.fontScale
            textWidth() < WIDE_CAPSULE_DP -> Dp.Infinity
            else -> 0.dp
        },
        modifier = container,
    )
}

/** The button after the words, or under them rather than break one of them or leave them less than [leastWords]. */
@Composable
private fun WordsAndButton(words: @Composable () -> Unit, button: @Composable () -> Unit, leastWords: Dp, modifier: Modifier = Modifier) {
    Layout(contents = listOf(words, button), modifier = modifier) { (allWords, buttons), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val said = allWords.first()
        val pressed = buttons.firstOrNull()?.measure(loose)
        val room = constraints.maxWidth - if (pressed == null) 0 else pressed.width + BUTTON_GAP.roundToPx()
        val isBeside = pressed == null || room >= maxOf(leastWords.roundToPx(), said.minIntrinsicWidth(loose.maxHeight))
        val told = said.measure(if (isBeside) loose.copy(maxWidth = room) else loose)
        val button = pressed?.height ?: 0
        val height = maxOf(if (isBeside) maxOf(told.height, button) else told.height + BUTTON_UNDER.roundToPx() + button, constraints.minHeight)
        layout(constraints.maxWidth, height) {
            told.placeRelative(0, if (isBeside) Alignment.CenterVertically.align(told.height, height) else 0)
            pressed?.placeRelative(
                constraints.maxWidth - pressed.width,
                if (isBeside) Alignment.CenterVertically.align(button, height) else height - button,
            )
        }
    }
}

@Composable
private fun CapsuleWords(capsule: CapsuleState, stageVoice: String?, whoLines: Int) {
    val colors = callColors()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val agent = capsule.agent
        if (agent != null) {
            VoicedAgent(agent, stageVoice) { AgentAvatar(agent, AvatarSize.UserListItem) }
        } else {
            Icon(imageVector = CompoundIcons.Translate(), contentDescription = null, tint = colors.controlIcon)
        }
        // Read as one; where the capsule itself is a button, its words are that button's
        Column(modifier = if (capsule.canOpen) Modifier else Modifier.semantics(mergeDescendants = true) {}) {
            capsuleWho(capsule)?.let { who ->
                Text(
                    text = who.brokenAtHyphens(),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = colors.secondaryInk,
                    maxLines = whoLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(text = capsuleLine(capsule).brokenAtHyphens(), style = ElementTheme.typography.fontBodyMdMedium, color = colors.ink)
        }
    }
}

/** Where large text leaves its label no room for the button's own padding, it is as wide as the card lets it, under the words. */
@Composable
private fun CapsuleButton(capsule: CapsuleState, eventSink: (CallScreenEvent) -> Unit) {
    val label = when (capsule.action ?: return) {
        CapsuleAction.Listen -> SpiralStrings.screen_native_call_capsule_listen
        CapsuleAction.Continue -> SpiralStrings.screen_native_call_capsule_continue
        CapsuleAction.Undo -> SpiralStrings.screen_native_call_capsule_undo
        CapsuleAction.Change -> SpiralStrings.screen_native_call_capsule_change
    }
    val text = stringResource(label)
    val textWidth = rememberTextMeasurer().measure(text, ElementTheme.typography.fontBodyLgMedium, maxLines = 1).size.width
    BoxWithConstraints {
        val isTight = textWidth + with(LocalDensity.current) { BUTTON_PADDING.roundToPx() } * 2 > constraints.maxWidth
        Button(
            text = text,
            onClick = { eventSink(CallScreenEvent.RunCapsuleAction(capsule.id)) },
            modifier = if (isTight) Modifier.fillMaxWidth() else Modifier,
            enabled = capsule.isActionEnabled,
            size = if (isTight) ButtonSize.MediumLowPadding else ButtonSize.Medium,
        )
    }
}

/** Whose assistant it is about, and for a stop what they did; null when nobody could be named. */
@Composable
private fun capsuleWho(capsule: CapsuleState): String? {
    val agent = capsule.agent ?: return stringResource(SpiralStrings.screen_native_call_agent_pill_your_assistant)
    val assistant = capsule.owner?.let { stringResource(SpiralStrings.screen_native_call_assistants_owner_assistant, it) } ?: agent.name
    val whose = capsule.owner ?: agent.name ?: return null
    return when ((capsule.event as? SpiralCapsuleEvent.Stopped)?.reason) {
        SpiralCapsuleEvent.Stopped.Reason.Limit -> stringResource(SpiralStrings.screen_native_call_capsule_stopped_limit, whose)
        SpiralCapsuleEvent.Stopped.Reason.Owner -> stringResource(SpiralStrings.screen_native_call_capsule_stopped_owner, whose)
        SpiralCapsuleEvent.Stopped.Reason.OwnerLeft -> stringResource(SpiralStrings.screen_native_call_capsule_stopped_owner_left, whose)
        SpiralCapsuleEvent.Stopped.Reason.Ended, null -> assistant
    }
}

@Composable
private fun capsuleLine(capsule: CapsuleState): String {
    val language = languageName(capsule.language.code, LocalConfiguration.current.locales[0], capsule.language.catalogName)
    return when (capsule.event) {
        is SpiralCapsuleEvent.Available -> stringResource(SpiralStrings.screen_native_call_capsule_available, language)
        is SpiralCapsuleEvent.Stopped -> stringResource(SpiralStrings.screen_native_call_capsule_stopped)
        is SpiralCapsuleEvent.ToolSwitchedOn -> stringResource(SpiralStrings.screen_native_call_capsule_tool)
        is SpiralCapsuleEvent.OwnTranslating -> if (capsule.speakers.isEmpty()) {
            stringResource(SpiralStrings.screen_native_call_assistants_translating, language)
        } else {
            val speakers = joined(capsule.speakers, LocalConfiguration.current.locales[0])
            stringResource(SpiralStrings.screen_native_call_capsule_own_translating, speakers, language)
        }
        is SpiralCapsuleEvent.TranslatingYou -> stringResource(SpiralStrings.screen_native_call_capsule_translating_you, language)
    }
}

/** A double name goes on to the next line after its hyphen; Android has no break there, and cuts its second half anywhere. */
private fun String.brokenAtHyphens() = replace("-", "-\u200B")

/** «Mira, Taras and Oksana», as the language joins them; Android tells that from 8 on. */
internal fun joined(names: List<String>, locale: Locale): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ListFormatter.getInstance(locale).format(names) else names.joinToString(", ")

private val BUTTON_GAP = 12.dp
private val BUTTON_UNDER = 8.dp

/** What [ButtonSize.Medium] has at each end of its label. */
private val BUTTON_PADDING = 24.dp

/** What the words need beside the button at the normal text size, their picture with it. */
private val WORDS_BESIDE = 154.dp

/** The [textWidth] from which the words and the button share a row in a low window. */
private const val WIDE_CAPSULE_DP = 340f
