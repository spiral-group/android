/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.aliasScreenTitle
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar

/**
 * Spiral's settings pages (Privacy, About, Security, Your data): Element's PreferencePage, with its rows scrolling in an area that
 * ends above the navigation bar, as room details' and the agent page's do.
 *
 * Compose reports no scroll to TalkBack for the first scroll it is asked for when nothing on the page has changed since TalkBack
 * started reading it. With the rows running on behind the bar, a row half under it counted as on screen, so TalkBack's first
 * scroll was that unreported one, and TalkBack went back to Back and the title (Privacy at 200 %, TalkBack walk 2026-12-06).
 * Ending the area at the bar makes TalkBack bring the row into view first, a scroll Compose does report. Element's own pages keep
 * PreferencePage as upstream has it.
 */
@Composable
fun SpiralPreferencePage(
    title: String,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(onClick = onBackClick) },
                title = {
                    Text(
                        modifier = Modifier.semantics { heading() },
                        text = title,
                        style = ElementTheme.typography.aliasScreenTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        },
        snackbarHost = snackbarHost,
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .consumeWindowInsets(contentPadding)
                .verticalScroll(rememberScrollState()),
            content = content,
        )
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralPreferencePagePreview() = ElementPreview {
    SpiralPreferencePage(title = "Privacy", onBackClick = {}) {
        PreferenceCategory(title = "Your appearance") {
            Text(text = "Others see when you're online.", modifier = Modifier.padding(16.dp))
        }
    }
}
