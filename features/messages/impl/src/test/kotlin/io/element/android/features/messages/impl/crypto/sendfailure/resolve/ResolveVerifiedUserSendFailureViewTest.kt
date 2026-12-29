/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.crypto.sendfailure.resolve

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.messages.impl.R
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test

class ResolveVerifiedUserSendFailureViewTest : RobolectricTest() {
    @Test
    fun `clicking on resolve and resend emit the expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<ResolveVerifiedUserSendFailureEvent>()
        setResolveVerifiedUserSendFailureView(
            state = aResolveVerifiedUserSendFailureState(
                verifiedUserSendFailure = aChangedIdentitySendFailure(),
                eventSink = eventsRecorder,
            ),
        )

        clickOn(res = R.string.screen_resolve_send_failure_changed_identity_primary_button_title)
        eventsRecorder.assertSingle(ResolveVerifiedUserSendFailureEvent.ResolveAndResend)
    }

    @Test
    fun `clicking on retry emit the expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<ResolveVerifiedUserSendFailureEvent>()
        setResolveVerifiedUserSendFailureView(
            state = aResolveVerifiedUserSendFailureState(
                verifiedUserSendFailure = aChangedIdentitySendFailure(),
                eventSink = eventsRecorder,
            ),
        )

        clickOn(res = CommonStrings.action_retry)
        eventsRecorder.assertSingle(ResolveVerifiedUserSendFailureEvent.Retry)
    }

    // AGENT-PLATFORM (1.0.5): Spiral's Discard, and the failure it says, for a refused edit, removal or reaction
    @Test
    fun `clicking on discard emit the expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<ResolveVerifiedUserSendFailureEvent>()
        setResolveVerifiedUserSendFailureView(
            state = aResolveVerifiedUserSendFailureState(
                verifiedUserSendFailure = aChangedIdentitySendFailure(),
                eventSink = eventsRecorder,
                canDiscard = true,
            ),
        )

        clickOn(res = CommonStrings.action_discard)
        eventsRecorder.assertSingle(ResolveVerifiedUserSendFailureEvent.Discard)
    }

    @Test
    fun `clicking ok on a failure's dialog emit the expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<ResolveVerifiedUserSendFailureEvent>()
        setResolveVerifiedUserSendFailureView(
            state = aResolveVerifiedUserSendFailureState(
                verifiedUserSendFailure = aChangedIdentitySendFailure(),
                eventSink = eventsRecorder,
                canDiscard = true,
                discardAction = AsyncAction.Failure(IllegalStateException("Discard failed")),
            ),
        )

        clickOn(res = CommonStrings.action_ok)
        eventsRecorder.assertSingle(ResolveVerifiedUserSendFailureEvent.ClearFailure)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setResolveVerifiedUserSendFailureView(
        state: ResolveVerifiedUserSendFailureState,
    ) {
        setSafeContent {
            ResolveVerifiedUserSendFailureView(state = state)
        }
    }
}
