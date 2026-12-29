/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.shared.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.startchat.api.AgentChatNotGivenBackException
import io.element.android.features.userprofile.api.UserProfileEvent
import io.element.android.features.userprofile.api.UserProfileVerificationState
import io.element.android.features.userprofile.api.spiral.EraseMemoryState
import io.element.android.features.userprofile.api.spiral.SpiralAgentProfile
import io.element.android.features.userprofile.api.spiral.SpiralProfileEvent
import io.element.android.features.userprofile.api.spiral.SpiralProfileState
import io.element.android.features.userprofile.shared.R
import io.element.android.features.userprofile.shared.aUserProfileState
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.giveLeftDisplayCutout
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** W10 § 7.4 on the page: what each kind of profile offers. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "h1024dp")
class SpiralUserProfileViewTest : RobolectricTest() {
    private val assistant = UserId("@assistant-ann:spiral.md")

    private fun AndroidComposeUiTest<ComponentActivity>.show(state: SpiralProfileState) = setContent {
        SpiralUserProfileView(
            state = state,
            onShareUser = {},
            onOpenDm = {},
            onStartCall = { _, _ -> },
            goBack = {},
            openAvatarPreview = { _, _ -> },
            onVerifyClick = {},
        )
    }

    private fun AndroidComposeUiTest<ComponentActivity>.text(res: Int) = activity!!.getString(res)

    @Test
    fun `the own assistant offers no Verify, no Block and no erase, and says what it is`() = runAndroidComposeUiTest<ComponentActivity> {
        show(
            aSpiralProfileState(
                profile = aUserProfileState(userId = assistant, verificationState = UserProfileVerificationState.UNVERIFIED).copy(offersBlock = false),
                agent = SpiralAgentProfile(isAssistant = true, isReadingOwnership = false, isOwn = true),
                memory = EraseMemoryState.Hidden,
            )
        )
        onNodeWithText(text(SpiralStrings.screen_profile_agent_kind_assistant)).assertIsDisplayed()
        onNodeWithText(text(CommonStrings.common_verify_user)).assertDoesNotExist()
        onNodeWithText(text(R.string.screen_dm_details_block_user)).assertDoesNotExist()
        onNodeWithText(text(SpiralStrings.screen_room_member_details_erase_assistant_memory)).assertDoesNotExist()
    }

    @Test
    fun `nobody's assistant offers Verify - someone else's, one of unknown owner`() = runAndroidComposeUiTest<ComponentActivity> {
        val someoneElses = aSpiralProfileState(
            profile = aUserProfileState(userId = assistant, verificationState = UserProfileVerificationState.UNVERIFIED).copy(offersBlock = true),
            agent = SpiralAgentProfile(isAssistant = true, isReadingOwnership = false, isOwn = false),
            memory = EraseMemoryState.Offered,
        )
        val state = mutableStateOf(someoneElses)
        setContent {
            SpiralUserProfileView(
                state = state.value,
                onShareUser = {},
                onOpenDm = {},
                onStartCall = { _, _ -> },
                goBack = {},
                openAvatarPreview = { _, _ -> },
                onVerifyClick = {},
            )
        }
        onNodeWithText(text(SpiralStrings.screen_room_member_details_erase_assistant_memory)).assertIsDisplayed()
        onNodeWithText(text(CommonStrings.common_verify_user)).assertDoesNotExist()

        state.value = someoneElses.copy(profile = someoneElses.profile.copy(offersBlock = false), memory = EraseMemoryState.Hidden)
        waitForIdle()
        onNodeWithText(text(SpiralStrings.screen_room_member_details_erase_assistant_memory)).assertDoesNotExist()
        onNodeWithText(text(CommonStrings.common_verify_user)).assertDoesNotExist()
    }

    /** Verified while it was still offered: withdrawing is the only way out once its identity changes. */
    @Test
    fun `an agent verified before keeps its badge, and a changed identity its warning and Withdraw verification`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val events = EventsRecorder<UserProfileEvent>()
            fun verified(verificationState: UserProfileVerificationState) = aSpiralProfileState(
                profile = aUserProfileState(userId = assistant, userName = "Ann's assistant", verificationState = verificationState, eventSink = events)
                    .copy(offersBlock = false),
                agent = SpiralAgentProfile(isAssistant = true, isReadingOwnership = false, isOwn = true),
                memory = EraseMemoryState.Hidden,
            )
            val state = mutableStateOf(verified(UserProfileVerificationState.VERIFIED))
            setContent {
                SpiralUserProfileView(
                    state = state.value,
                    onShareUser = {},
                    onOpenDm = {},
                    onStartCall = { _, _ -> },
                    goBack = {},
                    openAvatarPreview = { _, _ -> },
                    onVerifyClick = {},
                )
            }
            onNodeWithText(text(CommonStrings.common_verified)).assertIsDisplayed()

            state.value = verified(UserProfileVerificationState.VERIFICATION_VIOLATION)
            waitForIdle()
            onNodeWithText(activity!!.getString(CommonStrings.crypto_identity_change_profile_pin_violation, "Ann's assistant")).assertIsDisplayed()
            clickOn(CommonStrings.crypto_identity_change_withdraw_verification_action)
            events.assertList(listOf(UserProfileEvent.WithdrawVerification))
        }

    @Test
    fun `the own assistant's chat not given back says why, and offers Retry only where it can help`() = runAndroidComposeUiTest<ComponentActivity> {
        val cases = listOf(
            AgentChatNotGivenBackException(SpiralStrings.screen_feed_author_chat_agent_paused, canRetry = false) to false,
            AgentChatNotGivenBackException(SpiralStrings.screen_feed_author_chat_rate_limited, canRetry = false) to false,
            AgentChatNotGivenBackException(SpiralStrings.screen_feed_author_chat_failed, canRetry = true) to true,
        )
        val state = mutableStateOf(ownAssistantFailing(cases.first().first))
        setContent {
            SpiralUserProfileView(
                state = state.value,
                onShareUser = {},
                onOpenDm = {},
                onStartCall = { _, _ -> },
                goBack = {},
                openAvatarPreview = { _, _ -> },
                onVerifyClick = {},
            )
        }
        for ((error, offersRetry) in cases) {
            state.value = ownAssistantFailing(error)
            waitForIdle()
            onNodeWithText(text(error.messageResId)).assertIsDisplayed()
            onNodeWithText(text(CommonStrings.action_retry)).run { if (offersRetry) assertIsDisplayed() else assertDoesNotExist() }
        }
    }

    private fun ownAssistantFailing(error: Throwable) = aSpiralProfileState(
        profile = aUserProfileState(userId = assistant).copy(offersBlock = false, startDmActionState = AsyncAction.Failure(error)),
        agent = SpiralAgentProfile(isAssistant = true, isReadingOwnership = false, isOwn = true),
        memory = EraseMemoryState.Hidden,
    )

    @Test
    fun `a person offers Verify, erase and Block, and erase asks first`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralProfileEvent>()
        show(aSpiralProfileState(profile = aUserProfileState(verificationState = UserProfileVerificationState.UNVERIFIED), eventSink = events))
        onNodeWithText(text(CommonStrings.common_verify_user)).assertIsDisplayed()
        onNodeWithText(text(R.string.screen_dm_details_block_user)).assertIsDisplayed()
        clickOn(SpiralStrings.screen_room_member_details_erase_assistant_memory)
        events.assertList(listOf(SpiralProfileEvent.Shown, SpiralProfileEvent.EraseMemory))
    }

    @Test
    fun `the own profile has neither Block nor erase`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aSpiralProfileState(profile = aUserProfileState(isCurrentUser = true), memory = EraseMemoryState.Hidden))
        onNodeWithText(text(R.string.screen_dm_details_block_user)).assertDoesNotExist()
        onNodeWithText(text(SpiralStrings.screen_room_member_details_erase_assistant_memory)).assertDoesNotExist()
    }

    @Test
    fun `while the profile is read the raw id is there to read`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aSpiralProfileState(profile = aUserProfileState(userId = assistant, userName = null), isLoading = true))
        onNodeWithText(assistant.value).assertIsDisplayed()
    }

    @Test
    fun `while the rows are read none of them is drawn, so none moves the others`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aSpiralProfileState(profile = aUserProfileState(verificationState = UserProfileVerificationState.UNVERIFIED), areRowsLoading = true))
        onNodeWithText(text(CommonStrings.common_verify_user)).assertDoesNotExist()
        onNodeWithText(text(R.string.screen_dm_details_block_user)).assertDoesNotExist()
        onNodeWithText(text(SpiralStrings.screen_room_member_details_erase_assistant_memory)).assertDoesNotExist()
    }

    @Test
    fun `the ID line says it is the username and that a tap copies it`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<UserProfileEvent>()
        val id = UserId("@daniel:domain.com")
        show(aSpiralProfileState(profile = aUserProfileState(userId = id, eventSink = events)))
        val line = onNode(hasText(id.value) and hasClickAction())
            .assertContentDescriptionEquals("${text(CommonStrings.common_username)}, ${id.value}")
        assertThat(line.fetchSemanticsNode().config[SemanticsActions.OnClick].label).isEqualTo(text(CommonStrings.action_copy))
        line.performSemanticsAction(SemanticsActions.OnClick)
        events.assertList(listOf(UserProfileEvent.CopyToClipboard(id.value)))
    }

    // A guard (hardening 6b): in landscape on a phone with a camera hole, the page's back button and rows keep clear of it because
    // Material's default insets of a Scaffold and a top bar include the display cutout. A change of those defaults goes red here
    @Test
    fun `in landscape the page keeps clear of the camera hole on its side`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aSpiralProfileState())
        val cutout = (40 * density.density).toInt()
        giveLeftDisplayCutout(cutout)
        assertThat(onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot.left).isAtLeast(cutout.toFloat())
        assertThat(onNode(hasScrollAction()).fetchSemanticsNode().boundsInRoot.left).isAtLeast(cutout.toFloat())
    }
}
