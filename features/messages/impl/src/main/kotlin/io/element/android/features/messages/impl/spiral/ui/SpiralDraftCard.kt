/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.ProvideThemeColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardEvent
import io.element.android.features.messages.impl.spiral.drafts.SpiralDraftCardState
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.PostShape
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay

private const val DRAFT_MAX_WIDTH_DP = 316

/** A draft's card state, shared by its bubble and the line under it (I6 § 2.5 item 4): its row works it out once and provides it. */
@Suppress("CompositionLocalAllowlist") // Upstream's row draws the bubble and the line under it apart; the state reaches both only this way
internal val LocalSpiralDraftCard = compositionLocalOf<SpiralDraftCardState?> { null }

/**
 * The thread's live post couldn't be checked, whichever way, for a draft that could otherwise go: «Couldn't check», Retry first and «Publish
 * as new» beside it, never «Send», which could post a second one (1.0.4, spiral.21). A draft the crate refuses says only why: reading the
 * thread again wouldn't change that.
 */
private val SpiralDraftCardState.isUnchecked: Boolean
    get() = livePost == SpiralDraftCardState.LivePost.Unchecked &&
        (verdict == SpiralDraftCardState.Verdict.Checking || verdict == SpiralDraftCardState.Verdict.Sendable)

/** Why [state]'s draft can't go, or that its thread's live post couldn't be checked, in the words the card and its line say; none else. */
@Composable
private fun draftRefusal(state: SpiralDraftCardState): String? = when (state.verdict) {
    SpiralDraftCardState.Verdict.TooLarge -> stringResource(SpiralStrings.screen_room_interactive_post_too_large_to_send)
    SpiralDraftCardState.Verdict.BadDigest -> stringResource(SpiralStrings.screen_room_interactive_draft_bad_digest)
    SpiralDraftCardState.Verdict.Failed -> stringResource(CommonStrings.error_unknown)
    SpiralDraftCardState.Verdict.Checking, SpiralDraftCardState.Verdict.Sendable ->
        if (state.isUnchecked) stringResource(SpiralStrings.screen_room_interactive_draft_live_post_unknown) else null
}

/** How long a read runs before the card says «Checking…»: a quick answer never flashes it. */
private const val CHECKING_SHOWN_AFTER_MS = 250L

/**
 * A draft of a post from an agent of this server (I6 § 2.5, iOS `InteractiveDraftRoomTimelineView`): its live preview at the draft's shape
 * (its face while it starts, below API 34, and for a draft that can't go), then Send (or «Update the post» with «Publish as new» when the
 * thread has a live post). Buttons that can't act are off, not hidden, and TalkBack reads the reason as their value; the reason itself, or
 * the version, is the line under the bubble ([SpiralDraftLine]). A finger held on the preview opens the row's menu ([onLongClick], Q3).
 */
@Composable
internal fun SpiralDraftView(
    content: SpiralDraftContent,
    state: SpiralDraftCardState,
    onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val version = content.version?.let { stringResource(SpiralStrings.screen_room_interactive_draft_version, it.toInt()) }
    val reason = draftRefusal(state)
    val isSendable = state.verdict == SpiralDraftCardState.Verdict.Sendable && !state.isPublishing
    // The first read: one neutral button, never a «Send» that turns into «Update»
    val isFirstCheck = state.livePost == SpiralDraftCardState.LivePost.Checking
    // Any read: nothing goes meanwhile, and a read over an answer keeps that answer's buttons where they are
    val isChecking = isFirstCheck || state.isRechecking
    val showsChecking = isChecking && rememberShownAfter(isChecking, CHECKING_SHOWN_AFTER_MS)
    val offValue = Modifier.semantics { reason?.let { stateDescription = it } }
    BoxWithConstraints(modifier = modifier.widthIn(max = DRAFT_MAX_WIDTH_DP.dp)) {
        val width = minOf(maxWidth.value.toInt(), DRAFT_MAX_WIDTH_DP)
        val size = PostShape.size(content.displayAspect, maxWidth = width, maxTallHeight = PostShape.MAX_TALL_HEIGHT_DP)
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .padding(bottom = 8.dp)
                .onSizeChanged { onContentLayoutChange(ContentAvoidingLayoutData(contentWidth = it.width, contentHeight = it.height)) },
        ) {
            DraftPreview(content.title, version, state, size, onLongClick)
            if (state.isUnchecked) {
                // Retry first, at the primary button's place: nothing is offered as if nothing was published
                Button(
                    text = stringResource(CommonStrings.action_retry),
                    onClick = { state.eventSink(SpiralDraftCardEvent.RetryCheck) },
                    enabled = !isChecking,
                    showProgress = showsChecking,
                    size = ButtonSize.Medium,
                    leadingIcon = IconSource.Vector(CompoundIcons.Restart()),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).then(offValue),
                )
            } else {
                // While the thread's first read runs, the same button says it checks, at the same size, its spinner after a moment
                Button(
                    text = when {
                        isFirstCheck -> stringResource(SpiralStrings.screen_room_interactive_draft_checking)
                        state.canUpdate -> stringResource(SpiralStrings.screen_room_interactive_post_update)
                        else -> stringResource(CommonStrings.action_send)
                    },
                    onClick = { state.eventSink(SpiralDraftCardEvent.Send) },
                    enabled = isSendable && !isChecking,
                    showProgress = state.isPublishing || showsChecking,
                    size = ButtonSize.Medium,
                    leadingIcon = IconSource.Vector(CompoundIcons.Send()),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).then(offValue),
                )
            }
            if (state.canUpdate || state.isUnchecked) {
                TextButton(
                    text = stringResource(SpiralStrings.screen_room_interactive_post_publish_new),
                    onClick = { state.eventSink(SpiralDraftCardEvent.PublishAsNew) },
                    enabled = isSendable && !isChecking,
                    size = ButtonSize.Medium,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).then(offValue),
                )
            }
        }
    }
}

/** Whether [isOn] has held for [afterMs]; at once in a preview, which runs no effects. */
@Composable
private fun rememberShownAfter(isOn: Boolean, afterMs: Long): Boolean {
    if (LocalInspectionMode.current) return isOn
    val isShown by produceState(false, isOn) {
        value = false
        if (isOn) {
            delay(afterMs)
            value = true
        }
    }
    return isShown
}

/**
 * The draft's line under its bubble, where reactions hang (I6 § 2.5 item 4, `DRV:153-159`): its version in secondary text, or why it can't
 * go or that its thread's live post couldn't be checked, in red, on a chat-background chip. Seen only: TalkBack reads the version in the
 * preview's label and the reason as the buttons' value.
 */
@Composable
internal fun SpiralDraftLine(content: SpiralDraftContent, state: SpiralDraftCardState, modifier: Modifier = Modifier) {
    val reason = draftRefusal(state)
    val line = reason ?: content.version?.let { stringResource(SpiralStrings.screen_room_interactive_draft_version, it.toInt()) } ?: return
    // Each line its own capsule, as a date or a state on the canvas
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier.padding(horizontal = 6.dp, vertical = 2.dp).semantics { hideFromAccessibility() },
    ) {
        Text(
            text = line,
            style = ElementTheme.typography.fontBodyXsRegular,
            color = if (reason != null) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary,
            modifier = Modifier.chatBackgroundChip(),
        )
    }
}

/**
 * The draft's preview in its row's timeline (I6 § 2.9): its app at the draft's shape, its face as the cover until the app shows. Its face
 * alone where there is no timeline (a preview of the screen) or nothing to play yet.
 */
@Composable
private fun DraftPreview(title: String, version: String?, state: SpiralDraftCardState, size: PostShape.Size, onLongClick: (() -> Unit)?) {
    // The theme's colours on any bubble, as the post's page has them (`SpiralPostView`)
    ProvideThemeColors { DraftPreviewInTheme(title, version, state, size, onLongClick) }
}

@Composable
private fun DraftPreviewInTheme(title: String, version: String?, state: SpiralDraftCardState, size: PostShape.Size, onLongClick: (() -> Unit)?) {
    val timeline = LocalSpiralPostTimeline.current
    val ref = state.preview
    val isChecking = state.verdict == SpiralDraftCardState.Verdict.Checking
    if (timeline == null || ref == null) {
        DraftFace(title, version, isChecking = isChecking, size)
        return
    }
    // The same box before, while and after the app starts, so nothing moves; a start that keeps failing leaves the face (§ 2.5)
    val shape = Modifier.size(size.width.dp, size.height.dp).clip(LocalSpiralPostFit.current.shape)
    timeline.Post(ref, shape, onLongClick) { cover ->
        // A runtime this app doesn't carry still goes: the post asks for it, and newer apps play it (as iOS sends it,
        // `TimelineViewModel+InteractiveDraft.swift:68-70`); the face says why it doesn't play here
        val note = stringResource(SpiralStrings.spiral_app_needs_update).takeIf { cover.needsNewerApp }
        DraftFace(title, version, isChecking = cover.isLoading, size, note)
    }
}

/**
 * The draft's face at its shape: the posts' icon, the title, and [note] under it (why it doesn't play here); the posts' spinner while the
 * verdict is worked out. TalkBack reads the title, the version and the note.
 */
@Composable
private fun DraftFace(title: String, version: String?, isChecking: Boolean, size: PostShape.Size, note: String? = null) {
    val label = stringResource(SpiralStrings.a11y_spiral_app_post, listOfNotNull(title, version, note).joinToString(", "))
    Box(
        modifier = Modifier
            .size(size.width.dp, size.height.dp)
            .clip(LocalSpiralPostFit.current.shape)
            .background(ElementTheme.colors.bgSubtleSecondary)
            .semantics(mergeDescendants = true) { contentDescription = label },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.align(Alignment.Center).padding(16.dp),
        ) {
            Icon(imageVector = CompoundIcons.Extensions(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
            Text(text = title, style = spiralCardTitleStyle(), color = ElementTheme.colors.textPrimary, maxLines = 2)
            if (note != null) Text(text = note, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
        }
        if (isChecking) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(16.dp))
        }
    }
}

/** «Code» (I6 § 2.5.6, iOS `InteractiveDraftCodeView`): the draft's source, monospaced, selectable and scrollable, under its title. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpiralDraftCodeSheet(title: String, code: String, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, scrollable = false) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(text = title, style = ElementTheme.typography.fontHeadingSmMedium, color = ElementTheme.colors.textPrimary)
            SelectionContainer(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState()),
            ) {
                Text(
                    text = code,
                    style = ElementTheme.typography.fontBodySmRegular.copy(fontFamily = FontFamily.Monospace),
                    color = ElementTheme.colors.textPrimary,
                )
            }
            TextButton(
                text = stringResource(CommonStrings.action_done),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            )
        }
    }
}
