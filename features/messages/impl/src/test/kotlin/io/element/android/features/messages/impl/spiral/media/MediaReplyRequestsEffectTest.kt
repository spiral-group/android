/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_THREAD_ID
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test

class MediaReplyRequestsEffectTest : RobolectricTest() {
    @Test
    fun `the chat's screen takes its request once, and leaves a thread's`() = runAndroidComposeUiTest {
        val requests = MediaReplyRequests()
        val replies = mutableListOf<EventId>()
        setSafeContent {
            MediaReplyRequestsEffect(requests, accepts = { it.isForMainTimeline() }) { replies += it }
        }
        val forThread = MediaReplyRequest(AN_EVENT_ID, Timeline.Mode.Thread(A_THREAD_ID))
        requests.ask(forThread)
        waitForIdle()
        assertThat(replies).isEmpty()
        assertThat(requests.requests.value).isEqualTo(forThread)

        requests.ask(MediaReplyRequest(AN_EVENT_ID, Timeline.Mode.Live))
        waitForIdle()
        assertThat(replies).containsExactly(AN_EVENT_ID)
        assertThat(requests.requests.value).isNull()
    }

    @Test
    fun `a screen drawn only after the request still takes it`() = runAndroidComposeUiTest {
        val requests = MediaReplyRequests()
        val replies = mutableListOf<EventId>()
        var drawn by mutableStateOf(false)
        // The viewer was pushed over the thread (TalkBack): the thread's screen isn't drawn when Reply is asked
        requests.ask(MediaReplyRequest(AN_EVENT_ID, Timeline.Mode.Thread(A_THREAD_ID)))
        setSafeContent {
            if (drawn) MediaReplyRequestsEffect(requests, accepts = { it.isForThread(A_THREAD_ID) }) { replies += it }
        }
        waitForIdle()
        assertThat(replies).isEmpty()
        drawn = true
        waitForIdle()
        assertThat(replies).containsExactly(AN_EVENT_ID)
    }
}
