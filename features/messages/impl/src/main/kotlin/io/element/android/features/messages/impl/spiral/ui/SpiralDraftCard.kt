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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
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
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.PostShape
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay

private const val DRAFT_MAX_WIDTH_DP = 316

/** The test tag of a draft face's Retry, whichever way it is drawn. */
internal const val DRAFT_RETRY_TAG = "spiral-draft-retry"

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
    SpiralDraftCardState.Verdict.SentInClear -> stringResource(SpiralStrings.screen_post_not_opened_unencrypted)
    // Its file is gone from the server: nothing will open it again (iOS, 1.0.5 large posts)
    SpiralDraftCardState.Verdict.FileGone -> stringResource(SpiralStrings.screen_room_interactive_draft_file_gone)
    // Its file couldn't be read now: the face says so, with Retry; nothing under the bubble claims more
    SpiralDraftCardState.Verdict.Unavailable -> null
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
        // Nothing to open: no preview to retry; a file that couldn't be read is read again
        val fileUnavailable = state.verdict == SpiralDraftCardState.Verdict.Unavailable
        val face = draftFace(title, version, opens = false, needsNewerApp = false, startsRanOut = false, isStarting = false, fileUnavailable)
        DraftFace(face, title, isChecking = isChecking, size, onRetry = { state.eventSink(SpiralDraftCardEvent.RetryRead) })
        return
    }
    // The same box before, while and after the app starts, so nothing moves; a start that keeps failing leaves the face (§ 2.5), which
    // says so with Retry once the preview's own restarts ran out (1.0.5, iOS `DraftPreview.offersRetry`)
    val shape = Modifier.size(size.width.dp, size.height.dp).clip(LocalSpiralPostFit.current.shape)
    timeline.Post(ref, shape, onLongClick) { cover ->
        // A runtime this app doesn't carry still goes: the post asks for it, and newer apps play it (as iOS sends it,
        // `TimelineViewModel+InteractiveDraft.swift:68-70`); the face says why it doesn't play here
        val face = draftFace(
            title = title,
            version = version,
            opens = true,
            needsNewerApp = cover.needsNewerApp,
            startsRanOut = cover.failure != null,
            isStarting = cover.isLoading,
            fileUnavailable = false,
        )
        DraftFace(face, title, isChecking = cover.isLoading, size, onRetry = { timeline.retry(ref) })
    }
}

/** [SpiralDraftFace.of] in the reader's words. */
@Composable
private fun draftFace(
    title: String,
    version: String?,
    opens: Boolean,
    needsNewerApp: Boolean,
    startsRanOut: Boolean,
    isStarting: Boolean,
    fileUnavailable: Boolean,
): SpiralDraftFace {
    val labelFormat = stringResource(SpiralStrings.a11y_spiral_app_post)
    val words = SpiralDraftFace.Words(
        needsNewerApp = stringResource(SpiralStrings.spiral_app_needs_update),
        failedToStart = stringResource(SpiralStrings.screen_post_failed_to_start),
        tryLater = stringResource(SpiralStrings.screen_post_try_again_later),
        label = { labelFormat.format(it) },
    )
    return SpiralDraftFace.of(title, version, opens, needsNewerApp, startsRanOut, isStarting, fileUnavailable, words)
}

/** Retry alone, on a face too short for anything beside it: its words no larger than this, so it stays inside the face, off Send. */
private const val RETRY_ALONE_MAX_FONT_SCALE = 1.3f

/**
 * The draft's face at its shape: the posts' icon, the title, and its [face]'s note under it (why it doesn't play here, or that its preview
 * couldn't start, with Retry: [RetryFace]); the posts' spinner while the verdict is worked out or a start runs. TalkBack reads the face's
 * label, and Retry is its action.
 */
@Composable
private fun DraftFace(face: SpiralDraftFace, title: String, isChecking: Boolean, size: PostShape.Size, onRetry: () -> Unit = {}) {
    val retryLabel = stringResource(CommonStrings.action_retry)
    val retryAction = CustomAccessibilityAction(retryLabel) {
        onRetry()
        true
    }.takeIf { face.offersRetry }
    Box(
        modifier = Modifier
            .size(size.width.dp, size.height.dp)
            .clip(LocalSpiralPostFit.current.shape)
            .background(ElementTheme.colors.bgSubtleSecondary)
            .semantics(mergeDescendants = true) {
                contentDescription = face.label
                retryAction?.let { customActions = listOf(it) }
            },
    ) {
        if (face.offersRetry && face.note != null) {
            RetryFace(title, face.note, onRetry)
        } else {
            // The face as approved before Retry (I6 § 2.5)
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.align(Alignment.Center).padding(16.dp),
            ) {
                FaceIcon()
                Text(text = title, style = spiralCardTitleStyle(), color = ElementTheme.colors.textPrimary, maxLines = 2)
                face.note?.let { Text(text = it, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary) }
            }
        }
        if (isChecking) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(16.dp))
        }
    }
}

/**
 * A face that offers Retry, never larger than the face (iOS `SpiralAppPostFrame.chatCard`), and no word of it cut: Retry under the line,
 * else without the icon, else the words in a row with Retry at its end (as a wide post's card), else the line and Retry without the
 * title, stacked or side by side, then Retry alone, its words capped; where even that word would be cut, Retry's glyph in its
 * place, under the icon, title and line, the title and line, or the line, and last the glyph alone. However it is laid out, the
 * face's spoken label names the draft and says the preview couldn't start.
 */
@Composable
private fun RetryFace(title: String, note: String, onRetry: () -> Unit) {
    val retry = @Composable { fit: FaceFit? ->
        RetryButton(isEnabled = true, onClick = onRetry, modifier = Modifier.testTag(DRAFT_RETRY_TAG).reportsCut(fit))
    }
    // A face too narrow for the word: Retry's own glyph, whole at any size (the face's action still says «Retry»)
    val retryGlyph = @Composable {
        IconButton(onClick = onRetry, modifier = Modifier.testTag(DRAFT_RETRY_TAG).semantics { hideFromAccessibility() }) {
            Icon(imageVector = CompoundIcons.Restart(), contentDescription = null)
        }
    }
    FirstThatFits(
        modifier = Modifier.fillMaxSize(),
        candidates = persistentListOf<@Composable (FaceFit?) -> Unit>(
            {
                FaceColumn {
                    FaceIcon()
                    FaceTitle(title)
                    FaceNote(note)
                    retry(it)
                }
            },
            {
                FaceColumn {
                    FaceTitle(title)
                    FaceNote(note)
                    retry(it)
                }
            },
            {
                FaceRow {
                    FaceIcon()
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                        FaceTitle(title, textAlign = TextAlign.Start)
                        FaceNote(note, textAlign = TextAlign.Start)
                    }
                    retry(it)
                }
            },
            {
                FaceColumn {
                    FaceNote(note)
                    retry(it)
                }
            },
            {
                FaceRow {
                    Box(Modifier.weight(1f)) { FaceNote(note, textAlign = TextAlign.Start) }
                    retry(it)
                }
            },
            {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(RETRY_ALONE_MAX_FONT_SCALE))) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) { retry(it) }
                }
            },
            {
                FaceColumn {
                    FaceIcon()
                    FaceTitle(title)
                    FaceNote(note)
                    retryGlyph()
                }
            },
            {
                FaceColumn {
                    FaceTitle(title)
                    FaceNote(note)
                    retryGlyph()
                }
            },
            {
                FaceColumn {
                    FaceNote(note)
                    retryGlyph()
                }
            },
            {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) { retryGlyph() }
            },
        ),
    )
}

@Composable
private fun FaceColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        content = content,
    )
}

@Composable
private fun FaceRow(content: @Composable RowScope.() -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        content = content,
    )
}

@Composable
private fun FaceIcon() = Icon(imageVector = CompoundIcons.Extensions(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)

@Composable
private fun FaceTitle(title: String, textAlign: TextAlign = TextAlign.Center) = Text(
    text = title,
    style = spiralCardTitleStyle(),
    color = ElementTheme.colors.textPrimary,
    textAlign = textAlign,
)

@Composable
private fun FaceNote(note: String, textAlign: TextAlign = TextAlign.Center) = Text(
    text = note,
    style = ElementTheme.typography.fontBodySmRegular,
    color = ElementTheme.colors.textSecondary,
    textAlign = textAlign,
)

/**
 * The first of [candidates] whose height fits the height it is given, and whose single-line label isn't cut by its width, centred in it;
 * the last when none does (iOS `ViewThatFits(in: .vertical)`, which never takes a truncated layout). Each is measured as a silent probe,
 * given its [FaceFit] to report a cut label on, and only the one chosen is composed again to be shown, given none: a probe left
 * unplaced would still be read by TalkBack.
 */
@Composable
private fun FirstThatFits(candidates: ImmutableList<@Composable (FaceFit?) -> Unit>, modifier: Modifier = Modifier) {
    val fits = remember(candidates.size) { List(candidates.size) { FaceFit() } }
    SubcomposeLayout(modifier) { constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val tall = loose.copy(maxHeight = Constraints.Infinity)
        val chosen = candidates.indices.firstOrNull { index ->
            index == candidates.lastIndex ||
                subcompose(FaceProbe(index)) {
                    Box(Modifier.clearAndSetSemantics {}) { candidates[index](fits[index]) }
                }
                    .single()
                    .measure(tall)
                    .height <= constraints.maxHeight && !fits[index].isCut
        } ?: candidates.lastIndex
        val shown = subcompose(FaceShown(chosen)) { candidates[chosen](null) }.single().measure(loose)
        layout(constraints.maxWidth, constraints.maxHeight) {
            shown.place((constraints.maxWidth - shown.width) / 2, (constraints.maxHeight - shown.height) / 2)
        }
    }
}

private data class FaceProbe(val index: Int)

/** What a probe's single-line label said when it was last measured: it was given less width than its words need ([reportsCut]). */
private class FaceFit {
    var isCut = false
}

/**
 * Tells [fit] whether this single-line label is given less width than its words need, so would be cut: its widest intrinsic width
 * against the width it is measured at, written on every measure.
 */
private fun Modifier.reportsCut(fit: FaceFit?): Modifier = if (fit == null) {
    this
} else {
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        fit.isCut = measurable.maxIntrinsicWidth(Constraints.Infinity) > placeable.width
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

private data class FaceShown(val index: Int)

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
