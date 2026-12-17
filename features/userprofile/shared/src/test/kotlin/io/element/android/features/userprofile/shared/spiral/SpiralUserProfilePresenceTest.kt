/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.shared.spiral

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.userprofile.api.spiral.EraseMemoryState
import io.element.android.features.userprofile.api.spiral.SpiralAgentProfile
import io.element.android.features.userprofile.api.spiral.SpiralProfileState
import io.element.android.features.userprofile.shared.aUserProfileState
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralrules.presence.Presence
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.Instant

/** W10 § 7.3, § 7.5 (iOS `UserProfileScreen`): the line under a profile's name; an agent's role comes first. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "h1024dp")
class SpiralUserProfilePresenceTest : RobolectricTest() {
    private val bob = UserId("@bob:spiral.md")
    private val assistant = UserId("@assistant-ann:spiral.md")

    private fun presence(
        state: Presence.State,
        currentlyActive: Boolean,
        lastActiveAgoMillis: Long?,
        isAgent: Boolean = false,
        isAgentPaused: Boolean = false,
    ) =
        Presence(
            state,
            lastActiveAgoMillis,
            currentlyActive,
            lastSeenBucket = null,
            receivedAt = Instant.now(),
            isAgent = isAgent,
            isAgentPaused = isAgentPaused
        )

    private fun aPerson(presence: Presence?) = aSpiralProfileState(profile = aUserProfileState(userId = bob), presence = presence)

    private fun anAssistant(presence: Presence?) = aSpiralProfileState(
        profile = aUserProfileState(userId = assistant).copy(offersBlock = false),
        agent = SpiralAgentProfile(isAssistant = true, isReadingOwnership = false, isOwn = true, offersVerify = false),
        memory = EraseMemoryState.Hidden,
        presence = presence,
    )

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

    @Test
    fun `a person's profile says they are online`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aPerson(presence(Presence.State.Online, currentlyActive = true, lastActiveAgoMillis = 1_000)))
        onNodeWithText("online").assertIsDisplayed()
    }

    @Test
    fun `a person's profile says when they were last seen`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aPerson(presence(Presence.State.Offline, currentlyActive = false, lastActiveAgoMillis = 30_000)))
        onNodeWithText("last seen just now").assertIsDisplayed()
    }

    @Test
    fun `nothing is said while the presence isn't known`() = runAndroidComposeUiTest<ComponentActivity> {
        show(aPerson(null))
        onAllNodes(hasText("online")).assertCountEquals(0)
        onAllNodes(hasText("last seen", substring = true)).assertCountEquals(0)
        // The blank line holding its place says nothing either
        onAllNodes(hasText(" "), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `nothing below a person's name moves when their presence comes`() = runAndroidComposeUiTest<ComponentActivity> {
        var shown by mutableStateOf<Presence?>(null)
        setContent {
            SpiralUserProfileView(
                state = aPerson(shown),
                onShareUser = {},
                onOpenDm = {},
                onStartCall = { _, _ -> },
                goBack = {},
                openAvatarPreview = { _, _ -> },
                onVerifyClick = {},
            )
        }
        val before = textTops(leftOut = "online")
        shown = presence(Presence.State.Online, currentlyActive = true, lastActiveAgoMillis = 1_000)
        onNodeWithText("online").assertIsDisplayed()
        assertThat(textTops(leftOut = "online")).isEqualTo(before)
    }

    /** Where each line of text starts, by its text, the [left out] one aside. */
    private fun AndroidComposeUiTest<ComponentActivity>.textTops(leftOut: String): Map<String, Float> {
        waitForIdle()
        return onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.Text].joinToString() to it.boundsInRoot.top }
            .filter { (text, _) -> text != leftOut }
            .toMap()
    }

    @Test
    fun `nothing below an agent's role moves when its answer leaves nothing to say`() = runAndroidComposeUiTest<ComponentActivity> {
        var shown by mutableStateOf<Presence?>(null)
        setContent {
            SpiralUserProfileView(
                state = anAssistant(shown),
                onShareUser = {},
                onOpenDm = {},
                onStartCall = { _, _ -> },
                goBack = {},
                openAvatarPreview = { _, _ -> },
                onVerifyClick = {},
            )
        }
        val before = textTops(leftOut = "")
        shown = presence(Presence.State.Offline, currentlyActive = false, lastActiveAgoMillis = 13 * 60_000L, isAgent = true)
        waitForIdle()
        assertThat(textTops(leftOut = "")).isEqualTo(before)
    }

    @Test
    fun `an agent's profile gives its role, then online`() = runAndroidComposeUiTest<ComponentActivity> {
        show(anAssistant(presence(Presence.State.Online, currentlyActive = true, lastActiveAgoMillis = 1_000, isAgent = true)))
        onNodeWithText("Assistant").assertIsDisplayed()
        onNodeWithText("online").assertIsDisplayed()
    }

    @Test
    fun `the owner's paused agent reads Paused`() = runAndroidComposeUiTest<ComponentActivity> {
        show(anAssistant(presence(Presence.State.Online, currentlyActive = true, lastActiveAgoMillis = 1_000, isAgent = true, isAgentPaused = true)))
        onNodeWithText("Paused").assertIsDisplayed()
        onAllNodes(hasText("online")).assertCountEquals(0)
    }

    @Test
    fun `an agent that isn't online has its role only, no last seen`() = runAndroidComposeUiTest<ComponentActivity> {
        show(anAssistant(presence(Presence.State.Offline, currentlyActive = false, lastActiveAgoMillis = 13 * 60_000L, isAgent = true)))
        onNodeWithText("Assistant").assertIsDisplayed()
        onAllNodes(hasText("last seen", substring = true)).assertCountEquals(0)
    }
}
