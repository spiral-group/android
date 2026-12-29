/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Invite to Spiral for an account without a limit (1.0.1, look B): one number, no empty seats, the way to everybody. */
@Config(qualifiers = "w411dp-h2400dp")
class UnlimitedInviteViewTest : RobolectricTest() {
    private var state: SpiralInviteState by mutableStateOf(anUnlimitedInviteState(total = 0))

    @Test
    fun `one number in both places, the link's own seats in none, and no free or taken seat`() = show(anUnlimitedInviteState(total = 128, used = 131)) {
        onNodeWithTag(INVITE_EVERYONE_TAG).assertTextEquals("Everyone you invited", "128")
        onNodeWithText("Invited 128 people").assertExists()
        onNodeWithText("One link for any number of people. Tap a person to open their profile.").assertExists()
        onNode(hasText("131", substring = true)).assertDoesNotExist()
        onNodeWithText("Taken").assertDoesNotExist()
        assertThat(onAllNodesWithTag(INVITE_SEAT_DISC_TAG, useUnmergedTree = true).fetchSemanticsNodes()).hasSize(10)
    }

    @Test
    fun `the way to everybody is a button that opens them`() {
        var opened = 0
        show(anUnlimitedInviteState(total = 1), onEveryoneClick = { opened++ }) {
            onNodeWithText("Invited 1 person").assertExists()
            onNodeWithTag(INVITE_EVERYONE_TAG)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            assertThat(opened).isEqualTo(1)
        }
    }

    @Test
    fun `nobody yet is said, with no way to an empty page`() = show(anUnlimitedInviteState(total = 0)) {
        onNodeWithText("Nobody invited yet").assertExists()
        onNodeWithTag(INVITE_EVERYONE_TAG).assertDoesNotExist()
        assertThat(onAllNodesWithTag(INVITE_SEAT_DISC_TAG, useUnmergedTree = true).fetchSemanticsNodes()).hasSize(1)
    }

    @Test
    fun `a list that failed says neither nobody nor a number, offers Retry, and the link is still shared`() {
        val events = mutableListOf<SpiralInviteEvent>()
        show(anUnlimitedInviteState(total = null, used = 131, isJoinedFailed = true, eventSink = { events += it })) {
            onNodeWithText("Nobody invited yet").assertDoesNotExist()
            onNode(hasText("131", substring = true)).assertDoesNotExist()
            onNodeWithTag(TestTags.spiralInviteSeats.value, useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag(TestTags.spiralInviteShare.value).assertIsEnabled()
            onNodeWithTag(TestTags.spiralInviteCopy.value).assertIsEnabled()
            onNodeWithText("Retry").assertHeightIsAtLeast(48.dp).performClick()
            assertThat(events).containsExactly(SpiralInviteEvent.Retry)
        }
    }

    @Test
    fun `what is from before stays with the way to everybody, and Retry under it, whose place a new read keeps`() {
        val events = mutableListOf<SpiralInviteEvent>()
        val failed = anUnlimitedInviteState(total = 128, outdated = Outdated.Failed, eventSink = { events += it })
        show(failed) {
            onNodeWithTag(INVITE_EVERYONE_TAG).assertTextEquals("Everyone you invited", "128").assert(hasClickAction())
            onNodeWithText("Invited 128 people").assertExists()
            val place = onNodeWithTag(INVITE_OUTDATED_TAG).getUnclippedBoundsInRoot()
            assertThat(place.top).isAtLeast(onNodeWithTag(INVITE_EVERYONE_TAG).getUnclippedBoundsInRoot().bottom)
            onNodeWithText("Retry").assertHeightIsAtLeast(48.dp).performClick()
            assertThat(events).containsExactly(SpiralInviteEvent.Retry)
            state = failed.copy(outdated = Outdated.Reading)
            waitForIdle()
            onNodeWithText("Retry").assertDoesNotExist()
            assertThat(onNodeWithTag(INVITE_OUTDATED_TAG).getUnclippedBoundsInRoot()).isEqualTo(place)
        }
    }

    @Test
    @Config(qualifiers = "uk-w360dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `on a small phone the way to everybody is in sight without a scroll, and Spark leaves it the room`() = show(anUnlimitedInviteState(total = 128)) {
        onNodeWithTag(INVITE_SPARK_TAG, useUnmergedTree = true).assertIsNotDisplayed()
        val row = onNodeWithTag(INVITE_EVERYONE_TAG).assertIsDisplayed()
        assertThat(row.getBoundsInRoot()).isEqualTo(row.getUnclippedBoundsInRoot())
        // Few came: there is room for both
        state = anUnlimitedInviteState(total = 0)
        waitForIdle()
        onNodeWithTag(INVITE_SPARK_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `Spark stands in what room is left, and neither comes nor goes nor moves the link when who came is read`() = show(anUnlimitedInviteState(total = 0)) {
        listOf(1, 9, 128).forEach { total ->
            state = anUnlimitedInviteState(total = null, used = total)
            waitForIdle()
            val spark = spark()
            assertThat(spark.top).isAtLeast(onNodeWithTag(INVITE_FOOTER_TAG).getUnclippedBoundsInRoot().bottom)
            val before = places()
            state = anUnlimitedInviteState(total = total)
            waitForIdle()
            assertThat(spark()).isEqualTo(spark)
            assertThat(places()).isEqualTo(before)
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.spark() =
        onNodeWithTag(INVITE_SPARK_TAG, useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()

    @Test
    fun `nothing moves when who came is read`() = assertNothingMoves(fontScale = 1f)

    @Test
    @Config(qualifiers = "w320dp-h2400dp")
    fun `nothing moves when who came is read, on a 320 dp screen at 200 percent`() = assertNothingMoves(fontScale = 2f)

    @Test
    @Config(qualifiers = "uk-w411dp-h2400dp")
    fun `the number in Ukrainian`() = show(anUnlimitedInviteState(total = 0)) {
        onNodeWithText("Поки що нікого не запросили").assertExists()
        listOf(1 to "Запросили 1 людину", 2 to "Запросили 2 людей", 5 to "Запросили 5 людей", 21 to "Запросили 21 людину", 128 to "Запросили 128 людей")
            .forEach { (total, words) ->
                state = anUnlimitedInviteState(total = total)
                waitForIdle()
                onNodeWithText(words).assertExists()
            }
    }

    private fun assertNothingMoves(fontScale: Float) = show(anUnlimitedInviteState(total = 0), fontScale) {
        listOf(1, 4, 9, 128).forEach { total ->
            state = anUnlimitedInviteState(total = null, used = total)
            waitForIdle()
            val before = places()
            state = anUnlimitedInviteState(total = total)
            waitForIdle()
            assertThat(places()).isEqualTo(before)
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.places() =
        listOf(INVITE_CHAIN_CARD_TAG, INVITE_SEATS_CARD_TAG, INVITE_EVERYONE_TAG, INVITE_FOOTER_TAG, TestTags.spiralInviteShare.value)
            .map { onNodeWithTag(it).getUnclippedBoundsInRoot() } +
            onAllNodesWithTag(INVITE_SEAT_DISC_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }

    private fun show(
        first: SpiralInviteState,
        fontScale: Float = 1f,
        onEveryoneClick: () -> Unit = {},
        check: AndroidComposeUiTest<ComponentActivity>.() -> Unit,
    ) {
        state = first
        runAndroidComposeUiTest<ComponentActivity> {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    SpiralInviteView(state, onShare = {}, onOpenUser = {}, onEveryoneClick = onEveryoneClick, onBackClick = {})
                }
            }
            check()
        }
    }
}
