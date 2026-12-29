/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.features.callstab.api.CallsContactLook
import io.element.android.features.callstab.api.CallsContactRow
import io.element.android.features.callstab.api.ContactsAnswer
import io.element.android.features.callstab.impl.list.CallRowState
import io.element.android.features.callstab.impl.search.CallsAnswer
import io.element.android.features.callstab.impl.search.CallsSearch
import io.element.android.features.callstab.impl.search.ResultsEnd
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

@PreviewsDayNight
@Composable
internal fun CallsTabViewPreview(@PreviewParameter(CallsTabStatePreviewParam::class) state: CallsTabState) = ElementPreview {
    ContentToPreview(state)
}

@Preview(device = "spec:width=411dp,height=891dp,orientation=landscape")
@Composable
internal fun CallsTabViewLandscapePreview() = ElementPreview {
    ContentToPreview(aCallsTabState())
}

@Preview
@Composable
internal fun CallsTabViewA11yPreview() = ElementPreview {
    ContentToPreview(aCallsTabState())
}

@PreviewsDayNight
@Composable
internal fun CallsSearchViewPreview(@PreviewParameter(SearchCallsTabStatePreviewParam::class) state: CallsTabState) = ElementPreview {
    ContentToPreview(state)
}

@Composable
private fun ContentToPreview(state: CallsTabState) {
    val locale = LocalConfiguration.current.locales[0]
    fun ImmutableList<CallRowState>.inWords() = map { it.copy(time = PreviewTimes.inWords(it.time, locale)) }.toImmutableList()
    val content = (state.content as? CallsContent.Rows)?.let { it.copy(rows = it.rows.inWords()) }
    val answer = (state.answer as? CallsAnswer.Results)?.let { CallsAnswer.Results(it.results.copy(calls = it.results.calls.inWords())) }
    CallsTabView(
        state = state.copy(content = content ?: state.content, answer = answer ?: state.answer, hasContacts = true),
        scope = PreviewScope,
        onCallBack = { _, _ -> },
        onOpenRunningCall = {},
        onOpenChat = {}
    )
}

private object PreviewScope : HomeTabScope {
    override val bottomBarPadding = PaddingValues(bottom = 96.dp)
    override val reselections: Flow<Unit> = emptyFlow()
    override fun open(route: HomeRoute) = Unit
}

/** Contacts' own rows, with people of no phone book. */
internal class PreviewAnswer(override val query: String, private vararg val people: Pair<String, String>) : ContactsAnswer {
    override val ids = people.map { it.second }
    override val isWhole = true

    override fun LazyListScope.rows(scope: HomeTabScope, isEnabled: Boolean, mayCall: () -> Boolean, mayCallByName: () -> Boolean) {
        items(people, key = { it.second }) { (name, handle) ->
            val avatar = AvatarData(id = "$handle:server", name = name, size = AvatarSize.RoomListItem)
            CallsContactRow(
                look = CallsContactLook(name, isNameHandle = false, handle, isSubtitleHandle = true, avatar),
                onOpen = {},
                onCall = {},
                onNamedCall = {},
                isEnabled = isEnabled,
            )
        }
    }
}

internal class SearchCallsTabStatePreviewParam : PreviewParameterProvider<CallsTabState> {
    override val values: Sequence<CallsTabState>
        get() {
            val iryna = PreviewAnswer("iryna", "Iryna Bondar" to "@iryna.b")
            val calls = listOf(
                aCallRowState(2, "Iryna Bondar", aCall(SpiralCall.Outcome.Missed), time = "9:12", count = 2),
                aCallRowState(
                    id = 16,
                    name = "Iryna Bondar",
                    call = aCall(SpiralCall.Outcome.Answered(1080), direction = SpiralCall.Direction.Outgoing),
                    time = "2026-12-12",
                ),
            )
            return sequenceOf(
                // Nothing typed yet: the list as it was, the chips' room kept
                aCallsTabState(search = CallsSearch().apply { open() }, hasContacts = true),
                aSearchedState("iryna", calls, iryna, ResultsEnd.ReadingOlder),
                aSearchedState("iryna", contacts = iryna),
                aSearchedState("trip", listOf(boardRows()[8])),
                aSearchedState("iryna", calls.take(1), iryna, ResultsEnd.Offline),
                aSearchedState("zzz", end = ResultsEnd.ReadingOlder),
                aSearchedState("zzz", end = ResultsEnd.LookingInContacts),
                aSearchedState("zzz", end = ResultsEnd.NoResults),
                aSearchedState("iryna", calls, iryna, selected = calls.take(1)),
            )
        }
}
