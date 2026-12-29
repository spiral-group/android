/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.spiralcall.impl.language.LanguageOffer
import io.element.android.features.spiralcall.impl.language.LanguageRow
import io.element.android.features.spiralcall.impl.language.languageRows
import io.element.android.libraries.designsystem.components.async.AsyncFailure
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.SearchField
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay

/** The language page over the call, as high as the screen lets it be from its first frame: a search never moves it. */
@Composable
internal fun SpokenLanguageSheet(state: SpokenLanguagePageState, eventSink: (CallScreenEvent) -> Unit) {
    LanguageSheet(onDismiss = { eventSink(CallScreenEvent.DismissSpokenLanguages) }) { background ->
        SpokenLanguagePage(state, eventSink, background = background)
    }
}

/** The same sheet over another screen: a chat's call translation picks its language in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LanguageSheet(onDismiss: () -> Unit, page: @Composable (background: Color) -> Unit) {
    // The colour the sheet would have by itself, named so that the search field has it too
    val background = MaterialTheme.colorScheme.run { if (ElementTheme.isLightTheme) surface else surfaceColorAtElevation(BottomSheetDefaults.Elevation) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = background,
        tonalElevation = 0.dp,
        scrollable = false,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        page(background)
    }
}

/** «I speak» (iOS `NativeCallLanguagePage`). */
@Composable
internal fun SpokenLanguagePage(
    state: SpokenLanguagePageState,
    eventSink: (CallScreenEvent) -> Unit,
    modifier: Modifier = Modifier,
    background: Color = ElementTheme.colors.bgCanvasDefault,
    initialQuery: String = "",
) = LanguagePage(
    state = state,
    title = stringResource(SpiralStrings.screen_native_call_assistants_i_speak),
    detail = stringResource(SpiralStrings.screen_native_call_assistants_i_speak_detail),
    onPick = { eventSink(CallScreenEvent.Speak(it)) },
    onRetry = { eventSink(CallScreenEvent.RetryLanguages) },
    modifier = modifier,
    background = background,
    initialQuery = initialQuery,
)

/**
 * One language: those the person likely speaks, then all of them by name, the phone's marked. A search goes through all, by a language's
 * name here, its name for itself or its code. A tap picks.
 */
@Composable
internal fun LanguagePage(
    state: SpokenLanguagePageState,
    title: String,
    detail: String?,
    onPick: (code: String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    /** What the page stands on, which the search field keeps under it as the list goes by. */
    background: Color = ElementTheme.colors.bgCanvasDefault,
    initialQuery: String = "",
) {
    val search = rememberTextFieldState(initialQuery)
    val searchFocus = remember { MutableInteractionSource() }
    val isSearching by searchFocus.collectIsFocusedAsState()
    val list = rememberLazyListState()
    val lowPx = with(LocalDensity.current) { LOW_PAGE.roundToPx() }
    val isLow by remember(lowPx) { derivedStateOf { list.layoutInfo.viewportSize.height in 1 until lowPx } }
    // On a phone on its side the keyboard leaves room for little: the title goes, and the results have it
    LaunchedEffect(isSearching, isLow) { if (isSearching && isLow) list.animateScrollToItem(SEARCH_INDEX) }

    val locale = LocalConfiguration.current.locales[0]
    val offer = state.offer
    val query = search.text.toString()
    val (suggested, others) = remember(offer, query, locale) { offer?.let { languageRows(it, query, locale) } ?: Pair(emptyList(), emptyList()) }
    val suggestedTitle = stringResource(SpiralStrings.screen_language_picker_suggested_section)
    val othersTitle = stringResource(SpiralStrings.screen_native_call_assistants_all_languages).takeIf { suggested.isNotEmpty() }
    LazyColumn(modifier = modifier.fillMaxSize(), state = list) {
        item(key = "title", contentType = "head") { PageTitle(title, detail) }
        stickyHeader(key = "search", contentType = "search") {
            SearchField(
                state = search,
                placeholder = stringResource(SpiralStrings.screen_native_call_assistants_search_languages),
                interactionSource = searchFocus,
                modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        when {
            offer == null && state.isFailed -> item(key = "failure", contentType = "failure") {
                AsyncFailure(
                    throwable = Throwable(stringResource(SpiralStrings.screen_native_call_assistants_reason_failed_detail)),
                    onRetry = onRetry,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            offer == null -> item(key = "loading", contentType = "loading") { Placeholders(suggestedTitle) }
            suggested.isEmpty() && others.isEmpty() -> item(key = "nothing", contentType = "nothing") {
                Text(
                    text = stringResource(SpiralStrings.screen_language_picker_empty),
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            }
            else -> {
                section("suggested", suggestedTitle, suggested, offer, onPick)
                section("all", othersTitle, others, offer, onPick)
            }
        }
    }
}

@Composable
private fun PageTitle(title: String, detail: String?) {
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            text = title,
            style = ElementTheme.typography.fontHeadingSmMedium,
            modifier = Modifier.semantics { heading() },
        )
        if (detail != null) {
            Text(
                text = detail,
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
    }
}

private fun LazyListScope.section(key: String, title: String?, rows: List<LanguageRow>, offer: LanguageOffer, onPick: (String) -> Unit) {
    if (rows.isEmpty()) return
    title?.let { item(key = "title-$key", contentType = "title") { ListSectionHeader(title = it, hasDivider = false) } }
    items(rows, key = { "$key-${it.code}" }, contentType = { "language" }) { row ->
        val isSelected = row.code == offer.selected
        ListItem(
            leadingContent = ListItemContent.RadioButton(selected = isSelected),
            supportingContent = if (row.code == offer.phone) {
                { Text(stringResource(SpiralStrings.screen_native_call_assistants_phone_language)) }
            } else {
                null
            },
            onClick = { onPick(row.code) },
            modifier = Modifier.semantics {
                role = Role.RadioButton
                selected = isSelected
            },
        ) {
            Text(row.title)
        }
    }
}

/** In the suggested section's own place, its title too, while the catalog is read; seen only when that takes a moment. */
@Composable
private fun Placeholders(title: String) {
    val isPreview = LocalInspectionMode.current
    var isShown by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(PLACEHOLDER_DELAY_MS)
        isShown = true
    }
    val loading = stringResource(CommonStrings.common_loading)
    Column(Modifier.alpha(if (isShown) 1f else 0f).clearAndSetSemantics { contentDescription = loading }) {
        ListSectionHeader(title = title, hasDivider = false)
        for ((index, width) in listOf(120, 88, 148, 104, 132, 96).withIndex()) {
            ListItem(
                leadingContent = ListItemContent.RadioButton(selected = false, enabled = false),
                // The first is the phone's language, with a line that says so, for whoever never picked one
                supportingContent = if (index == 0) {
                    { Text("\u00A0") }
                } else {
                    null
                },
            ) {
                Box(Modifier.width(width.dp).height(16.dp).background(ElementTheme.colors.placeholderBackground, CircleShape))
            }
        }
    }
}

private const val PLACEHOLDER_DELAY_MS = 250L

/** The search field's place in the list, after the title. */
private const val SEARCH_INDEX = 1

/** Lower than this, the title and the search field together would leave no room for the languages. */
private val LOW_PAGE = 280.dp
