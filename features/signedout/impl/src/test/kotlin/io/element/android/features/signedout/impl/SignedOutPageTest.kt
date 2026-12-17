/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.signedout.impl

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** A16-5: which page an ended session shows, by the deletion's mark. */
class SignedOutPageTest : RobolectricTest() {
    @Test
    @Config(qualifiers = "h1024dp")
    fun `a deletion this device started shows its page, any other end Element's, and nothing while the mark is read`() {
        for ((isAccountDeletion, shown, notShown) in listOf(
            Triple(true, SpiralStrings.screen_account_deletion_finishing_title, R.string.screen_signed_out_title),
            Triple(false, R.string.screen_signed_out_title, SpiralStrings.screen_account_deletion_finishing_title),
        )) {
            runAndroidComposeUiTest<ComponentActivity> {
                setContent { SignedOutPage(aSignedOutState(isAccountDeletion = isAccountDeletion)) }
                onNodeWithText(activity!!.getString(shown)).assertExists()
                onNodeWithText(activity!!.getString(notShown)).assertDoesNotExist()
            }
        }
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { SignedOutPage(aSignedOutState(isAccountDeletion = null)) }
            onNodeWithText(activity!!.getString(R.string.screen_signed_out_title)).assertDoesNotExist()
            onNodeWithText(activity!!.getString(SpiralStrings.screen_account_deletion_finishing_title)).assertDoesNotExist()
        }
    }
}
