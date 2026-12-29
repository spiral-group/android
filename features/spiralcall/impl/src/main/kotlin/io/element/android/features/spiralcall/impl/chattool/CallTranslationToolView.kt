/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.roomtools.api.words.LONG_LANGUAGE_CODES
import io.element.android.features.spiralcall.impl.language.languageName
import io.element.android.features.spiralcall.impl.language.languageTitle
import io.element.android.features.spiralcall.impl.ui.LanguagePage
import io.element.android.features.spiralcall.impl.ui.LanguageSheet
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Switch
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay

/** A chat's «Call translation» (iOS `CallTranslationToolScreen`): what it does in one sentence, three rows, and who else it concerns. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallTranslationToolView(state: CallTranslationToolState, onBackClick: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Title(state.agentName) },
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            Head(state.content)
            Box(Modifier.testTag(TestTags.spiralCallTranslationRows)) {
                Content(state.content, state.eventSink)
            }
        }
    }
    state.languages?.let { page ->
        LanguageSheet(onDismiss = { state.eventSink(CallTranslationToolEvent.CloseLanguages) }) { background ->
            LanguagePage(
                state = page,
                title = stringResource(SpiralStrings.screen_native_call_translation_tool_language),
                detail = null,
                onPick = { state.eventSink(CallTranslationToolEvent.PickLanguage(it)) },
                onRetry = { state.eventSink(CallTranslationToolEvent.RetryLanguages) },
                background = background,
            )
        }
    }
}

/** What stands under the sentence: the rows, their places, or why there are none. */
@Composable
private fun Content(content: CallTranslationToolContent, eventSink: (CallTranslationToolEvent) -> Unit) = when (content) {
    CallTranslationToolContent.Loading -> LoadingRows()
    is CallTranslationToolContent.Failed -> ListItem(
        trailingContent = ListItemContent.Custom { RetryButton(isBusy = content.isReadingAgain, onClick = { eventSink(CallTranslationToolEvent.Retry) }) },
    ) {
        Text(text = stringResource(SpiralStrings.screen_native_call_assistants_unavailable), color = ElementTheme.colors.textSecondary)
    }
    is CallTranslationToolContent.Loaded -> Column {
        Rows(content, eventSink)
        Footer(content.isNotSaved)
    }
}

/** As wide with its spinner as without: the message beside it would wrap again at each tap. */
@Composable
private fun RetryButton(isBusy: Boolean, onClick: () -> Unit) {
    val text = stringResource(CommonStrings.action_retry)
    Box(contentAlignment = Alignment.CenterEnd) {
        // An icon takes what the spinner does, and doesn't turn unseen
        TextButton(
            text = text,
            enabled = false,
            leadingIcon = IconSource.Vector(CompoundIcons.Restart()),
            onClick = {},
            modifier = Modifier.alpha(0f).clearAndSetSemantics {},
        )
        TextButton(text = text, showProgress = isBusy, onClick = onClick)
    }
}

/** The assistant's line keeps its place while its name is unknown. */
@Composable
private fun Title(agentName: String?) {
    Column {
        Text(
            text = stringResource(SpiralStrings.screen_native_call_translation_tool_title),
            style = ElementTheme.typography.fontBodyLgMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = agentName ?: " ",
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = if (agentName == null) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier,
        )
    }
}

@Composable
private fun Head(content: CallTranslationToolContent) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(56.dp).background(ElementTheme.colors.bgAccentRest, RoundedCornerShape(SpiralRadius.block)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = CompoundIcons.Translate(),
                contentDescription = null,
                tint = ElementTheme.colors.iconOnSolidPrimary,
                modifier = Modifier.size(32.dp),
            )
        }
        Box(contentAlignment = Alignment.TopCenter) {
            // The place of either sentence, whichever is said and before it is known: turning it on or off, and another language, move nothing
            SummaryText(stringResource(SpiralStrings.screen_native_call_translation_tool_summary_off), isShown = false)
            LONG_LANGUAGE_CODES.forEach { SummaryText(listeningIn(it, catalogName = null), isShown = false) }
            if (content is CallTranslationToolContent.Loaded) {
                SummaryText(
                    if (content.isOn) {
                        listeningIn(content.language, content.languageCatalogName)
                    } else {
                        stringResource(SpiralStrings.screen_native_call_translation_tool_summary_off)
                    }
                )
            }
            if (content == CallTranslationToolContent.Loading) {
                AfterDelay { Box(Modifier.padding(top = 4.dp).width(220.dp).height(16.dp).background(ElementTheme.colors.placeholderBackground, CircleShape)) }
            }
        }
    }
}

@Composable
private fun SummaryText(text: String, isShown: Boolean = true) {
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyLgMedium,
        textAlign = TextAlign.Center,
        modifier = if (isShown) Modifier else Modifier.alpha(0f).clearAndSetSemantics {},
    )
}

@Composable
@ReadOnlyComposable
private fun listeningIn(language: String, catalogName: String?): String =
    stringResource(SpiralStrings.screen_native_call_translation_tool_summary, languageName(language, LocalConfiguration.current.locales[0], catalogName))

@Composable
private fun Rows(content: CallTranslationToolContent.Loaded, eventSink: (CallTranslationToolEvent) -> Unit) = Column {
    SwitchRow(
        title = stringResource(SpiralStrings.screen_native_call_translation_tool_enabled),
        // «On» alone says nothing of what
        spokenTitle = stringResource(SpiralStrings.screen_native_call_translation_tool_title),
        isOn = content.isOn,
        isWaiting = content.isSaving,
        onChange = { eventSink(CallTranslationToolEvent.SetOn(it)) },
    )
    ListItem(
        enabled = content.canChangeLanguage,
        supportingContent = { Text(languageTitle(content.language, LocalConfiguration.current.locales[0], content.languageCatalogName)) },
        onClick = { eventSink(CallTranslationToolEvent.OpenLanguages) },
    ) {
        Text(stringResource(SpiralStrings.screen_native_call_translation_tool_language))
    }
    val reason = content.blocked?.reason
    val view = remember { BringIntoViewRequester() }
    // Said for a tap on any of the three, and longer than what it takes the place of
    LaunchedEffect(reason) { if (reason != null) view.bringIntoView() }
    SwitchRow(
        modifier = Modifier.bringIntoViewRequester(view),
        title = stringResource(SpiralStrings.screen_native_call_translation_tool_fallback),
        detail = stringResource(reason ?: SpiralStrings.screen_native_call_translation_tool_fallback_detail),
        isDetailNews = reason != null,
        isOn = content.isFallbackOn,
        isEnabled = content.isOn,
        onChange = { eventSink(CallTranslationToolEvent.SetFallback(it)) },
    )
}

/** Why the assistant doesn't translate, or its tool didn't take the last change. */
private val CallTranslationBlock.reason: Int
    get() = when (this) {
        CallTranslationBlock.NoAssistant -> SpiralStrings.screen_native_call_translation_tool_no_assistant
        CallTranslationBlock.AiNotAllowed -> SpiralStrings.screen_agent_activity_reason_ai_consent_needed_notice
        CallTranslationBlock.CapReached -> SpiralStrings.screen_arm_tool_error_cap_reached
        CallTranslationBlock.NotHere -> SpiralStrings.screen_arm_tool_error_does_not_fire_here
    }

/** That the last change was put back, in the place of what the tool does. It is brought into view: the change was tapped above it. */
@Composable
private fun Footer(isNotSaved: Boolean) {
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(isNotSaved) { if (isNotSaved) view.bringIntoView() }
    Text(
        text = stringResource(
            if (isNotSaved) SpiralStrings.screen_native_call_translation_tool_not_saved else SpiralStrings.screen_native_call_translation_tool_footer_shared
        ),
        style = ElementTheme.typography.fontBodySmRegular,
        color = if (isNotSaved) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(view)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics { if (isNotSaved) liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun SwitchRow(
    title: String,
    isOn: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** What a screen reader says for [title]. */
    spokenTitle: String = title,
    detail: String? = null,
    /** [detail] answers the tap: a screen reader says it by itself. */
    isDetailNews: Boolean = false,
    isEnabled: Boolean = true,
    /** A change is being saved: a spinner in a place of its own, once that takes a moment. */
    isWaiting: Boolean = false,
) {
    ListItem(
        modifier = modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(isOn)
            if (isDetailNews) liveRegion = LiveRegionMode.Polite
        },
        enabled = isEnabled,
        supportingContent = detail?.let { { Text(it) } },
        trailingContent = ListItemContent.Custom {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (isWaiting) AfterDelay { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp) }
                Switch(checked = isOn, onCheckedChange = null, enabled = isEnabled)
            }
        },
        onClick = { onChange(!isOn) },
    ) {
        Text(text = title, modifier = Modifier.semantics { contentDescription = spokenTitle })
    }
}

/** The rows with their names, and a placeholder where each says something of the chat. */
@Composable
private fun LoadingRows() {
    val loading = stringResource(CommonStrings.common_loading)
    Column(modifier = Modifier.clearAndSetSemantics { contentDescription = loading }) {
        LoadingRow(stringResource(SpiralStrings.screen_native_call_translation_tool_enabled), hasSwitch = true)
        LoadingRow(
            title = stringResource(SpiralStrings.screen_native_call_translation_tool_language),
            hasSwitch = false,
            // The place of a name, in its own letters: they stand higher in some
            detail = languageTitle(LONG_LANGUAGE_CODES.first(), LocalConfiguration.current.locales[0]),
            bar = { AfterDelay { Box(Modifier.width(96.dp).height(12.dp).background(ElementTheme.colors.placeholderBackground, CircleShape)) } },
        )
        LoadingRow(
            title = stringResource(SpiralStrings.screen_native_call_translation_tool_fallback),
            hasSwitch = true,
            detail = stringResource(SpiralStrings.screen_native_call_translation_tool_fallback_detail),
        )
        Footer(isNotSaved = false)
    }
}

@Composable
private fun LoadingRow(
    title: String,
    hasSwitch: Boolean,
    detail: String? = null,
    /** Stands where [detail] would, which is only its place then. */
    bar: (@Composable () -> Unit)? = null,
) {
    ListItem(
        supportingContent = detail?.let {
            {
                Box(contentAlignment = Alignment.CenterStart) {
                    Text(text = it, modifier = if (bar == null) Modifier else Modifier.alpha(0f))
                    bar?.invoke()
                }
            }
        },
        trailingContent = if (hasSwitch) {
            ListItemContent.Custom {
                AfterDelay { Box(Modifier.size(width = 52.dp, height = 32.dp).background(ElementTheme.colors.placeholderBackground, CircleShape)) }
            }
        } else {
            null
        },
    ) {
        Text(title)
    }
}

/** Its place at once, and seen only when it takes a moment. A preview draws it at once. */
@Composable
private fun AfterDelay(content: @Composable () -> Unit) {
    val isPreview = LocalInspectionMode.current
    var isShown by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(PLACEHOLDER_DELAY_MS)
        isShown = true
    }
    Box(Modifier.alpha(if (isShown) 1f else 0f)) { content() }
}

private const val PLACEHOLDER_DELAY_MS = 250L
