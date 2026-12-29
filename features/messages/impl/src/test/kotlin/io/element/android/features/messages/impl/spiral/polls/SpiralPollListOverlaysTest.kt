/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)

package io.element.android.features.messages.impl.spiral.polls

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.spiral.drafts.SpiralRefusalPrompts
import io.element.android.features.poll.api.actions.EndPollAction
import io.element.android.features.poll.api.actions.SendPollResponseAction
import io.element.android.features.spiralpost.impl.publish.DefaultSpiralDirectSendRefusals
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralDirectSendException
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoom
import io.element.android.libraries.matrix.test.spiral.FakeSpiralRoomEvents
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test

/**
 * A vote from the polls list that a verified user's devices refused (1.0.5, iOS «The polls history … opens it over the list»): the room's
 * resolve sheet on the list, answered there; and only a screen in front takes the question, so the list never waits on a sheet nobody sees.
 */
class SpiralPollListOverlaysTest : RobolectricTest() {
    private val scope = TestScope(UnconfinedTestDispatcher())
    private val poll = EventId("\$poll")
    private val votes = mutableListOf<List<String>>()

    // The devices whose trust «send anyway» set aside, in order
    private val ignoredDevices = mutableListOf<Map<UserId, List<DeviceId>>>()

    // Each vote's answer in turn; once used up, sent
    private val answers = ArrayDeque<Result<Unit>>()
    private val prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock(1_000))
    private val snackbars = SnackbarDispatcher()
    private val room = FakeJoinedRoom(
        baseRoom = FakeBaseRoom(
            roomCoroutineScope = scope.backgroundScope,
            userDisplayNameResult = { Result.success("Bob") },
            spiral = FakeSpiralRoom(
                events = FakeSpiralRoomEvents(
                    ignoreDeviceTrustResult = {
                        ignoredDevices += it
                        Result.success(Unit)
                    },
                ),
            ),
        ),
        roomCoroutineScope = scope.backgroundScope,
    )
    private val sends = DefaultSpiralPollSends(
        room = room,
        byRoom = SpiralPollSendsByRoom(),
        sheet = prompts,
        refusals = DefaultSpiralDirectSendRefusals(),
        sendPollResponseAction = object : SendPollResponseAction {
            override suspend fun execute(timeline: Timeline, pollStartId: EventId, answerIds: List<String>): Result<Unit> {
                votes += answerIds
                return answers.removeFirstOrNull() ?: Result.success(Unit)
            }
        },
        endPollAction = object : EndPollAction {
            override suspend fun execute(timeline: Timeline, pollStartId: EventId) = Result.success(Unit)
        },
        snackbarDispatcher = snackbars,
    )
    private val list = DefaultSpiralPollListOverlays(prompts)
    private val refusal = SpiralDirectSendException.InsecureDevices(mapOf(UserId("@bob:server.org") to listOf(DeviceId("BOBPHONE"))))
    private val toast get() = (snackbars.snackbarMessage as StateFlow<SnackbarMessage?>).value

    @Test
    fun `a vote from the list refused for a verified user's devices asks there, and send anyway sends it`() = runAndroidComposeUiTest {
        answers += Result.failure(refusal)
        setSafeContent { list.Show() }
        scope.backgroundScope.launch { sends.vote(poll, listOf("a")) }
        settle()

        onNodeWithText(unsignedTitle()).assertIsDisplayed()
        onNodeWithText(activity!!.getString(R.string.screen_resolve_send_failure_unsigned_device_primary_button_title)).performClick()
        settle()
        assertThat(votes).hasSize(2)
        assertThat(ignoredDevices).containsExactly(refusal.devices)
        assertThat(sends.pending.value[poll]?.isSent).isTrue()
        assertThat(toast).isNull()
    }

    @Test
    fun `not now on the list takes the choice back and says nothing`() = runAndroidComposeUiTest {
        answers += Result.failure(refusal)
        setSafeContent { list.Show() }
        scope.backgroundScope.launch { sends.vote(poll, listOf("a")) }
        settle()

        onNodeWithText(activity!!.getString(CommonStrings.action_cancel_for_now)).performClick()
        settle()
        assertThat(votes).hasSize(1)
        assertThat(sends.pending.value[poll]).isNull()
        assertThat(toast).isNull()
    }

    @Test
    fun `a screen of the room under another doesn't take the question, so with none in front the vote goes back with the toast`() =
        runAndroidComposeUiTest {
            answers += Result.failure(refusal)
            // The room's screen under Room info › Polls, still composed: not started
            val under = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.CREATED }
            }
            setSafeContent { CompositionLocalProvider(LocalLifecycleOwner provides under) { list.Show() } }
            scope.backgroundScope.launch { sends.vote(poll, listOf("a")) }
            settle()
            // Not drawn there either: nobody sees it, and it would cover the screen once that came to the front
            onNodeWithText(unsignedTitle()).assertDoesNotExist()
            repeat((SpiralRefusalPrompts.APPEARANCE_DEADLINE_MILLIS / 1_000).toInt() + 1) { settle() }

            assertThat(sends.pending.value[poll]).isNull()
            assertThat(toast?.messageResId).isEqualTo(CommonStrings.error_unknown)
        }

    @Test
    fun `a screen of the room coming to the front while a question waits puts it up, and it is answered there`() = runAndroidComposeUiTest {
        answers += Result.failure(refusal)
        val screen = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.CREATED }
        }
        setSafeContent { CompositionLocalProvider(LocalLifecycleOwner provides screen) { list.Show() } }
        scope.backgroundScope.launch { sends.vote(poll, listOf("a")) }
        settle()
        onNodeWithText(unsignedTitle()).assertDoesNotExist()

        screen.lifecycle.currentState = Lifecycle.State.STARTED
        settle()
        onNodeWithText(unsignedTitle()).assertIsDisplayed()
        onNodeWithText(activity!!.getString(R.string.screen_resolve_send_failure_unsigned_device_primary_button_title)).performClick()
        settle()
        assertThat(votes).hasSize(2)
        assertThat(sends.pending.value[poll]?.isSent).isTrue()
    }

    private fun AndroidComposeUiTest<*>.unsignedTitle() = activity!!.getString(R.string.screen_resolve_send_failure_unsigned_device_title, "Bob")

    /** The room's work runs on the test's clock, the sheet on the screen's. */
    private fun ComposeUiTest.settle() {
        scope.testScheduler.advanceTimeBy(1_000)
        scope.testScheduler.runCurrent()
        waitForIdle()
    }
}
