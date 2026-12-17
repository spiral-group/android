/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.libraries.matrix.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.ui.messages.reply.aProfileDetailsReady
import io.element.android.libraries.matrix.ui.messages.sender.SenderName
import io.element.android.libraries.matrix.ui.messages.sender.SenderNameMode
import io.element.android.libraries.matrix.ui.model.InviteSender
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** A Matrix ID reads `@alice:server.org` on a right-to-left screen, not `alice:server.org@` (ANDROID-PLAN «Matrix IDs read backwards in RTL»). */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MatrixIdDirectionTest : RobolectricTest() {
    @Test
    fun `a user row's ID runs left to right on a right-to-left screen`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl { MatrixUserRow(aMatrixUser(id = ALICE, displayName = "آلیس")) }
        val layout = layoutOf(ALICE)
        assertThat(layout.getParagraphDirection(0)).isEqualTo(ResolvedTextDirection.Ltr)
        assertThat(layout.getBoundingBox(0).left).isLessThan(layout.getBoundingBox(1).left)
    }

    @Test
    fun `an ID line that fills the width sits at the screen's start, the right edge in RTL`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl { Text(text = ALICE, modifier = Modifier.fillMaxWidth(), style = TextStyle.Default.forMatrixId()) }
        val node = onNode(hasText(ALICE), useUnmergedTree = true).fetchSemanticsNode()
        val layout = layoutOf(ALICE)
        assertThat(layout.getParagraphDirection(0)).isEqualTo(ResolvedTextDirection.Ltr)
        assertThat(layout.getLineRight(0)).isWithin(1f).of(node.size.width.toFloat())
        assertThat(layout.getLineLeft(0)).isGreaterThan(node.size.width / 2f)
    }

    @Test
    fun `TalkBack reads the ID itself, without control characters`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl { MatrixUserRow(aMatrixUser(id = ALICE, displayName = "Alice")) }
        val texts = onNode(hasText(ALICE)).fetchSemanticsNode().config[SemanticsProperties.Text]
        assertThat(texts.map { it.text }).containsExactly(ALICE)
    }

    @Test
    fun `a row's other subtext keeps the screen's direction`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl {
            CheckableUserRow(
                checked = false,
                onCheckedChange = {},
                data = CheckableUserRowData.Resolved(avatarData = AVATAR, name = "Alice", subtext = ALREADY_A_MEMBER),
            )
        }
        assertThat(layoutOf(ALREADY_A_MEMBER).getParagraphDirection(0)).isEqualTo(ResolvedTextDirection.Rtl)
    }

    @Test
    fun `an unresolved user's ID runs left to right`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl { UnresolvedUserRow(avatarData = AVATAR, id = ALICE) }
        val layout = layoutOf(ALICE)
        assertThat(layout.getBoundingBox(0).left).isLessThan(layout.getBoundingBox(1).left)
    }

    @Test
    fun `a header's ID runs left to right`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl { MatrixUserHeader(matrixUser = aMatrixUser(id = ALICE, displayName = "آلیس")) }
        val layout = layoutOf(ALICE)
        assertThat(layout.getBoundingBox(0).left).isLessThan(layout.getBoundingBox(1).left)
    }

    @Test
    fun `an inviter's ID inside a right-to-left sentence runs left to right`() = runAndroidComposeUiTest<ComponentActivity> {
        var drawn = ""
        setRtl {
            val text = InviteSender(userId = UserId(ALICE), displayName = "آلیس", avatarData = AVATAR, membershipChangeReason = null).annotatedString()
            drawn = text.text
            Text(text)
        }
        val layout = layoutOf(drawn)
        val at = drawn.indexOf('@')
        assertThat(at).isAtLeast(0)
        assertThat(layout.getBoundingBox(at).left).isLessThan(layout.getBoundingBox(at + 1).left)
    }

    @Test
    fun `TalkBack reads the inviter's sentence without the isolates`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl {
            InviteSenderView(InviteSender(userId = UserId(ALICE), displayName = "Alice", avatarData = AVATAR, membershipChangeReason = null))
        }
        val spoken = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }
        assertThat(spoken.single { ALICE in it }).doesNotContainMatch("[\u2066-\u2069]")
    }

    @Test
    fun `a user without a name shows the ID left to right in the name's place`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl { MatrixUserRow(aMatrixUser(id = ALICE, displayName = null)) }
        assertRunsLeftToRight(ALICE)
    }

    @Test
    fun `a sender without a profile is shown by the ID left to right`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl { Row { SenderName(senderId = UserId(ALICE), senderProfile = ProfileDetails.Unavailable, senderNameMode = SenderNameMode.Reply) } }
        assertRunsLeftToRight(ALICE)
    }

    @Test
    fun `an ambiguous sender's ID beside the name runs left to right`() = runAndroidComposeUiTest<ComponentActivity> {
        setRtl {
            SenderName(
                senderId = UserId(ALICE),
                senderProfile = aProfileDetailsReady(displayName = "آلیس", displayNameAmbiguous = true),
                senderNameMode = SenderNameMode.Reply,
            )
        }
        assertRunsLeftToRight(ALICE)
        assertThat(layoutOf("آلیس").getParagraphDirection(0)).isEqualTo(ResolvedTextDirection.Rtl)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertRunsLeftToRight(text: String) {
        val layout = layoutOf(text)
        assertThat(layout.getBoundingBox(0).left).isLessThan(layout.getBoundingBox(1).left)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setRtl(content: @Composable () -> Unit) {
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { content() }
        }
    }

    private fun hasText(text: String) = SemanticsMatcher("has text $text") { node ->
        node.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { it.text == text } == true
    }

    private fun AndroidComposeUiTest<ComponentActivity>.layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val action = onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        action.action!!.invoke(results)
        return results.single()
    }
}

private const val ALICE = "@alice:server.org"
private const val ALREADY_A_MEMBER = "از قبل عضو است"
private val AVATAR = AvatarData(id = ALICE, name = "Alice", size = AvatarSize.UserListItem)
