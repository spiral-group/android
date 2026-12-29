/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralinvite.impl

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The layout of Invite to Spiral (1.0.4, board `spiral-invite-tree.pen` concept C «Окремо»): the line joins who invited you and you,
 * on the avatars' common axis; the seats are a card of their own, without a line, their grid centred and each name under its circle;
 * the footer under the seats, or under the chain when there are none.
 */
@Config(qualifiers = "w800dp-h2400dp")
class SpiralInviteLayoutTest : RobolectricTest() {
    private val fontScales = listOf(1f, 2f)

    @Test
    fun `the seats grid is centred in its card, at the usual and the accessibility sizes`() = runWithFontScales(aSpiralInviteState()) {
        val card = bounds(INVITE_SEATS_CARD_TAG)
        val grid = bounds(INVITE_SEATS_GRID_TAG)
        assertThat(grid.left).isAtLeast(card.left)
        assertThat(grid.right).isAtMost(card.right)
        val startGap = grid.left - card.left
        val endGap = card.right - grid.right
        assertThat((startGap - endGap).value.let(Math::abs)).isAtMost(1f)
        assertThat(grid.right - grid.left).isAtMost(360.dp + 0.5.dp)
    }

    @Test
    fun `each seat's name is centred under its circle, a long name too`() = runWithFontScales(
        aSpiralInviteState(
            joined = listOf(
                MatrixUser(UserId("@bartholomew:spiral.md"), "Bartholomew-Maximilian Castellanos"),
                MatrixUser(UserId("@amara:spiral.md"), "Amara Okafor"),
            ),
        ),
    ) {
        val discs = onAllNodesWithTag(INVITE_SEAT_DISC_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        val labels = onAllNodesWithTag(INVITE_SEAT_LABEL_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        // Every seat, the free ones a screen reader skips too
        assertThat(discs).hasSize(10)
        assertThat(labels).hasSize(discs.size)
        discs.zip(labels).forEach { (disc, label) ->
            val discCentre = (disc.boundsInRoot.left + disc.boundsInRoot.right) / 2
            val labelCentre = (label.boundsInRoot.left + label.boundsInRoot.right) / 2
            assertThat(Math.abs(discCentre - labelCentre) / density.density).isAtMost(1f)
            assertThat(label.boundsInRoot.top).isAtLeast(disc.boundsInRoot.bottom)
        }
    }

    @Test
    fun `a short last row keeps to the columns above it`() = runWithFontScales(aSpiralInviteState()) { assertSeatsInColumns() }

    @Test
    @Config(qualifiers = "w320dp-h2400dp")
    fun `on a 320 dp screen the seats keep to their columns and inside their card`() = runWithFontScales(aSpiralInviteState()) {
        assertSeatsInColumns()
        val card = bounds(INVITE_SEATS_CARD_TAG)
        onAllNodesWithTag(INVITE_SEAT_DISC_TAG, useUnmergedTree = true).fetchSemanticsNodes().forEach {
            assertThat(it.boundsInRoot.left / density.density).isAtLeast(card.left.value)
            assertThat(it.boundsInRoot.right / density.density).isAtMost(card.right.value)
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertSeatsInColumns() {
        val discs = onAllNodesWithTag(INVITE_SEAT_DISC_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        val firstRow = discs.filter { Math.abs(it.top - discs.first().top) < 1f }
        val columns = firstRow.map { (it.left + it.right) / 2 }
        assertThat(firstRow.size).isLessThan(discs.size)
        // Seat i stands in column i mod n: a lone seat of a short last row stays in the first column, never stretched to the middle
        discs.forEachIndexed { i, disc ->
            val centre = (disc.left + disc.right) / 2
            assertThat(Math.abs(columns[i % columns.size] - centre) / density.density).isAtMost(1f)
        }
    }

    @Test
    fun `one line joins who invited you and you, on the avatars' axis, and none runs to the seats`() = runWithFontScales(aSpiralInviteState()) {
        val connectors = onAllNodesWithTag(INVITE_CONNECTOR_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        assertThat(connectors).hasSize(1)
        val line = connectors.single().boundsInRoot
        val avatars = onAllNodesWithTag(INVITE_CHAIN_AVATAR_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        assertThat(avatars).hasSize(2)
        val (inviter, own) = avatars
        val lineCentre = (line.left + line.right) / 2
        listOf(inviter, own).forEach { assertThat(Math.abs((it.left + it.right) / 2 - lineCentre) / density.density).isAtMost(1f) }
        // The line meets both avatars, however tall the text beside them grows
        assertThat(Math.abs(line.top - inviter.bottom) / density.density).isAtMost(1f)
        assertThat(Math.abs(own.top - line.bottom) / density.density).isAtMost(1f)
        // Nothing of the chain reaches into the seats' card
        assertThat(bounds(INVITE_CHAIN_CARD_TAG).bottom).isAtMost(bounds(INVITE_SEATS_CARD_TAG).top)
    }

    @Test
    fun `your picture fills your ring, in its middle`() = runWithFontScales(aSpiralInviteState()) {
        // The chain's second avatar is yours
        val ring = onAllNodesWithTag(INVITE_CHAIN_AVATAR_TAG, useUnmergedTree = true)[1].getUnclippedBoundsInRoot()
        val picture = bounds(INVITE_OWN_PICTURE_TAG)
        // Centred both ways, and touching the ring's 3 dp stroke all round
        assertThat(Math.abs((picture.left + picture.right - ring.left - ring.right).value / 2)).isAtMost(0.5f)
        assertThat(Math.abs((picture.top + picture.bottom - ring.top - ring.bottom).value / 2)).isAtMost(0.5f)
        assertThat(Math.abs((ring.right - ring.left - (picture.right - picture.left)).value - 6f)).isAtMost(0.5f)
    }

    @Test
    fun `the footer sits under the seats card, and under the chain when there are no seats`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aSpiralInviteState())
        setContent { SpiralInviteView(state, onShare = {}, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {}) }
        assertThat(bounds(INVITE_FOOTER_TAG).top).isAtLeast(bounds(INVITE_SEATS_CARD_TAG).bottom)
        state = aSpiralInviteState(link = null, isLoading = false, isFailed = true)
        waitForIdle()
        onNodeWithTag(INVITE_SEATS_CARD_TAG, useUnmergedTree = true).assertDoesNotExist()
        val chain = bounds(INVITE_CHAIN_CARD_TAG)
        val footer = bounds(INVITE_FOOTER_TAG)
        assertThat(footer.top).isAtLeast(chain.bottom)
        assertThat(footer.top - chain.bottom).isAtMost(24.dp)
    }

    @Test
    @Config(qualifiers = "uk-w360dp-h2400dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the way to invite is whole in Ukrainian, in the middle of its circle and clear of the names beside it`() =
        runWithFontScales(crowdedState) { fontScale ->
            if (fontScale == 1f) assertThat(layoutOf("Запросити").isLineEllipsized(0)).isFalse()
            assertInviteClearOfNeighbours()
        }

    @Test
    @Config(qualifiers = "uk-w320dp-h2400dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the way to invite is clear of the names beside it on a 320 dp screen`() = runWithFontScales(crowdedState) { assertInviteClearOfNeighbours() }

    /** The way to invite between a long name and a free seat, then beside one. */
    private val crowdedState = aSpiralInviteState(
        link = InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = 1, maxUses = 10),
        joined = listOf(MatrixUser(UserId("@bartholomew:spiral.md"), "Bartholomew-Maximilian Castellanos")),
    )

    private fun AndroidComposeUiTest<ComponentActivity>.assertInviteClearOfNeighbours() {
        val card = bounds(INVITE_SEATS_CARD_TAG)
        val labels = onAllNodesWithTag(INVITE_SEAT_LABEL_TAG, useUnmergedTree = true)
        val name = labels[0].getUnclippedBoundsInRoot()
        val invite = labels[1].getUnclippedBoundsInRoot()
        assertThat(invite.left).isAtLeast(name.right)
        assertThat(invite.right).isAtMost(card.right)
        val disc = onAllNodesWithTag(INVITE_SEAT_DISC_TAG, useUnmergedTree = true)[1].getUnclippedBoundsInRoot()
        assertThat(Math.abs((invite.left + invite.right - disc.left - disc.right).value / 2)).isAtMost(1f)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.layoutOf(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single()
    }

    private fun runWithFontScales(state: SpiralInviteState, check: AndroidComposeUiTest<ComponentActivity>.(Float) -> Unit) =
        runAndroidComposeUiTest<ComponentActivity> {
            var fontScale by mutableFloatStateOf(fontScales.first())
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    SpiralInviteView(state, onShare = {}, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {})
                }
            }
            fontScales.forEach {
                fontScale = it
                waitForIdle()
                check(it)
            }
        }

    private fun AndroidComposeUiTest<ComponentActivity>.bounds(tag: String): DpRect =
        onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
}
