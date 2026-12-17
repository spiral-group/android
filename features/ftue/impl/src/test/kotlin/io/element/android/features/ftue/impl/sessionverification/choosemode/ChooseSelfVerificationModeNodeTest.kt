/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.ftue.impl.sessionverification.choosemode

import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.bumble.appyx.core.modality.BuildContext
import io.element.android.features.ftue.impl.R
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.assertNodeWithTextIsDisplayed
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** The node is upstream's; what it draws is Spiral's page (W10 § 3.4). An upstream sync that takes its line back fails here. */
@Config(qualifiers = "h1024dp")
class ChooseSelfVerificationModeNodeTest : RobolectricTest() {
    @Test
    fun `the node draws Spiral's identity page, not upstream's`() = runAndroidComposeUiTest<ComponentActivity> {
        val node = ChooseSelfVerificationModeNode(
            buildContext = BuildContext.root(null),
            plugins = listOf(NoCallback),
            presenter = { aChooseSelfVerificationModeState(buttonsState = AsyncData.Success(aButtonsState())) },
        )
        setContent { node.View(Modifier) }
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_identity_confirmation_title_spiral)
        assertNodeWithTextIsDisplayed(SpiralStrings.screen_identity_confirmation_use_recovery_key_spiral)
        onAllNodesWithText(activity!!.getString(R.string.screen_identity_confirmation_title)).assertCountEquals(0)
        onAllNodesWithText(activity!!.getString(R.string.screen_identity_confirmation_use_recovery_key)).assertCountEquals(0)
    }

    private object NoCallback : ChooseSelfVerificationModeNode.Callback {
        override fun navigateToUseAnotherDevice() = Unit
        override fun navigateToUseRecoveryKey() = Unit
        override fun navigateToResetKey() = Unit
        override fun navigateToLearnMoreAboutEncryption() = Unit
        override fun onSignOut() = Unit
    }
}
