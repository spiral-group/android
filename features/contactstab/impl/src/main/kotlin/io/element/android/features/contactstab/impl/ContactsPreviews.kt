/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.callstab.api.CallsChip
import io.element.android.features.callstab.api.CallsChips
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabPage
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

@PreviewsDayNight
@Composable
internal fun ContactsViewPreview(@PreviewParameter(ContactsStatePreviewParam::class) state: ContactsState) = ElementPreview {
    ContentToPreview(state)
}

@Preview(device = "spec:width=411dp,height=891dp,orientation=landscape")
@Composable
internal fun ContactsViewLandscapePreview() = ElementPreview {
    ContentToPreview(aContactsState(content = aPeopleContent(card = ContactsCard.FindPeople)))
}

@Preview
@Composable
internal fun ContactsViewA11yPreview() = ElementPreview {
    ContentToPreview(aContactsState())
}

@PreviewsDayNight
@Composable
internal fun FindPeopleInfoSheetPreview() = ElementPreview {
    FindPeopleInfoSheet(onDismiss = {})
}

/** In the tab's page, as the Calls tab draws it. */
@Composable
private fun ContentToPreview(state: ContactsState) {
    HomeTabPage(
        title = stringResource(SpiralStrings.screen_home_tab_calls),
        scope = PreviewScope,
        actions = {
            IconButton(onClick = {}) {
                Icon(imageVector = CompoundIcons.Search(), contentDescription = stringResource(CommonStrings.action_search))
            }
        },
        belowTitle = { CallsChips(chosen = CallsChip.Contacts, onChoose = {}) },
    ) { contentPadding ->
        ContactsView(
            state = state,
            scope = PreviewScope,
            contentPadding = contentPadding,
        )
    }
}

private object PreviewScope : HomeTabScope {
    override val bottomBarPadding = PaddingValues(bottom = 96.dp)
    override val reselections: Flow<Unit> = emptyFlow()
    override fun open(route: HomeRoute) = Unit
}
