/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.callstab.api.CallsChip
import io.element.android.features.callstab.api.CallsContacts
import io.element.android.features.callstab.impl.list.CallRowActions
import io.element.android.features.callstab.impl.list.CallRowState
import io.element.android.features.callstab.impl.list.CallsListView
import io.element.android.features.callstab.impl.list.MOVED_ROWS_MILLIS
import io.element.android.features.callstab.impl.list.ROWS_BEFORE_END
import io.element.android.features.callstab.impl.search.CallsAnswer
import io.element.android.features.callstab.impl.search.CallsSearch
import io.element.android.features.callstab.impl.search.ResultsEnd
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "w360dp-h640dp")
class CallsTabViewTest : RobolectricTest() {
    private val called = mutableListOf<Pair<String, SpiralCall.Kind>>()
    private val opened = mutableListOf<String>()
    private val returned = mutableListOf<String>()
    private val events = EventsRecorder<CallsTabEvent>(expectEvents = true)
    private val reselections = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val scope = object : HomeTabScope {
        override val bottomBarPadding = PaddingValues()
        override val reselections = this@CallsTabViewTest.reselections
        override fun open(route: HomeRoute) = Unit
    }

    private fun aState(vararg rows: CallRowState, hasMore: Boolean = false, isReading: Boolean = hasMore) =
        aCallsTabState(content = aRowsContent(rows.toList(), hasMore = hasMore, isReading = isReading), eventSink = events)

    private fun AndroidComposeUiTest<ComponentActivity>.setTab(contacts: CallsContacts? = null, state: () -> CallsTabState) = setContent {
        CallsTabView(
            state = state().let { if (contacts == null) it else it.copy(contacts = contacts, hasContacts = true) },
            scope = scope,
            onCallBack = { row, kind -> called += row.name.orEmpty() to kind },
            onOpenRunningCall = { returned += it.name.orEmpty() },
            onOpenChat = { opened += it.name.orEmpty() },
        )
    }

    private fun AndroidComposeUiTest<ComponentActivity>.row(name: String) = onNode(hasContentDescription(name, substring = true))

    private fun AndroidComposeUiTest<ComponentActivity>.chip(label: Int) = onNode(hasText(string(label)) and hasClickAction())

    private fun AndroidComposeUiTest<ComponentActivity>.string(id: Int, vararg args: Any) = activity!!.getString(id, *args)

    @Test
    fun `a tap calls back once, however fast the second comes, voice or video as Rust says`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aState(aCallRowState(name = "Olena", tap = SpiralCallTap.CallBack(SpiralCall.Kind.Video)))
        setTab { state }
        row("Olena").performTouchInput { click() }
        row("Olena").performTouchInput { click() }
        assertThat(called).containsExactly("Olena" to SpiralCall.Kind.Video)
        assertThat(opened).isEmpty()
    }

    /**
     * As much as a finger always tells, however busy the phone is. `adb shell input swipe` may tell less, a press and a release far from it with
     * no move between, which Compose takes for a tap: a call it starts on a busy emulator is no finger's.
     */
    @Test
    fun `a finger that flies over the rows calls nobody, though only one move of it is told`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = List(60) { aCallRowState(it, "Person $it") }
        val state = aCallsTabState(content = aRowsContent(rows))
        setTab { state }
        onNodeWithTag(TestTags.spiralCallsList.value).performTouchInput {
            down(center)
            moveBy(Offset(0f, -200.dp.toPx()), delayMillis = 1)
            up()
        }
        waitForIdle()
        assertThat(called).isEmpty()
        assertThat(opened).isEmpty()
    }

    @Test
    fun `a tap as a new call comes on top calls nobody`() = runAndroidComposeUiTest<ComponentActivity> {
        val olena = aCallRowState(1, "Olena")
        var state by mutableStateOf(aState(olena))
        setTab { state }
        waitForIdle()
        state = aState(aCallRowState(2, "Taras"), olena)
        waitForIdle()
        row("Taras").performTouchInput { click() }
        row("Olena").performTouchInput { click() }
        assertThat(called).isEmpty()
    }

    @Test
    fun `a tap that opens the chat, and the button at the end, open it`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aState(aCallRowState(1, "Trip", tap = SpiralCallTap.OpenChat), aCallRowState(2, "Olena"))
        setTab { state }
        row("Trip").performClick()
        row("Olena").performTouchInput { click(Offset(width - 28 * density, centerY)) }
        assertThat(opened).containsExactly("Trip", "Olena").inOrder()
        assertThat(called).isEmpty()
    }

    @Test
    fun `a tap on a call that goes on is the call's, its button at the end the chat's`() = runAndroidComposeUiTest<ComponentActivity> {
        val open = SpiralCallTap.OpenChat
        val design = aCallRowState(1, "Design", aCall(aRunningCall(isGroup = true)), tap = open, canDelete = false)
        val state = aState(design, aCallRowState(2, "Taras", aCall(SpiralCall.Outcome.Ringing), tap = open, canDelete = false))
        setTab { state }
        row("Design").performClick()
        assertThat(returned).containsExactly("Design")
        assertThat(opened).isEmpty()
        row("Design").performTouchInput { click(Offset(width - 28 * density, centerY)) }
        // One that still rings isn't on yet: its chat
        row("Taras").performClick()
        assertThat(opened).containsExactly("Design", "Taras").inOrder()
        assertThat(returned).hasSize(1)
        // It opens the call or the chat, so it is named for neither
        assertThat(row("Design").fetchSemanticsNode().config[SemanticsActions.OnClick].label).isNull()
        assertThat(row("Taras").fetchSemanticsNode().config[SemanticsActions.OnClick].label).isEqualTo("Open chat")
    }

    @Test
    fun `a row says who, how many, what, voice or video, how long and when, and has its actions by name`() = runAndroidComposeUiTest<ComponentActivity> {
        val open = SpiralCallTap.OpenChat
        val missed = aCallRowState(1, "Iryna", aCall(SpiralCall.Outcome.Missed, SpiralCall.Kind.Video), time = "9:12", count = 2)
        val answered = aCallRowState(2, "Olena", aCall(SpiralCall.Outcome.Answered(89)), time = "Tue", spokenTime = "Yesterday")
        val group = aCallRowState(3, "Trip", aCall(SpiralCall.Outcome.Group(60, isOwnJoined = false), isMissed = true), time = "Fri", tap = open)
        val live = aCallRowState(4, "Design", aCall(aRunningCall(isGroup = true)), time = "Now", tap = open, canDelete = false)
        val rings = aCallRowState(5, "Taras", aCall(SpiralCall.Outcome.Ringing), time = "Now", tap = open, canDelete = false)
        val state = aState(missed, answered, group, live, rings)
        setTab { state }
        fun said(name: String) = row(name).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertThat(said("Iryna")).isEqualTo("Iryna (2), Missed call, Video call, 9:12")
        assertThat(said("Olena")).isEqualTo("Olena, Incoming call, Voice call, 1 minute, Yesterday")
        assertThat(said("Trip")).isEqualTo("Trip, Missed group call, Voice call, 1 minute, Fri")
        assertThat(said("Design")).isEqualTo("Design, Group call in progress, Voice call, Now")
        assertThat(said("Taras")).isEqualTo("Taras, Incoming call, Voice call, Now")
        fun actions(name: String) = row(name).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertThat(actions("Iryna").map { it.label }).containsExactly("Video call", "Open chat", "Delete").inOrder()
        assertThat(actions("Trip").map { it.label }).containsExactly("Open chat", "Delete").inOrder()
        assertThat(actions("Design").map { it.label }).containsExactly("Open chat")
        assertThat(actions("Taras").map { it.label }).containsExactly("Open chat")
        actions("Iryna").forEach { it.action() }
        assertThat(called).containsExactly("Iryna" to SpiralCall.Kind.Video)
        assertThat(opened).containsExactly("Iryna")
        events.assertSingle(CallsTabEvent.AskToDelete(missed))
    }

    @Test
    fun `a swiped row asks and stays, one that goes on isn't swiped`() = runAndroidComposeUiTest<ComponentActivity> {
        val live = aCallRowState(1, "Live", aCall(aRunningCall()), canDelete = false)
        val olena = aCallRowState(2, "Olena")
        val state = aState(live, olena)
        setTab { state }
        row("Live").performTouchInput { swipeLeft() }
        waitForIdle()
        row("Olena").performTouchInput { swipeLeft() }
        waitForIdle()
        events.assertSingle(CallsTabEvent.AskToDelete(olena))
        assertThat(row("Olena").getBoundsInRoot().left.value).isWithin(1f).of(0f)
    }

    @Test
    fun `a long press selects, then taps do, and Back, the cross and the bin are the selection's`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = arrayOf(aCallRowState(1, "Iryna"), aCallRowState(2, "Olena"))
        var state by mutableStateOf(aState(*rows))
        setTab { state }
        row("Iryna").performTouchInput { longClick() }
        state = state.copy(selected = aCallsTabState(selected = listOf(rows[0])).selected, selectedCallCount = 2)
        waitForIdle()
        onNodeWithText("2 selected").assertExists()
        row("Iryna").assertIsSelected()
        row("Olena").performClick()
        onNodeWithContentDescription(string(CommonStrings.action_delete)).performClick()
        onNodeWithContentDescription(string(CommonStrings.action_cancel)).performClick()
        activity!!.onBackPressedDispatcher.onBackPressed()
        waitForIdle()
        events.assertList(
            listOf(
                CallsTabEvent.ToggleSelection(rows[0]),
                CallsTabEvent.ToggleSelection(rows[1]),
                CallsTabEvent.AskToDeleteSelected,
                CallsTabEvent.EndSelection,
                CallsTabEvent.EndSelection,
            )
        )
        assertThat(called).isEmpty()
    }

    @Test
    fun `while selecting, a call that goes on is nothing to tap`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = arrayOf(aCallRowState(1, "Design", aCall(aRunningCall()), canDelete = false), aCallRowState(2, "Olena"))
        val state = aState(*rows).copy(selected = aCallsTabState(selected = listOf(rows[1])).selected, selectedCallCount = 1)
        setTab { state }
        row("Design").assertIsNotEnabled()
        row("Olena").assertIsEnabled()
    }

    @Test
    fun `a tap while the list scrolls calls nobody`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aState(*Array(60) { aCallRowState(it, "Person $it") })
        setTab { state }
        onNodeWithTag(TestTags.spiralCallsList.value).performScrollToIndex(8)
        waitForIdle()
        mainClock.autoAdvance = false
        // The tab tapped again: the list is on its way to the top
        reselections.tryEmit(Unit)
        repeat(4) { mainClock.advanceTimeByFrame() }
        row("Person 9,").performSemanticsAction(SemanticsActions.OnClick)
        assertThat(called).isEmpty()
        mainClock.autoAdvance = true
        waitForIdle()
        row("Person 3,").performSemanticsAction(SemanticsActions.OnClick)
        assertThat(called.map { it.first }).containsExactly("Person 3")
    }

    @Test
    fun `a call chosen by its name twice in a row calls once`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aState(aCallRowState(name = "Olena"))
        setTab { state }
        val call = row("Olena").fetchSemanticsNode().config[SemanticsActions.CustomActions].first()
        call.action()
        call.action()
        assertThat(called).hasSize(1)
    }

    @Test
    fun `selecting moves no row`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = arrayOf(aCallRowState(1, "Iryna"), aCallRowState(2, "Olena"))
        var state by mutableStateOf(aState(*rows))
        setTab { state }
        val before = row("Olena").getBoundsInRoot()
        state = state.copy(selected = aCallsTabState(selected = listOf(rows[0])).selected, selectedCallCount = 1)
        waitForIdle()
        assertThat(row("Olena").getBoundsInRoot()).isEqualTo(before)
    }

    @Test
    fun `the question is in the number of the calls, and a failure is said`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aState(aCallRowState()).copy(deletion = CallsDeletion(aCallRowState().callIds)))
        setTab { state }
        onNodeWithText(string(SpiralStrings.screen_calls_delete_title)).assertExists()
        onNodeWithText(string(SpiralStrings.screen_calls_delete_message)).assertExists()
        state = state.copy(deletion = CallsDeletion(aCallRowState(count = 5).callIds))
        waitForIdle()
        onNodeWithText(activity!!.resources.getQuantityString(SpiralPlurals.screen_calls_delete_several_title, 5, 5)).assertExists()
        onNodeWithText(string(SpiralStrings.screen_calls_delete_several_message)).assertExists()
        onNodeWithText(string(CommonStrings.action_delete)).performClick()
        events.assertSingle(CallsTabEvent.ConfirmDeletion)
        state = state.copy(deletion = null, hasDeleteFailed = true)
        waitForIdle()
        onNodeWithText(string(SpiralStrings.screen_calls_delete_failed)).assertExists()
        row("Olena Koval").assertExists()
    }

    @Test
    fun `an empty list says there are no calls only when that is known`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aCallsTabState(content = CallsContent.Empty(NoRows.NotKnown)))
        setTab { state }
        onNodeWithText(string(SpiralStrings.screen_calls_empty_message)).assertExists()
        onNodeWithText(string(SpiralStrings.screen_calls_empty_title)).assertDoesNotExist()
        state = aCallsTabState(content = CallsContent.Empty(NoRows.NoCalls))
        waitForIdle()
        onNodeWithText(string(SpiralStrings.screen_calls_empty_title)).assertExists()
        state = aCallsTabState(content = CallsContent.Empty(NoRows.NoMissedCalls), filter = SpiralCallFilter.Missed)
        waitForIdle()
        onNodeWithText(string(SpiralStrings.screen_calls_empty_missed_title)).assertExists()
        // A title alone (operator, 2026-12-22)
        onNodeWithText(string(SpiralStrings.screen_calls_empty_message)).assertDoesNotExist()
        state = aCallsTabState(content = CallsContent.Empty(NoRows.NoCalls))
        waitForIdle()
        // Without Contacts there is no switch, and no button that leads to it
        onNodeWithText(string(SpiralStrings.screen_calls_empty_action)).assertDoesNotExist()
        onNodeWithText(string(SpiralStrings.screen_contacts_title)).assertDoesNotExist()
    }

    @Test
    fun `with Contacts there is a chip for it, and the empty list's button chooses it`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aCallsTabState(content = CallsContent.Empty(NoRows.NoCalls), eventSink = events))
        setTab(FakeCallsContacts()) { state }
        chip(SpiralStrings.screen_calls_filter_all).assertIsSelected()
        onNodeWithText("its people").assertDoesNotExist()
        onNodeWithText(string(SpiralStrings.screen_calls_empty_action)).performClick()
        state = state.copy(chip = CallsChip.Contacts)
        onNodeWithText("its people").assertExists()
        chip(SpiralStrings.screen_contacts_title).assertIsSelected()
        chip(SpiralStrings.screen_calls_filter_all).assertIsNotSelected().performClick()
        events.assertList(listOf(CallsTabEvent.Choose(CallsChip.Contacts), CallsTabEvent.Choose(CallsChip.All)))
    }

    @Test
    fun `the chips are one choice, and the missed calls are one tap away from either side`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aState(aCallRowState()).copy(chip = CallsChip.Contacts))
        setTab(FakeCallsContacts()) { state }
        chip(SpiralStrings.screen_calls_filter_missed).performClick()
        events.assertSingle(CallsTabEvent.Choose(CallsChip.Missed))
        state = state.copy(chip = CallsChip.Missed, filter = SpiralCallFilter.Missed)
        chip(SpiralStrings.screen_calls_filter_missed).assertIsSelected()
        chip(SpiralStrings.screen_calls_filter_all).assertIsNotSelected()
        chip(SpiralStrings.screen_contacts_title).assertIsNotSelected()
        val role = chip(SpiralStrings.screen_contacts_title).fetchSemanticsNode().config[SemanticsProperties.Role]
        assertThat(role).isEqualTo(Role.RadioButton)
        // One group to a screen reader: «1 of 3»
        listOf(SpiralStrings.screen_calls_filter_all, SpiralStrings.screen_calls_filter_missed, SpiralStrings.screen_contacts_title)
            .forEach { chip(it).onParent().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)) }
    }

    @Test
    fun `without Contacts there is no chip for it, and the calls can be searched`() = runAndroidComposeUiTest<ComponentActivity> {
        val state = aState(aCallRowState())
        setTab { state }
        chip(SpiralStrings.screen_calls_filter_missed).assertExists()
        chip(SpiralStrings.screen_contacts_title).assertDoesNotExist()
        onNodeWithContentDescription(string(CommonStrings.action_search)).performClick()
        events.assertSingle(CallsTabEvent.OpenSearch)
    }

    @Test
    fun `the missed calls chosen from Contacts begin at their top, wherever the calls were left`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = List(60) { aCallRowState(it, "Person $it,") }
        var state by mutableStateOf(aCallsTabState(content = aRowsContent(rows)))
        setTab(FakeCallsContacts()) { state }
        onNodeWithTag(TestTags.spiralCallsList.value).performScrollToIndex(30)
        state = state.copy(chip = CallsChip.Contacts)
        waitForIdle()
        state = state.copy(chip = CallsChip.Missed, filter = SpiralCallFilter.Missed)
        waitForIdle()
        row("Person 0,").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `choosing calls takes the chips away and moves no row`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = List(3) { aCallRowState(it, "Person $it,") }
        var state by mutableStateOf(aCallsTabState(content = aRowsContent(rows)))
        setTab(FakeCallsContacts()) { state }
        val before = row("Person 1,").getBoundsInRoot()
        state = aCallsTabState(content = aRowsContent(rows), selected = rows.take(1))
        waitForIdle()
        chip(SpiralStrings.screen_calls_filter_missed).assertDoesNotExist()
        assertThat(row("Person 1,").getBoundsInRoot()).isEqualTo(before)
    }

    @Test
    fun `a thousand calls draw only those in sight, and more are asked for once each time the person scrolls to the end`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var asked = 0
            fun aLongState(rows: List<CallRowState>, hasMore: Boolean = true) =
                aCallsTabState(content = aRowsContent(rows, hasMore = hasMore), eventSink = { if (it == CallsTabEvent.LoadMore) asked++ })
            val rows = List(1_000) { aCallRowState(it, "Person $it") }
            var state by mutableStateOf(aLongState(rows))
            setTab { state }
            val list = onNodeWithTag(TestTags.spiralCallsList.value)
            assertThat(onAllNodesWithTag(TestTags.spiralCallsRow.value).fetchSemanticsNodes().size).isLessThan(20)
            list.performScrollToIndex(970)
            waitForIdle()
            assertThat(asked).isEqualTo(0)
            repeat(5) { list.performTouchInput { swipeUp() } }
            waitForIdle()
            val before = asked
            assertThat(before).isAtLeast(1)
            // Updates while the end stays in sight ask for nothing, with new rows or without
            state = state.copy(isConnecting = true)
            waitForIdle()
            state = aLongState(rows + aCallRowState(1_000, "Person 1000"))
            waitForIdle()
            state = aLongState(rows, hasMore = false)
            waitForIdle()
            state = aLongState(rows)
            waitForIdle()
            assertThat(asked).isEqualTo(before)
            list.performTouchInput { swipeUp() }
            waitForIdle()
            assertThat(asked).isEqualTo(before + 1)
            // Back up, by more than the chips that come back first, the end still in sight, and to the top on a second tap of the tab
            list.performTouchInput { swipeDown(startY = centerY, endY = centerY + 100.dp.toPx()) }
            waitForIdle()
            reselections.tryEmit(Unit)
            waitForIdle()
            row("Person 0,").assertExists()
            assertThat(asked).isEqualTo(before + 1)
        }

    @Test
    fun `the end begins at the third row before it`() = runAndroidComposeUiTest<ComponentActivity> {
        var asked = 0
        val content = aRowsContent(List(60) { aCallRowState(it, "Person $it") }, hasMore = true)
        val state = aCallsTabState(content = content, eventSink = { if (it == CallsTabEvent.LoadMore) asked++ })
        val list = LazyListState()
        setContent {
            CallsListView(
                content = content,
                state = state,
                scope = scope,
                actions = CallRowActions(onCallBack = { _, _ -> }, onOpenRunningCall = {}, onOpenChat = {}),
                contentPadding = PaddingValues(),
                lazyListState = list,
            )
        }
        fun lastInSight() = list.layoutInfo.visibleItemsInfo.last().index
        onNodeWithTag(TestTags.spiralCallsList.value).performScrollToIndex(60 - lastInSight() - 8)
        waitForIdle()
        // Half a row at a time, and no more times than it takes
        repeat(12) {
            if (asked > 0) return@repeat
            assertThat(lastInSight()).isLessThan(60 - ROWS_BEFORE_END)
            onNodeWithTag(TestTags.spiralCallsList.value).performTouchInput {
                down(center)
                moveBy(Offset(0f, -viewConfiguration.touchSlop - 36.dp.toPx()))
                // At rest when it is let go, so that nothing flies on
                repeat(5) { moveBy(Offset.Zero, delayMillis = 50) }
                up()
            }
            waitForIdle()
        }
        assertThat(lastInSight()).isEqualTo(57)
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `older calls that wait for the person say nothing, and a drag to the end asks for them`() = runAndroidComposeUiTest<ComponentActivity> {
        setTab { aState(aCallRowState(1, "Olena"), hasMore = true, isReading = false) }
        waitForIdle()
        onNodeWithText(string(SpiralStrings.screen_calls_loading_older)).assertDoesNotExist()
        onNodeWithTag(TestTags.spiralCallsList.value).performTouchInput { swipeUp() }
        waitForIdle()
        events.assertSingle(CallsTabEvent.LoadMore)
    }

    @Test
    fun `a list that opens with its end in sight says that older ones are loading and asks for nothing until it is dragged`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var state by mutableStateOf(aState(aCallRowState(1, "Olena"), hasMore = true))
            setTab { state }
            waitForIdle()
            val loading = onNodeWithText(string(SpiralStrings.screen_calls_loading_older))
            loading.assertExists()
            state = aState(aCallRowState(1, "Olena"), aCallRowState(2, "Taras"), hasMore = true)
            waitForIdle()
            events.assertEmpty()
            onNodeWithTag(TestTags.spiralCallsList.value).performTouchInput { swipeUp() }
            waitForIdle()
            events.assertSingle(CallsTabEvent.LoadMore)
            state = aState(aCallRowState(1, "Olena"), aCallRowState(2, "Taras"))
            waitForIdle()
            loading.assertDoesNotExist()
        }

    @Test
    fun `a list shown again where it was left, near its end, asks for nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        var asked = 0
        val rows = List(60) { aCallRowState(it, "Person $it") }
        val state = aCallsTabState(content = aRowsContent(rows, hasMore = true), eventSink = { if (it == CallsTabEvent.LoadMore) asked++ })
        var isShown by mutableStateOf(true)
        setContent {
            // As Home keeps a tab's scroll while another one shows
            val holder = rememberSaveableStateHolder()
            if (isShown) {
                holder.SaveableStateProvider("calls") {
                    CallsTabView(state = state, scope = scope, onCallBack = { _, _ -> }, onOpenRunningCall = {}, onOpenChat = {})
                }
            }
        }
        repeat(6) { onNodeWithTag(TestTags.spiralCallsList.value).performTouchInput { swipeUp() } }
        waitForIdle()
        val before = asked
        assertThat(before).isAtLeast(1)
        isShown = false
        waitForIdle()
        isShown = true
        waitForIdle()
        row("Person 59,").assertExists()
        assertThat(asked).isEqualTo(before)
    }

    @Test
    fun `each side comes back where it was left, from the other and from a search`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aState(*Array(60) { aCallRowState(it, "Person $it,") }))
        val contacts = object : FakeCallsContacts() {
            @Composable
            override fun Content(scope: HomeTabScope, contentPadding: PaddingValues, modifier: Modifier) {
                LazyColumn(modifier = modifier.testTag("contacts")) { items(60) { Text("Contact $it.", modifier = Modifier.height(64.dp)) } }
            }
        }
        setTab(contacts) { state }
        val search = aSearchedState("ole", listOf(aCallRowState(99, "Olena")))
        fun searchAndClose() {
            val before = state
            state = search
            waitForIdle()
            row("Olena").assertIsDisplayed()
            state = before
            waitForIdle()
        }
        onNodeWithTag(TestTags.spiralCallsList.value).performScrollToIndex(30)
        searchAndClose()
        row("Person 30,").assertIsDisplayed()
        state = state.copy(chip = CallsChip.Contacts)
        onNodeWithTag("contacts").performScrollToIndex(40)
        searchAndClose()
        onNodeWithText("Contact 40.").assertIsDisplayed()
        state = state.copy(chip = CallsChip.All)
        waitForIdle()
        row("Person 30,").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the search opens in the title's place with the keyboard, and moves no row until something is typed`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var state by mutableStateOf(aState(aCallRowState(1, "Olena"), aCallRowState(2, "Taras")))
            setTab(FakeCallsContacts()) { state }
            val before = row("Taras").getBoundsInRoot()
            val search = CallsSearch().apply { open() }
            state = state.copy(search = search)
            waitForIdle()
            assertThat(row("Taras").getBoundsInRoot()).isEqualTo(before)
            onNodeWithText(string(SpiralStrings.screen_home_tab_calls)).assertDoesNotExist()
            chip(SpiralStrings.screen_calls_filter_missed).assertDoesNotExist()
            onNodeWithContentDescription(string(CommonStrings.a11y_clear_search_field)).assertDoesNotExist()
            onNode(hasSetTextAction()).assertIsFocused().performTextInput("ole")
            assertThat(search.query).isEqualTo("ole")
            // The keyboard's Search puts it away, and the letters stay
            onNode(hasSetTextAction()).performImeAction()
            onNode(hasSetTextAction() and hasText("ole")).assertIsNotFocused()
            onNodeWithContentDescription(string(CommonStrings.a11y_clear_search_field)).performClick()
            onNodeWithContentDescription(string(CommonStrings.action_back)).performClick()
            activity!!.onBackPressedDispatcher.onBackPressed()
            waitForIdle()
            events.assertList(listOf(CallsTabEvent.ClearSearch, CallsTabEvent.CloseSearch, CallsTabEvent.CloseSearch))
        }

    /** By what a screen reader is told of the page: Compose leaves out a node that others cover, which its semantics still have. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a screen reader finds the search by its heading, empty and typed in`() = runAndroidComposeUiTest<ComponentActivity> {
        val manager = activity!!.getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setTouchExplorationEnabled(true)
        val state = aCallsTabState(content = aRowsContent(listOf(aCallRowState())), search = CallsSearch().apply { open() })
        setTab { state }
        fun headings(): List<String> {
            waitForIdle()
            val field = onNode(hasSetTextAction()).fetchSemanticsNode()
            val nodes = (field.root as ViewRootForTest).view.accessibilityNodeProvider
            return onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
                .mapNotNull { nodes.createAccessibilityNodeInfo(it.id) }
                .filter { it.isHeading }
                .map { it.text?.toString().orEmpty() }
        }
        assertThat(headings()).hasSize(1)
        onNode(hasSetTextAction()).performTextInput("ole")
        assertThat(headings()).containsExactly("ole")
    }

    @Test
    fun `the contacts stand over the calls, a group nobody is in isn't there, and what may come is said under both`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val olena = listOf(aCallRowState(1, "Olena"))
            var state by mutableStateOf(aSearchedState("ole", olena, FakeContactsAnswer("ole", "@olena"), ResultsEnd.ReadingOlder))
            setTab(FakeCallsContacts()) { state }
            val people = onNodeWithText(string(SpiralStrings.screen_contacts_title))
            val calls = onNodeWithText(string(SpiralStrings.screen_home_tab_calls))
            val older = onNodeWithText(string(SpiralStrings.screen_calls_loading_older))
            val order = listOf(people, onNodeWithText("contact @olena"), calls, row("Olena"), older).map { it.getBoundsInRoot().top }
            assertThat(order).isInStrictOrder()
            state = aSearchedState("ole", contacts = FakeContactsAnswer("ole", "@olena"), end = ResultsEnd.Offline)
            waitForIdle()
            calls.assertDoesNotExist()
            older.assertDoesNotExist()
            onNodeWithText(string(CommonStrings.common_offline)).assertIsDisplayed()
            onNodeWithText(string(CommonStrings.common_no_results)).assertDoesNotExist()
            state = aSearchedState("ole", olena)
            waitForIdle()
            people.assertDoesNotExist()
            calls.assertIsDisplayed()
            state = aSearchedState("zzz", end = ResultsEnd.NoResults)
            waitForIdle()
            calls.assertDoesNotExist()
            onNodeWithText(string(CommonStrings.common_no_results)).assertIsDisplayed()
        }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `with no rows over it each word of a search stands in the same place`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aSearchedState("zzz", end = ResultsEnd.ReadingOlder))
        setTab(FakeCallsContacts()) { state }
        fun top(text: Int) = onNodeWithText(string(text)).getBoundsInRoot().top.value
        val reading = top(SpiralStrings.screen_calls_loading_older)
        state = aSearchedState("zzz", end = ResultsEnd.Offline)
        assertThat(top(CommonStrings.common_offline)).isWithin(0.5f).of(reading)
        state = aSearchedState("zzz", end = ResultsEnd.NoResults)
        assertThat(top(CommonStrings.common_no_results)).isWithin(0.5f).of(reading)
        val noResults = onNodeWithText(string(CommonStrings.common_no_results)).getBoundsInRoot()
        state = aSearchedState("zzz", end = ResultsEnd.LookingInContacts)
        val spinner = onNodeWithContentDescription(string(CommonStrings.common_loading)).getBoundsInRoot()
        assertThat(spinner.top.value).isWithin(0.5f).of(noResults.top.value)
        assertThat(spinner.bottom.value).isWithin(0.5f).of(noResults.bottom.value)
        assertThat(reading).isWithin(0.5f).of(onNodeWithTag(TestTags.spiralCallsResults.value).getBoundsInRoot().top.value + 48f)
    }

    @Test
    fun `choosing in a search takes the field's place, and Back ends it before the search`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = listOf(aCallRowState(1, "Olena"), aCallRowState(2, "Olena K."))
        // One field, as in the app: it took the keyboard as it opened
        val search = aSearchedState("ole").search
        var state by mutableStateOf(aSearchedState("ole", rows).copy(search = search, eventSink = events))
        setTab(FakeCallsContacts()) { state }
        onNode(hasSetTextAction()).assertIsFocused()
        onNode(hasContentDescription("Olena K.", substring = true)).performTouchInput { longClick() }
        events.assertSingle(CallsTabEvent.ToggleSelection(rows[1]))
        events.clear()
        state = aSearchedState("ole", rows, selected = rows.take(1)).copy(search = search, eventSink = events)
        waitForIdle()
        onNodeWithText("1 selected").assertExists()
        onNode(hasSetTextAction()).assertDoesNotExist()
        activity!!.onBackPressedDispatcher.onBackPressed()
        waitForIdle()
        events.assertSingle(CallsTabEvent.EndSelection)
        state = aSearchedState("ole", rows).copy(search = search, eventSink = events)
        waitForIdle()
        // Its letters are there, and the keyboard doesn't come by itself
        onNode(hasSetTextAction() and hasText("ole")).assertIsNotFocused()
    }

    @Test
    fun `each query begins at its first answer, and its place is kept through a profile`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = List(60) { aCallRowState(it, "Person $it,") }
        var state by mutableStateOf(aSearchedState("person", rows))
        var isShown by mutableStateOf(true)
        setContent {
            val holder = rememberSaveableStateHolder()
            if (isShown) {
                holder.SaveableStateProvider("tab") {
                    CallsTabView(state = state, scope = scope, onCallBack = { _, _ -> }, onOpenRunningCall = {}, onOpenChat = {})
                }
            }
        }
        val list = onNodeWithTag(TestTags.spiralCallsResults.value)
        list.performScrollToIndex(31)
        isShown = false
        waitForIdle()
        isShown = true
        waitForIdle()
        row("Person 30,").assertIsDisplayed()
        state = aSearchedState("person 1", rows.filter { "Person 1" in it.name.orEmpty() })
        waitForIdle()
        row("Person 1,").assertIsDisplayed()
        // Emptied while it is scrolled: the next search doesn't begin there
        state = aSearchedState("person", rows)
        waitForIdle()
        list.performScrollToIndex(31)
        state = aCallsTabState(content = aRowsContent(rows), search = CallsSearch().apply { open() })
        waitForIdle()
        state = aSearchedState("p", rows)
        waitForIdle()
        row("Person 0,").assertIsDisplayed()
    }

    @Test
    fun `a tap in a search as people come over the calls calls nobody, and one call at a time`() = runAndroidComposeUiTest<ComponentActivity> {
        val rung = mutableListOf<String>()
        val olena = listOf(aCallRowState(1, "Olena"))
        var state by mutableStateOf(aSearchedState("ole", olena, FakeContactsAnswer("ole", "@olena", called = rung)))
        setTab(FakeCallsContacts()) { state }
        waitForIdle()
        state = aSearchedState("ole", olena, FakeContactsAnswer("ole", "@olena", "@olenka", called = rung))
        waitForIdle()
        onNodeWithText("contact @olenka").performClick()
        row("Olena").performClick()
        assertThat(rung).isEmpty()
        assertThat(called).isEmpty()
        ShadowSystemClock.advanceBy(Duration.ofMillis(MOVED_ROWS_MILLIS))
        onNodeWithText("contact @olena").performClick()
        row("Olena").performClick()
        assertThat(rung).containsExactly("@olena")
        assertThat(called).isEmpty()
    }

    @Test
    fun `while calls of a search are being chosen a contact beside them isn't called`() = runAndroidComposeUiTest<ComponentActivity> {
        val rung = mutableListOf<String>()
        val olena = listOf(aCallRowState(1, "Olena"))
        val contacts = FakeContactsAnswer("ole", "@olena", called = rung)
        var state by mutableStateOf(aSearchedState("ole", olena, contacts, selected = olena))
        setTab(FakeCallsContacts()) { state }
        onNodeWithText("contact @olena").performClick()
        assertThat(rung).isEmpty()
        state = aSearchedState("ole", olena, contacts)
        waitForIdle()
        onNodeWithText("contact @olena").performClick()
        assertThat(rung).containsExactly("@olena")
    }

    @Test
    fun `more of what was found is asked for at the end of it`() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = List(50) { aCallRowState(it, "Person $it,") }
        val found = aSearchedState("person", rows, FakeContactsAnswer("person", "@person"))
        val results = (found.answer as CallsAnswer.Results).results.copy(hasMore = true)
        val state = found.copy(answer = CallsAnswer.Results(results), eventSink = events)
        setTab(FakeCallsContacts()) { state }
        onNodeWithTag(TestTags.spiralCallsResults.value).performScrollToIndex(38)
        waitForIdle()
        events.assertEmpty()
        onNodeWithTag(TestTags.spiralCallsResults.value).performTouchInput { swipeUp() }
        waitForIdle()
        row("Person 49,").assertExists()
        events.assertSingle(CallsTabEvent.LoadMore)
    }

    @Test
    fun `a short pull that only brings the chips back asks for no older calls`() = runAndroidComposeUiTest<ComponentActivity> {
        var asked = 0
        val rows = List(60) { aCallRowState(it, "Person $it") }
        val state = aCallsTabState(content = aRowsContent(rows, hasMore = true), eventSink = { if (it == CallsTabEvent.LoadMore) asked++ })
        setTab(FakeCallsContacts()) { state }
        val list = onNodeWithTag(TestTags.spiralCallsList.value)
        repeat(8) { list.performTouchInput { swipeUp() } }
        waitForIdle()
        val before = asked
        assertThat(before).isAtLeast(1)
        list.performTouchInput {
            down(center)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 20.dp.toPx()))
            repeat(5) { moveBy(Offset.Zero, delayMillis = 50) }
            up()
        }
        waitForIdle()
        assertThat(asked).isEqualTo(before)
    }

    @Test
    fun `a call that comes while the list is at its top is seen, and one that comes while it isn't moves nothing`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val rows = Array(60) { aCallRowState(it, "Person $it") }
            var state by mutableStateOf(aState(*rows))
            setTab { state }
            waitForIdle()
            val first = aCallRowState(100, "Taras")
            state = aState(first, *rows)
            waitForIdle()
            row("Taras").assertIsDisplayed()
            assertThat(row("Taras").getBoundsInRoot().top).isEqualTo(onNodeWithTag(TestTags.spiralCallsList.value).getBoundsInRoot().top)
            onNodeWithTag(TestTags.spiralCallsList.value).performScrollToIndex(30)
            val before = row("Person 31,").getBoundsInRoot()
            state = aState(aCallRowState(101, "Iryna"), first, *rows)
            waitForIdle()
            assertThat(row("Person 31,").getBoundsInRoot()).isEqualTo(before)
        }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a placeholder has a row's height`() = placeholderHeight()

    @Test
    @Config(qualifiers = "w360dp-h1600dp", fontScale = 2f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a placeholder has a row's height at 200 percent text`() = placeholderHeight()

    private fun placeholderHeight() = runAndroidComposeUiTest<ComponentActivity> {
        val rows = listOf(aCallRowState(1, "Olena"), aCallRowState(2, "Iryna"))
        val state = aCallsTabState(content = aRowsContent(rows, hasMore = true))
        setTab { state }
        val height = row("Olena").getBoundsInRoot().let { (it.bottom - it.top).value }
        val list = onNodeWithTag(TestTags.spiralCallsList.value).getBoundsInRoot()
        val loading = onNodeWithText(string(SpiralStrings.screen_calls_loading_older)).getBoundsInRoot()
        // Two rows and three placeholders above it, and 12 dp of its own
        assertThat((loading.top - list.top).value).isWithin(4f).of(height * 5 + 12)
    }
}
