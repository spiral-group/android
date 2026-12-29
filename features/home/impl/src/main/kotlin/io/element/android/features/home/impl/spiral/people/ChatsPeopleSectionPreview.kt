/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.people

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.PreviewParameter
import io.element.android.features.home.impl.search.GlobalSearchView
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight

@PreviewsDayNight
@Composable
internal fun ChatsPeopleSectionPreview(@PreviewParameter(ChatsPeopleSearchPreviewParam::class) state: ChatsPeopleSearchPreview) = ElementPreview {
    ContentToPreview(state)
}

@Composable
private fun ContentToPreview(state: ChatsPeopleSearchPreview) {
    GlobalSearchView(state = state.search, onSelectSearchResult = { _, _ -> }, people = state.people)
}
