/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.api.CallData
import io.element.android.features.call.test.FakeElementCallEntryPoint
import io.element.android.features.callstab.api.CallsContactsPart
import io.element.android.features.callstab.impl.list.FakeCallRedials
import io.element.android.features.callstab.impl.list.FakeDateTimeObserver
import io.element.android.features.callstab.impl.list.aClient
import io.element.android.features.callstab.impl.list.anUnlockedApp
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.features.networkmonitor.test.FakeNetworkMonitor
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallHistory
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallHistoryState
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallRecord
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallRow
import io.element.android.libraries.matrix.test.sync.FakeSyncService
import io.element.android.libraries.spiralconnection.SyncConnection
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class CallsHomeTabTest : RobolectricTest() {
    private val started = mutableListOf<CallData>()
    private var callsHere = emptySet<RoomId>()

    private fun aTab(history: SpiralCallHistory?, contactsPart: CallsContactsPart? = null) = CallsHomeTab(
        client = aClient(history = history),
        dateFormatter = FakeDateFormatter(),
        dateTimeObserver = FakeDateTimeObserver(),
        syncConnection = SyncConnection(FakeSyncService(SyncState.Running), FakeRoomListService(), FakeNetworkMonitor()),
        dispatchers = CoroutineDispatchers(io = Dispatchers.Main, computation = Dispatchers.Main, main = Dispatchers.Main),
        callEntryPoint = FakeElementCallEntryPoint(startCallResult = { started += it }),
        lockScreenService = anUnlockedApp(),
        redials = FakeCallRedials(),
        callsHere = { sessionId, roomId -> sessionId == A_SESSION_ID && roomId in callsHere },
        contactsParts = setOfNotNull(contactsPart),
    )

    @Test
    fun `without Rust's history there is no tab, and nothing is counted`() = runTest {
        val tab = aTab(history = null)
        assertThat(tab.isAvailable).isFalse()
        assertThat(tab.badgeCount.first()).isEqualTo(0)
        tab.onHomeBuilt(backgroundScope)
    }

    @Test
    fun `with it the tab is there, its badge is Rust's, and no list is asked for`() = runTest {
        val history = FakeSpiralCallHistory()
        val tab = aTab(history)
        assertThat(tab.tab).isEqualTo(HomeTab.Calls)
        assertThat(tab.isAvailable).isTrue()
        assertThat(tab.fab).isNull()
        history.unseenMissed.value = 3
        assertThat(tab.badgeCount.first()).isEqualTo(3)
        tab.onHomeBuilt(backgroundScope)
        assertThat(history.subscriptions).isEmpty()
    }

    @Test
    fun `what is typed and found is in nothing the system keeps of the app`() = runAndroidComposeUiTest<ComponentActivity> {
        val history = FakeSpiralCallHistory()
        val tab = aTab(history, FakeCallsContactsPart { listOf("@olena:server") })
        tab.onHomeBuilt(CoroutineScope(Dispatchers.Main + Job()))
        val scope = object : HomeTabScope {
            override val bottomBarPadding = PaddingValues()
            override val reselections = emptyFlow<Unit>()
            override fun open(route: HomeRoute) = Unit
        }
        val saved = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
        setContent { CompositionLocalProvider(LocalSaveableStateRegistry provides saved) { tab.Render(scope, Modifier) } }
        onNodeWithContentDescription(activity!!.getString(CommonStrings.action_search)).performClick()
        onNode(hasSetTextAction()).performTextInput("olena")
        waitForIdle()
        history.subscriptions.last().state.value =
            aSpiralCallHistoryState(aSpiralCallRow(aSpiralCallRecord(roomId = RoomId("!1:server")), name = "Olena Koval"), query = "olena")
        waitUntil { onAllNodes(hasContentDescription("Olena Koval", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        val words = runOnUiThread { saved.performSave() }.words()
        // The place in what was found is there, and only that
        assertThat(words).contains("results")
        assertThat(words.filter { it.contains("olena", ignoreCase = true) }).isEmpty()
    }

    /** Every key and value of a saved state, however deep. */
    private fun Any?.words(): List<String> = when (this) {
        null -> emptyList()
        is Map<*, *> -> entries.flatMap { it.key.words() + it.value.words() }
        is Iterable<*> -> flatMap { it.words() }
        is Array<*> -> toList().words()
        is State<*> -> value.words()
        else -> listOf(toString())
    }

    @Test
    fun `a tap calls back or opens the chat, as Rust says, and another tab takes the list off the screen`() = runAndroidComposeUiTest<ComponentActivity> {
        fun row(name: String, tap: SpiralCallTap) = aSpiralCallRow(
            // The chat opens at the newest of the row's calls
            aSpiralCallRecord(callId = "$$name", roomId = RoomId("!$name:server"), peerUserId = UserId("@$name:server")),
            aSpiralCallRecord(callId = "$$name-before", roomId = RoomId("!$name:server"), peerUserId = UserId("@$name:server")),
            tap = tap,
        )
        val history = FakeSpiralCallHistory(
            initialState = {
                aSpiralCallHistoryState(row("video", SpiralCallTap.CallBack(SpiralCall.Kind.Video)), row("chat", SpiralCallTap.OpenChat))
            },
        )
        val tab = aTab(history)
        tab.onHomeBuilt(CoroutineScope(Dispatchers.Main + Job()))
        val opened = mutableListOf<HomeRoute>()
        val scope = object : HomeTabScope {
            override val bottomBarPadding = PaddingValues()
            override val reselections = emptyFlow<Unit>()
            override fun open(route: HomeRoute) {
                opened += route
            }
        }
        var isSelected by mutableStateOf(true)
        setContent { if (isSelected) tab.Render(scope, Modifier) }
        val chat = hasContentDescription("@chat:server", substring = true)
        waitUntil { onAllNodes(chat).fetchSemanticsNodes().isNotEmpty() }
        onNode(hasContentDescription("@video:server", substring = true)).performClick()
        assertThat(started).containsExactly(CallData(A_SESSION_ID, RoomId("!video:server"), isAudioCall = false))
        assertThat(opened).isEmpty()
        onNode(chat).performClick()
        assertThat(started).hasSize(1)
        assertThat(opened).containsExactly(HomeRoute.Chat(RoomId("!chat:server"), EventId("\$chat")))
        isSelected = false
        waitForIdle()
        assertThat(history.calls).containsExactly("0 on", "0 off").inOrder()
    }

    @Test
    fun `a tap on a call that goes on opens it when this phone is in it, held too, and its chat when it isn't`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val history = FakeSpiralCallHistory(
                initialState = {
                    aSpiralCallHistoryState(
                        *listOf("active", "held", "elsewhere").map { name ->
                            aSpiralCallRow(
                                aSpiralCallRecord(
                                    callId = "$$name",
                                    roomId = RoomId("!$name:server"),
                                    peerUserId = UserId("@$name:server"),
                                    call = aCall(aRunningCall()),
                                ),
                                tap = SpiralCallTap.OpenChat,
                            )
                        }.toTypedArray()
                    )
                },
            )
            callsHere = setOf(RoomId("!active:server"), RoomId("!held:server"))
            val tab = aTab(history)
            tab.onHomeBuilt(CoroutineScope(Dispatchers.Main + Job()))
            val opened = mutableListOf<HomeRoute>()
            val scope = object : HomeTabScope {
                override val bottomBarPadding = PaddingValues()
                override val reselections = emptyFlow<Unit>()
                override fun open(route: HomeRoute) {
                    opened += route
                }
            }
            setContent { tab.Render(scope, Modifier) }
            fun row(name: String) = hasContentDescription("@$name:server", substring = true)
            waitUntil { onAllNodes(row("elsewhere")).fetchSemanticsNodes().isNotEmpty() }
            onNode(row("active")).performClick()
            onNode(row("held")).performClick()
            // A start in the call's own chat, which opens or swaps to it and asks nothing (EndedByStartTest)
            assertThat(started.map { it.roomId.value }).containsExactly("!active:server", "!held:server").inOrder()
            assertThat(opened).isEmpty()
            onNode(row("elsewhere")).performClick()
            assertThat(started).hasSize(2)
            assertThat(opened).containsExactly(HomeRoute.Chat(RoomId("!elsewhere:server"), EventId("\$elsewhere")))
        }
}
