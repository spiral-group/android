/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.search

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.callstab.impl.CallsTabEvent
import io.element.android.features.callstab.impl.CallsTabState
import io.element.android.features.callstab.impl.list.CallRowActions
import io.element.android.features.callstab.impl.list.CallTapGuard
import io.element.android.features.callstab.impl.list.DrawnBefore
import io.element.android.features.callstab.impl.list.LoadMoreEffect
import io.element.android.features.callstab.impl.list.LoadingOlderCalls
import io.element.android.features.callstab.impl.list.PushAtEnd
import io.element.android.features.callstab.impl.list.ScrollToTopEffect
import io.element.android.features.callstab.impl.list.callRows
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.designsystem.spiral.SpiralSectionHeading
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** Of a line under the rows, over and under it. */
private val LINE_PADDING = 12.dp

/** Under the bar, for one with no rows over it. */
private val ALONE_PADDING = 48.dp

/** Who answers of Contacts, then of the calls; a group without anybody isn't there. Under both, what may still come. */
@Composable
internal fun CallsResultsView(
    results: CallsResults,
    state: CallsTabState,
    scope: HomeTabScope,
    actions: CallRowActions,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    now: () -> Long = SystemClock::elapsedRealtime,
) {
    // Each query begins at its first answer, and keeps its place through a profile or a turned phone: the place alone is saved, never the query
    val lazyListState = rememberSaveable(results.query, saver = LazyListState.Saver) { LazyListState() }
    ScrollToTopEffect(scope, lazyListState)
    val eventSink by rememberUpdatedState(state.eventSink)
    // One for both groups, as either rings somebody at a tap
    val guard = remember { CallTapGuard(now) }
    val contacts = results.contacts?.takeIf { it.ids.isNotEmpty() }
    val contactIds = contacts?.ids.orEmpty()
    val firstId = contactIds.firstOrNull() ?: results.calls.firstOrNull()?.id?.value
    val drawnBefore = remember(lazyListState) { DrawnBefore(firstId) }
    SideEffect {
        guard.onRows(results.calls, above = contactIds)
        // One half may come a moment after the other: at its top the list stays there, and shows what came over it
        if (drawnBefore.first != firstId && !lazyListState.canScrollBackward) lazyListState.requestScrollToItem(0)
        drawnBefore.first = firstId
    }
    val rowCount = contactIds.sizeWithHeading() + results.calls.sizeWithHeading()
    val push = remember { PushAtEnd() }
    LoadMoreEffect(results.hasMore, rowCount, lazyListState, push, key = lazyListState) { eventSink(CallsTabEvent.LoadMore) }
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(push)
            .testTag(TestTags.spiralCallsResults),
        state = lazyListState,
        contentPadding = contentPadding,
    ) {
        if (contacts != null) {
            item(key = "contacts", contentType = "heading") { SpiralSectionHeading(title = stringResource(SpiralStrings.screen_contacts_title)) }
            with(contacts) {
                rows(
                    scope = scope,
                    isEnabled = !state.isSelecting,
                    mayCall = { guard.allowsCall(isScrolling = lazyListState.isScrollInProgress) },
                    mayCallByName = guard::allowsNamedCall,
                )
            }
        }
        if (results.calls.isNotEmpty()) {
            item(key = "calls", contentType = "heading") { SpiralSectionHeading(title = stringResource(SpiralStrings.screen_home_tab_calls)) }
            callRows(results.calls, state, lazyListState, guard, actions) { eventSink(it) }
        }
        results.end?.let { end -> item(key = end.name, contentType = end) { ResultsEndView(end, isAlone = rowCount == 0) } }
    }
}

private fun List<*>.sizeWithHeading() = if (isEmpty()) 0 else size + 1

/** What stands under the rows; alone, each of them in the same place, so that one takes another's without a jump. */
@Composable
private fun ResultsEndView(end: ResultsEnd, isAlone: Boolean) {
    val modifier = if (isAlone) Modifier.padding(top = ALONE_PADDING - LINE_PADDING) else Modifier
    when (end) {
        ResultsEnd.ReadingOlder -> LoadingOlderCalls(modifier)
        ResultsEnd.LookingInContacts -> QuietSpinner(modifier)
        ResultsEnd.Offline -> QuietLine(stringResource(CommonStrings.common_offline), ElementTheme.typography.fontBodyMdRegular, modifier)
        ResultsEnd.NoResults -> QuietLine(stringResource(CommonStrings.common_no_results), ElementTheme.typography.fontBodyLgRegular, modifier)
    }
}

/** As high as the line of «No results», which may take its place. */
@Composable
private fun QuietSpinner(modifier: Modifier = Modifier) {
    val label = stringResource(CommonStrings.common_loading)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = LINE_PADDING)
            .height(ElementTheme.typography.fontBodyLgRegular.lineHeight.toDp())
            .clearAndSetSemantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun QuietLine(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    Text(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = LINE_PADDING)
            .semantics { liveRegion = LiveRegionMode.Polite },
        text = text,
        style = style,
        color = ElementTheme.colors.textSecondary,
        textAlign = TextAlign.Center,
    )
}
