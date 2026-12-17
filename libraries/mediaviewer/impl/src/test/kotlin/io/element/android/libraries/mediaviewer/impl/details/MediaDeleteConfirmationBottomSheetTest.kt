/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.mediaviewer.impl.details

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo // AGENT-PLATFORM
import androidx.compose.ui.test.performTextInput // AGENT-PLATFORM
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.spiral.strings.SpiralStrings // AGENT-PLATFORM
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.EnsureNeverCalledWithParam
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.ensureCalledOnceWithParam
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.Config // AGENT-PLATFORM

class MediaDeleteConfirmationBottomSheetTest : RobolectricTest() {
    @Test
    fun `clicking on Cancel invokes expected callback`() = runAndroidComposeUiTest {
        val state = aMediaBottomSheetStateDeleteConfirmation()
        ensureCalledOnce { callback ->
            setMediaDeleteConfirmationBottomSheet(
                state = state,
                onDismiss = callback,
            )
            clickOn(CommonStrings.action_cancel)
        }
    }

    @Test
    fun `clicking on Remove invokes expected callback`() = runAndroidComposeUiTest {
        val state = aMediaBottomSheetStateDeleteConfirmation()
        ensureCalledOnceWithParam(state.eventId) { callback ->
            setMediaDeleteConfirmationBottomSheet(
                state = state,
                onDelete = callback,
            )
            onNodeWithText(activity!!.getString(CommonStrings.action_remove)).assertExists()
            clickOn(CommonStrings.action_remove)
        }
    }

    // AGENT-PLATFORM: Spiral's viewer asks for a reason, as iOS does (A16 plan § 3.1)
    @Test
    @Config(qualifiers = "h1024dp")
    fun `where a reason is asked, Remove sends what was typed`() = runAndroidComposeUiTest {
        val state = aMediaBottomSheetStateDeleteConfirmation()
        val sent = mutableListOf<Pair<EventId, String?>>()
        setSafeContent {
            MediaDeleteConfirmationBottomSheet(
                state = state,
                onDelete = EnsureNeverCalledWithParam(),
                onDismiss = EnsureNeverCalled(),
                onDeleteWithReason = { eventId, reason -> sent += eventId to reason },
            )
        }
        val resources = requireNotNull(activity).resources
        onNodeWithText(resources.getString(SpiralStrings.spiral_screen_room_confirm_removal_reason_label)).performTextInput("Wrong chat")
        onNodeWithText(resources.getString(CommonStrings.action_remove)).performScrollTo()
        clickOn(CommonStrings.action_remove)
        assertThat(sent).containsExactly(state.eventId to "Wrong chat")
    }

    // AGENT-PLATFORM
    @Test
    fun `upstream's sheet asks for no reason`() = runAndroidComposeUiTest {
        setMediaDeleteConfirmationBottomSheet(state = aMediaBottomSheetStateDeleteConfirmation())
        onNodeWithText(requireNotNull(activity).resources.getString(SpiralStrings.spiral_screen_room_confirm_removal_reason_label)).assertDoesNotExist()
    }
}

private fun AndroidComposeUiTest<ComponentActivity>.setMediaDeleteConfirmationBottomSheet(
    state: MediaBottomSheetState.DeleteConfirmation,
    onDelete: (EventId) -> Unit = EnsureNeverCalledWithParam(),
    onDismiss: () -> Unit = EnsureNeverCalled(),
) {
    setSafeContent {
        MediaDeleteConfirmationBottomSheet(
            state = state,
            onDelete = onDelete,
            onDismiss = onDismiss,
        )
    }
}
