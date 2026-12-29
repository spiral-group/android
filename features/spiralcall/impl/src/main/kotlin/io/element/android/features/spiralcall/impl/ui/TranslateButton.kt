/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.impl.language.languageName
import io.element.android.features.spiralcall.impl.language.languageTitle
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The 文A button at the head's end (W8 § 7.2, iOS `NativeCallTranslateButton`): an icon while the person hears the original, a blue pill
 * with the language's code while they hear a translation, a dot for a language they haven't seen in the menu. A tap opens the menu.
 */
@Composable
internal fun TranslateButton(state: TranslateButtonState, eventSink: (CallScreenEvent) -> Unit, modifier: Modifier = Modifier) {
    var isOpen by remember { mutableStateOf(false) }
    val currentEventSink by rememberUpdatedState(eventSink)
    Box(modifier) {
        TranslateButtonFace(state, onClick = { isOpen = true })
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            // Seen as they show, those that come while it is open too
            val shown = state.menu.filterIsInstance<TranslateMenuRow.Track>().map { it.language.code }
            LaunchedEffect(shown) { currentEventSink(CallScreenEvent.TranslateMenuShown) }
            TranslateMenu(state, eventSink = {
                isOpen = false
                eventSink(it)
            })
        }
    }
}

@Composable
private fun TranslateButtonFace(state: TranslateButtonState, onClick: () -> Unit) {
    val colors = callColors()
    val locale = LocalConfiguration.current.locales[0]
    val listening = state.listening
    val label = stringResource(SpiralStrings.screen_native_call_translate_menu_title)
    val value = listOfNotNull(
        listening?.let { stringResource(SpiralStrings.a11y_native_call_translate_listening, languageName(it.code, locale, it.catalogName)) },
        stringResource(SpiralStrings.a11y_native_call_translate_new).takeIf { state.hasNewLanguage },
    ).joinToString(", ")
    val fill = if (listening == null) colors.control else ElementTheme.colors.bgAccentRest
    val ink = if (listening == null) colors.controlIcon else colors.onSolid
    Box(
        modifier = Modifier.clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            if (value.isNotEmpty()) stateDescription = value
            onClick {
                onClick()
                true
            }
        },
    ) {
        // The icon and the code read left to right in every language
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(fill)
                    .clickable(onClick = onClick)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .animateContentSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                Icon(imageVector = CompoundIcons.Translate(), contentDescription = null, tint = ink, modifier = Modifier.size(24.dp))
                if (listening != null) {
                    Text(text = listening.chip, style = ElementTheme.typography.fontBodyMdMedium, color = ink, maxLines = 1)
                }
            }
        }
        if (state.hasNewLanguage) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(14.dp)
                    .background(if (listening == null) callVoiceColor() else colors.onSolid, CircleShape)
                    .border(2.dp, fill, CircleShape),
            )
        }
    }
}

/** «Listen to the call» in Rust's order; «I speak» opens its languages in the same menu. */
@Composable
internal fun ColumnScope.TranslateMenu(state: TranslateButtonState, eventSink: (CallScreenEvent) -> Unit) {
    var isChoosingMine by remember { mutableStateOf(false) }
    val spoken = state.menu.firstNotNullOfOrNull { it as? TranslateMenuRow.SpokenLanguage }
    if (isChoosingMine && spoken != null) {
        SpokenLanguageMenu(spoken, onBack = { isChoosingMine = false }, eventSink = eventSink)
        return
    }
    val locale = LocalConfiguration.current.locales[0]
    fun title(language: LanguageLabel) = languageTitle(language.code, locale, language.catalogName)
    MenuTitle(stringResource(SpiralStrings.screen_native_call_translate_menu_title))
    for (row in state.menu) {
        when (row) {
            is TranslateMenuRow.Original -> ChoiceItem(
                title = stringResource(SpiralStrings.screen_native_call_translate_original),
                detail = stringResource(SpiralStrings.screen_native_call_translate_original_detail),
                isSelected = row.isSelected,
                onClick = { eventSink(CallScreenEvent.Listen(null)) },
            )
            is TranslateMenuRow.Track -> ChoiceItem(
                title = title(row.language),
                detail = makerText(row.maker),
                isSelected = row.isSelected,
                onClick = { eventSink(CallScreenEvent.Listen(row.language.code)) },
            )
            // A button, not a choice: it starts one's own assistant
            is TranslateMenuRow.Stopped -> DropdownMenuItem(
                text = {
                    ItemText(
                        title(row.language),
                        stringResource(SpiralStrings.screen_native_call_capsule_stopped) + stringResource(SpiralStrings.common_call_length_separator) +
                            stringResource(SpiralStrings.screen_native_call_capsule_continue),
                    )
                },
                leadingIcon = { Spacer(Modifier.size(24.dp)) },
                enabled = row.canContinue,
                onClick = { eventSink(CallScreenEvent.ContinueTranslation(row.language.code)) },
            )
            is TranslateMenuRow.Own -> {
                HorizontalDivider()
                val text = if (row.isRunning) SpiralStrings.screen_native_call_translate_own else SpiralStrings.screen_native_call_translate_add_own
                DropdownMenuItem(text = { Text(stringResource(text)) }, onClick = { eventSink(CallScreenEvent.OpenOwnAssistant) })
            }
            is TranslateMenuRow.SpokenLanguage -> {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { ItemText(stringResource(SpiralStrings.screen_native_call_assistants_i_speak), title(row.language)) },
                    trailingIcon = { Icon(imageVector = CompoundIcons.ChevronRight(), contentDescription = null) },
                    onClick = { isChoosingMine = true },
                )
            }
        }
    }
}

/** The likely languages, picked at once, and the whole list. */
@Composable
internal fun ColumnScope.SpokenLanguageMenu(row: TranslateMenuRow.SpokenLanguage, onBack: () -> Unit, eventSink: (CallScreenEvent) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    DropdownMenuItem(
        text = { Text(stringResource(SpiralStrings.screen_native_call_assistants_i_speak), style = ElementTheme.typography.fontBodyMdMedium) },
        leadingIcon = { Icon(imageVector = CompoundIcons.ArrowLeft(), contentDescription = stringResource(CommonStrings.action_back)) },
        onClick = onBack,
    )
    for (language in row.likely) {
        ChoiceItem(
            title = languageTitle(language.code, locale, language.catalogName),
            detail = null,
            isSelected = language.code == row.language.code,
            onClick = { eventSink(CallScreenEvent.Speak(language.code)) },
        )
    }
    HorizontalDivider()
    DropdownMenuItem(
        text = { Text(stringResource(SpiralStrings.screen_native_call_translate_other_language)) },
        onClick = { eventSink(CallScreenEvent.ShowSpokenLanguages) },
    )
}

@Composable
private fun MenuTitle(text: String) {
    Text(
        text = text,
        style = ElementTheme.typography.fontBodySmMedium,
        color = ElementTheme.colors.textSecondary,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).semantics { heading() },
    )
}

/** One of a list: ticked when it is the one, its place kept when it isn't. */
@Composable
private fun ChoiceItem(title: String, detail: String?, isSelected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { ItemText(title, detail) },
        leadingIcon = {
            if (isSelected) {
                Icon(imageVector = CompoundIcons.Check(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
            } else {
                Spacer(Modifier.size(24.dp))
            }
        },
        onClick = onClick,
        modifier = Modifier.semantics {
            role = Role.RadioButton
            selected = isSelected
        },
    )
}

@Composable
private fun ItemText(title: String, detail: String?) {
    Column {
        Text(title, style = ElementTheme.typography.fontBodyLgRegular)
        if (detail != null) Text(detail, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
    }
}

/** «From Bohdan · free», «1 of 2 · from Bohdan · free», «Your assistant»: whose it is, and that it costs nothing. */
@Composable
private fun makerText(maker: TrackMaker): String = when (maker) {
    TrackMaker.YourAssistant -> stringResource(SpiralStrings.screen_native_call_agent_pill_your_assistant)
    is TrackMaker.Free -> when {
        maker.isPartial && maker.owner != null ->
            stringResource(SpiralStrings.screen_native_call_translate_partial_by, maker.covered, maker.needed, maker.owner)
        maker.isPartial -> stringResource(SpiralStrings.screen_native_call_translate_partial, maker.covered, maker.needed)
        maker.owner != null -> stringResource(SpiralStrings.screen_native_call_translate_free_by, maker.owner)
        else -> stringResource(SpiralStrings.screen_native_call_translate_free)
    }
}
