/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.composer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.feed.impl.components.currentLocale
import io.element.android.features.feed.impl.components.rememberDraftFieldValue
import io.element.android.libraries.androidutils.ui.hideKeyboard
import io.element.android.libraries.dateformatter.api.spiral.MonthCase
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.matrix.ui.model.getBestName
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedTextCounter
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import java.time.ZoneId
import java.time.format.FormatStyle
import kotlin.time.toJavaInstant

/**
 * The composer (W12 § 6.4): the person's avatar and name, the text with focus at once, the counter from 4,500, the note that everyone
 * sees it, and Post. Back with text asks whether to keep it; the page going for another reason keeps it as a draft. The keyboard is up
 * only while the composer is, and goes with the page whichever way it closes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpiralFeedComposerView(
    state: FeedComposerState,
    modifier: Modifier = Modifier,
) {
    BackHandler { state.eventSink(FeedComposerEvent.Cancel) }
    LifecycleStartEffect(Unit) {
        onStopOrDispose { state.eventSink(FeedComposerEvent.Stopped) }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_feed_composer_title),
                navigationIcon = {
                    IconButton(onClick = { state.eventSink(FeedComposerEvent.Cancel) }) {
                        Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_cancel))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(avatarData = state.ownUser.getAvatarData(AvatarSize.TimelineSender), avatarType = AvatarType.User)
                    Text(
                        text = state.ownUser.getBestName(),
                        style = ElementTheme.typography.fontBodyLgMedium,
                        color = ElementTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                state.notice?.let { Notice(it) }
                PostField(
                    text = state.text,
                    isEnabled = !state.isLoading,
                    // Up only while the composer is: not under the rules sheet (it would leave the rules no room, as on iOS), never over a
                    // page that is going
                    showsKeyboard = !state.isLoading && !state.isClosing && state.rules == null,
                    onChange = { state.eventSink(FeedComposerEvent.TextChanged(it)) },
                )
            }
            BottomBar(state = state)
        }
    }
    state.rules?.let { rules ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !rules.isAccepting })
        ModalBottomSheet(
            onDismissRequest = { state.eventSink(FeedComposerEvent.DeclineRules) },
            scrollable = true,
            sheetState = sheetState,
        ) {
            SpiralFeedRulesSheet(
                rules = rules,
                onAgree = { state.eventSink(FeedComposerEvent.AgreeToRules) },
                onDecline = { state.eventSink(FeedComposerEvent.DeclineRules) },
            )
        }
    }
    // A dialog waits for the sheet to be gone (W12 § 6.4).
    if (state.rules == null) {
        when (state.dialog) {
            FeedComposerDialog.ConfirmCancel -> ConfirmationDialog(
                title = stringResource(SpiralStrings.screen_feed_composer_cancel_title),
                content = stringResource(SpiralStrings.screen_feed_composer_cancel_message),
                submitText = stringResource(SpiralStrings.screen_feed_composer_save_draft),
                cancelText = stringResource(SpiralStrings.screen_feed_composer_keep_editing),
                thirdButtonText = stringResource(SpiralStrings.screen_feed_composer_discard),
                onSubmitClick = { state.eventSink(FeedComposerEvent.SaveDraftAndClose) },
                onCancelClick = { state.eventSink(FeedComposerEvent.DismissDialog) },
                onThirdButtonClick = { state.eventSink(FeedComposerEvent.DiscardAndClose) },
                onDismiss = { state.eventSink(FeedComposerEvent.DismissDialog) },
            )
            FeedComposerDialog.UpdateRequired -> ErrorDialog(
                title = stringResource(SpiralStrings.screen_feed_composer_update_required_title),
                content = stringResource(SpiralStrings.screen_feed_composer_update_required_message),
                onSubmit = { state.eventSink(FeedComposerEvent.DismissDialog) },
            )
            FeedComposerDialog.RulesPaused -> ErrorDialog(
                title = stringResource(SpiralStrings.screen_feed_composer_error_read_only_title),
                content = stringResource(SpiralStrings.screen_feed_composer_rules_paused_message),
                onSubmit = { state.eventSink(FeedComposerEvent.DismissDialog) },
            )
            null -> Unit
        }
    }
}

@Composable
private fun PostField(text: String, isEnabled: Boolean, showsKeyboard: Boolean, onChange: (String) -> Unit) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    LaunchedEffect(showsKeyboard) {
        // Focus at once once the draft is in, the keyboard up; down when the composer isn't the one asking for it
        if (showsKeyboard) {
            focusRequester.requestFocus()
            keyboard?.show()
        } else {
            keyboard?.hide()
        }
    }
    // The page going (Post, Cancel, a link) takes the keyboard with it: the window's own, as the field's input session may be gone by then
    DisposableEffect(keyboard, view) {
        onDispose {
            keyboard?.hide()
            view.hideKeyboard()
        }
    }
    val style = ElementTheme.typography.fontHeadingSmRegular.copy(color = ElementTheme.colors.textPrimary)
    val draft = rememberDraftFieldValue(text, onChange)
    BasicTextField(
        value = draft.value,
        onValueChange = draft.onValueChange,
        enabled = isEnabled,
        textStyle = style,
        cursorBrush = SolidColor(ElementTheme.colors.textActionAccent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .testTag(TestTags.spiralFeedComposerText),
        decorationBox = { inner ->
            if (text.isEmpty()) {
                Text(
                    text = stringResource(SpiralStrings.screen_feed_composer_placeholder),
                    style = style,
                    color = ElementTheme.colors.textSecondary,
                )
            }
            inner()
        },
    )
}

@Composable
private fun Notice(notice: FeedComposerNotice) {
    val locale = currentLocale()
    val text = when (notice) {
        is FeedComposerNotice.Suspended -> stringResource(
            SpiralStrings.screen_feed_composer_suspended_notice,
            MonthCase.ofLocalized(FormatStyle.MEDIUM, FormatStyle.SHORT, locale)
                .format(notice.until.toJavaInstant().atZone(ZoneId.systemDefault())),
        )
        is FeedComposerNotice.DailyCap -> pluralStringResource(SpiralPlurals.screen_feed_composer_daily_cap_notice, notice.cap, notice.cap)
    }
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(SpiralRadius.block))
            .padding(12.dp),
    )
}

@Composable
private fun BottomBar(state: FeedComposerState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            state.counter?.let { counter ->
                Text(
                    text = when (counter) {
                        is FeedTextCounter.Left -> pluralStringResource(SpiralPlurals.screen_feed_composer_characters_left, counter.count, counter.count)
                        is FeedTextCounter.Over -> pluralStringResource(SpiralPlurals.screen_feed_composer_characters_over, counter.count, counter.count)
                    },
                    style = ElementTheme.typography.fontBodySmMedium,
                    color = if (counter is FeedTextCounter.Over) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary,
                )
            }
            Text(
                text = stringResource(SpiralStrings.screen_feed_composer_public_note),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
        Button(
            text = stringResource(SpiralStrings.screen_feed_composer_post),
            onClick = { state.eventSink(FeedComposerEvent.Post) },
            enabled = state.canPost,
            size = ButtonSize.Medium,
            modifier = Modifier.testTag(TestTags.spiralFeedComposerPost),
        )
    }
}

/** The rules (W12 § 6.4): shared legal text, the same on both apps. Can't be put away while the answer is on its way. */
@Composable
internal fun SpiralFeedRulesSheet(
    rules: FeedRulesSheetState,
    onAgree: () -> Unit,
    onDecline: () -> Unit,
    agreeText: Int = SpiralStrings.screen_feed_rules_agree,
) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(SpiralStrings.screen_feed_rules_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(SpiralStrings.screen_feed_rules_intro),
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textPrimary,
        )
        RuleLine(CompoundIcons.Reaction(), SpiralStrings.screen_feed_rules_kind)
        RuleLine(CompoundIcons.Block(), SpiralStrings.screen_feed_rules_no_harm)
        RuleLine(CompoundIcons.Lock(), SpiralStrings.screen_feed_rules_privacy)
        RuleLine(CompoundIcons.Warning(), SpiralStrings.screen_feed_rules_law)
        RuleLine(CompoundIcons.Link(), SpiralStrings.screen_feed_rules_no_scams)
        RuleLine(CompoundIcons.Image(), SpiralStrings.screen_feed_rules_own_content)
        Text(
            text = stringResource(SpiralStrings.screen_feed_rules_moderation),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
        )
        SpiralFeedRulesSheetFooter(rules = rules, onAgree = onAgree, onDecline = onDecline, agreeText = agreeText)
    }
}

/** The sheet's end: a failed answer and the two buttons. */
@Composable
private fun SpiralFeedRulesSheetFooter(
    rules: FeedRulesSheetState,
    onAgree: () -> Unit,
    onDecline: () -> Unit,
    agreeText: Int = SpiralStrings.screen_feed_rules_agree,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (rules.hasFailed) {
            Text(
                text = stringResource(SpiralStrings.screen_feed_rules_accept_failed),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textCriticalPrimary,
            )
        }
        Button(
            text = stringResource(agreeText),
            onClick = onAgree,
            showProgress = rules.isAccepting,
            enabled = !rules.isAccepting,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(TestTags.spiralFeedRulesAgree),
        )
        // The approved text's «Not now» (feed-rules.md § 2): iOS's sheet has a ✕ for it, this one a button. It sends nothing
        TextButton(
            text = stringResource(CommonStrings.action_not_now),
            onClick = onDecline,
            enabled = !rules.isAccepting,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RuleLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(24.dp))
        Text(text = stringResource(text), style = ElementTheme.typography.fontBodyLgRegular, color = ElementTheme.colors.textPrimary)
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralFeedComposerViewPreview(@PreviewParameter(FeedComposerStatePreviewParam::class) state: FeedComposerState) = ElementPreview {
    SpiralFeedComposerView(state = state)
}

@PreviewsDayNight
@Composable
internal fun SpiralFeedRulesSheetPreview() = ElementPreview {
    // In the app the sheet scrolls it
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        SpiralFeedRulesSheet(rules = FeedRulesSheetState(isAccepting = false, hasFailed = true), onAgree = {}, onDecline = {})
    }
}

// The buttons, which the whole sheet's preview can't reach
@PreviewsDayNight
@Composable
internal fun SpiralFeedRulesSheetFooterPreview() = ElementPreview {
    Column(modifier = Modifier.padding(16.dp)) {
        SpiralFeedRulesSheetFooter(rules = FeedRulesSheetState(isAccepting = false, hasFailed = true), onAgree = {}, onDecline = {})
    }
}
