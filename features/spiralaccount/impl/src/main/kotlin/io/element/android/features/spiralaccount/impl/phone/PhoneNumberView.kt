/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.phone

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.dialogs.RetryDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.Spark
import io.element.android.libraries.designsystem.spiral.SparkImage
import io.element.android.libraries.designsystem.spiral.SpiralPreferencePage
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralcontacts.api.OwnNumber
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private val sparkSize = 136.dp

/** Between a group's sentence and the line after it. */
private val groupGap = 16.dp

/** As long as the numbers the server masks, for its place while it is read. */
private const val SAMPLE_NUMBER = "+380 ••••••• 00"

@Composable
fun PhoneNumberView(
    state: PhoneNumberState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestOnBackClick by rememberUpdatedState(onBackClick)
    val isOver = state.content == PhoneNumberContent.Gone && state.problem == null
    LaunchedEffect(isOver) { if (isOver) latestOnBackClick() }
    SpiralPreferencePage(
        modifier = modifier,
        onBackClick = onBackClick,
        title = stringResource(SpiralStrings.screen_phone_number_title),
    ) {
        when (val content = state.content) {
            PhoneNumberContent.Loading -> LoadingNumber()
            PhoneNumberContent.Failed -> Failed(onRetry = { state.eventSink(PhoneNumberEvent.Retry) })
            is PhoneNumberContent.Number -> Number(state, content.number)
            PhoneNumberContent.NoNumber -> NoNumber(state = state, onAdd = { state.eventSink(PhoneNumberEvent.OpenPage) })
            PhoneNumberContent.Gone -> Unit
        }
    }
    if (state.isConfirmingRemoval) {
        ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_phone_number_remove_title),
            content = stringResource(SpiralStrings.screen_phone_number_remove_message),
            submitText = stringResource(SpiralStrings.screen_phone_number_remove),
            destructiveSubmit = true,
            onSubmitClick = { state.eventSink(PhoneNumberEvent.ConfirmRemoval) },
            onDismiss = { state.eventSink(PhoneNumberEvent.DismissRemoval) },
        )
    }
    if (state.isRemoving) ProgressDialog(text = stringResource(CommonStrings.common_removing))
    if (state.isFinishing) ProgressDialog(text = stringResource(CommonStrings.common_please_wait))
    when (val problem = state.problem) {
        null -> Unit
        PhoneNumberProblem.NotFinished -> RetryDialog(
            content = stringResource(phoneNumberProblemText(problem)),
            onRetry = { state.eventSink(PhoneNumberEvent.FinishAgain) },
            onDismiss = { state.eventSink(PhoneNumberEvent.DismissProblem) },
        )
        else -> ErrorDialog(
            content = stringResource(phoneNumberProblemText(problem)),
            onSubmit = { state.eventSink(PhoneNumberEvent.DismissProblem) },
        )
    }
}

/** Spark over what the page is about; in the same place in each of its states. */
@Composable
private fun Hero(modifier: Modifier = Modifier, spark: Spark = Spark.Phone, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SparkImage(spark = spark, modifier = Modifier.size(sparkSize))
        Spacer(modifier = Modifier.height(12.dp))
        content()
    }
}

/** Under Spark: a title, what it means, and the one thing to do. */
@Composable
private fun Words(
    title: String,
    message: String,
    button: @Composable () -> Unit,
    spark: Spark = Spark.Phone,
    after: @Composable ColumnScope.() -> Unit = {},
) {
    Hero(spark = spark) {
        Column(modifier = Modifier.widthIn(max = 424.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                modifier = Modifier.semantics { heading() },
                text = title,
                style = ElementTheme.typography.fontHeadingMdBold,
                color = ElementTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                style = ElementTheme.typography.fontBodyMdRegular.copy(lineBreak = LineBreak.Heading),
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(24.dp))
            button()
            after()
        }
    }
}

/** What a number is for, said before the page opens, and that its code comes in Telegram. */
@Composable
private fun NoNumber(state: PhoneNumberState, onAdd: () -> Unit) {
    Words(
        title = stringResource(SpiralStrings.screen_phone_number_empty_title),
        message = stringResource(SpiralStrings.screen_phone_number_empty_message),
        button = {
            WideButton(
                text = stringResource(if (state.isPageOpen) CommonStrings.action_continue else SpiralStrings.screen_phone_number_add),
                isBusy = state.isOpeningPage,
                onClick = onAdd,
            )
        },
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(SpiralStrings.screen_phone_number_empty_footer),
            style = ElementTheme.typography.fontBodySmRegular.copy(lineBreak = LineBreak.Heading),
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

/** The number couldn't be read, without a connection for one. */
@Composable
private fun Failed(onRetry: () -> Unit) {
    Words(
        title = stringResource(CommonStrings.common_something_went_wrong),
        message = stringResource(SpiralStrings.screen_feed_load_failed_message),
        button = { WideButton(text = stringResource(CommonStrings.action_retry), isBusy = false, onClick = onRetry) },
        spark = Spark.Offline,
    )
}

/** The primary button's look; Element's has one line, and would cut these words at 200 % text. It keeps its size while it waits. */
@Composable
private fun WideButton(text: String, isBusy: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(ElementTheme.colors.bgActionPrimaryRest)
            .clickable(role = Role.Button, enabled = !isBusy, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            modifier = Modifier.alpha(if (isBusy) 0f else 1f),
            text = text,
            style = ElementTheme.typography.fontBodyLgMedium,
            color = ElementTheme.colors.textOnSolidPrimary,
            textAlign = TextAlign.Center,
        )
        if (isBusy) SmallProgress(color = ElementTheme.colors.iconOnSolidPrimary)
    }
}

@Composable
private fun SmallProgress(color: Color = ElementTheme.colors.iconSecondary) {
    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = color, strokeWidth = 2.dp)
}

@Composable
private fun Number(state: PhoneNumberState, number: OwnNumber) {
    Column {
        Hero(modifier = Modifier.semantics(mergeDescendants = true) {}) {
            // On one line, smaller where it doesn't fit; the mask reads left to right whatever the language around it
            val style = numberStyle
            BasicText(
                text = number.display,
                style = style.copy(color = ElementTheme.colors.textPrimary),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize / 2, maxFontSize = style.fontSize),
            )
            if (number.isConfirmedInTelegram) Confirmed()
        }
        ListItem(
            content = { Text(stringResource(SpiralStrings.screen_phone_number_findable_title)) },
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Search())),
            trailingContent = ListItemContent.Switch(checked = state.isFindable),
            onClick = { state.eventSink(PhoneNumberEvent.SetFindable(!state.isFindable)) },
        )
        Footer(
            stringResource(
                if (state.isFindable) SpiralStrings.screen_phone_number_findable_on_footer else SpiralStrings.screen_phone_number_findable_off_footer
            )
        )
        Spacer(modifier = Modifier.height(groupGap))
        HorizontalDivider()
        ListItem(
            content = { Text(stringResource(SpiralStrings.screen_phone_number_change)) },
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Edit())),
            trailingContent = ListItemContent.Custom { SmallProgress() }.takeIf { state.isOpeningPage },
            onClick = { state.eventSink(PhoneNumberEvent.OpenPage) },
        )
        ListItem(
            content = { Text(stringResource(SpiralStrings.screen_phone_number_remove)) },
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Delete())),
            style = ListItemStyle.Destructive,
            onClick = { state.eventSink(PhoneNumberEvent.Remove) },
        )
        // What is kept of all this, and so the last
        Footer(stringResource(SpiralStrings.screen_phone_number_footer), modifier = Modifier.testTag(TestTags.spiralPhoneNumberKept))
    }
}

private val numberStyle: TextStyle
    @Composable
    @ReadOnlyComposable
    get() = ElementTheme.typography.fontHeadingLgBold.copy(textDirection = TextDirection.Ltr)

@Composable
private fun Confirmed() {
    Row(
        modifier = Modifier.padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            modifier = Modifier.size(16.sp.toDp()),
            imageVector = CompoundIcons.CheckCircleSolid(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSuccessPrimary,
        )
        Text(
            text = stringResource(SpiralStrings.screen_phone_number_confirmed),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
        )
    }
}

/**
 * The page with bars for what isn't known yet. Its rows are laid out from their own words, so that what comes stands where these stood. One
 * element to a screen reader; an answer that comes at once shows no bars.
 */
@Composable
private fun LoadingNumber() {
    val isPreview = LocalInspectionMode.current
    val areBarsDue by produceState(initialValue = isPreview) {
        delay(250.milliseconds)
        value = true
    }
    val loading = stringResource(CommonStrings.common_loading)
    Column(modifier = Modifier.clearAndSetSemantics { contentDescription = loading }) {
        Hero {
            Column(modifier = Modifier.alpha(if (areBarsDue) 1f else 0f), horizontalAlignment = Alignment.CenterHorizontally) {
                Bar(text = SAMPLE_NUMBER, style = numberStyle, maxLines = 1)
                Bar(
                    text = stringResource(SpiralStrings.screen_phone_number_confirmed),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Column(modifier = Modifier.alpha(if (areBarsDue) 1f else 0f)) {
            RowPlaceholder(SpiralStrings.screen_phone_number_findable_title, hasSwitch = true)
            FooterPlaceholder(SpiralStrings.screen_phone_number_findable_on_footer)
            Spacer(modifier = Modifier.height(groupGap))
            HorizontalDivider()
            RowPlaceholder(SpiralStrings.screen_phone_number_change)
            RowPlaceholder(SpiralStrings.screen_phone_number_remove)
            FooterPlaceholder(SpiralStrings.screen_phone_number_footer, modifier = Modifier.testTag(TestTags.spiralPhoneNumberKept))
        }
    }
}

@Composable
private fun RowPlaceholder(@StringRes title: Int, hasSwitch: Boolean = false) {
    ListItem(
        content = { Bar(text = stringResource(title), style = LocalTextStyle.current) },
        leadingContent = ListItemContent.Custom { PlaceholderAtom(width = 24.dp, height = 24.dp) },
        // As wide and as high as a switch
        trailingContent = ListItemContent.Custom { PlaceholderAtom(width = 52.dp, height = 32.dp) }.takeIf { hasSwitch },
    )
}

@Composable
private fun FooterPlaceholder(@StringRes text: Int, modifier: Modifier = Modifier) {
    Bar(text = stringResource(text), style = ElementTheme.typography.fontBodySmRegular, modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

/** The place of [text], with a bar over the middle of each of its lines. */
@Composable
private fun Bar(text: String, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val color = ElementTheme.colors.placeholderBackground
    Text(
        modifier = modifier.drawBehind {
            val lines = layout ?: return@drawBehind
            repeat(lines.lineCount) { line ->
                val height = (lines.getLineBottom(line) - lines.getLineTop(line)) / 2
                drawRoundRect(
                    color = color,
                    topLeft = Offset(lines.getLineLeft(line), lines.getLineTop(line) + height / 2),
                    size = Size(lines.getLineRight(line) - lines.getLineLeft(line), height),
                    cornerRadius = CornerRadius(height / 2),
                )
            }
        },
        text = text,
        style = style,
        color = Color.Transparent,
        maxLines = maxLines,
        onTextLayout = { layout = it },
    )
}

@Composable
private fun Footer(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = ElementTheme.typography.fontBodySmRegular,
        color = ElementTheme.colors.textSecondary,
    )
}

internal class PhoneNumberStatePreviewParam : PreviewParameterProvider<PhoneNumberState> {
    override val values = sequenceOf(
        aPhoneNumberState(),
        aPhoneNumberState(isFindable = false),
        aPhoneNumberState(isConfirmingRemoval = true),
        aPhoneNumberState(content = PhoneNumberContent.Loading),
        aPhoneNumberState(content = PhoneNumberContent.Failed),
        aPhoneNumberState(problem = PhoneNumberProblem.NotSaved),
        aPhoneNumberState(isRemoving = true),
        aPhoneNumberState(content = PhoneNumberContent.NoNumber),
        aPhoneNumberState(content = PhoneNumberContent.NoNumber, isOpeningPage = true),
        aPhoneNumberState(isOpeningPage = true),
        aPhoneNumberState(content = PhoneNumberContent.NoNumber, isFinishing = true),
        aPhoneNumberState(content = PhoneNumberContent.NoNumber, problem = PhoneNumberProblem.NotFinished),
        aPhoneNumberState(content = PhoneNumberContent.NoNumber, problem = PhoneNumberProblem.OtherAccount),
        aPhoneNumberState(content = PhoneNumberContent.NoNumber, problem = PhoneNumberProblem.LinkExpired),
        aPhoneNumberState(content = PhoneNumberContent.NoNumber, problem = PhoneNumberProblem.Taken),
        aPhoneNumberState(content = PhoneNumberContent.NoNumber, isPageOpen = true),
    )
}

internal fun aPhoneNumberState(
    content: PhoneNumberContent = PhoneNumberContent.Number(OwnNumber("+380 ••••••• 67", isFindable = true, isConfirmedInTelegram = true)),
    isFindable: Boolean = true,
    isRemoving: Boolean = false,
    isConfirmingRemoval: Boolean = false,
    isOpeningPage: Boolean = false,
    isPageOpen: Boolean = false,
    isFinishing: Boolean = false,
    problem: PhoneNumberProblem? = null,
    eventSink: (PhoneNumberEvent) -> Unit = {},
) = PhoneNumberState(content, isFindable, isRemoving, isConfirmingRemoval, isOpeningPage, isPageOpen, isFinishing, problem, eventSink)

@PreviewsDayNight
@Composable
internal fun PhoneNumberViewPreview(@PreviewParameter(PhoneNumberStatePreviewParam::class) state: PhoneNumberState) = ElementPreview {
    PhoneNumberView(state = state, onBackClick = {})
}
