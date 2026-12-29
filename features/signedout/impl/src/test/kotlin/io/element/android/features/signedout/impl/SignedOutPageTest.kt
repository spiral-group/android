/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.signedout.impl

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.spiralaccount.test.FakePendingAccountDeletions
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.spiral.LocalSpiralLaunchCurtain
import io.element.android.libraries.designsystem.spiral.SpiralLaunchCurtain
import io.element.android.libraries.designsystem.spiral.SpiralLaunchCurtainHost
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

/** A16-5: which page an ended session shows, by the deletion's mark. */
class SignedOutPageTest : RobolectricTest() {
    @Test
    @Config(qualifiers = "h1024dp")
    fun `a deletion this device started shows its page, any other end Spiral's notice, and nothing while the mark is read`() {
        for ((isAccountDeletion, shown, notShown) in listOf(
            Triple(true, SpiralStrings.screen_account_deletion_finishing_title, SpiralStrings.screen_signed_out_title_spiral),
            Triple(false, SpiralStrings.screen_signed_out_title_spiral, SpiralStrings.screen_account_deletion_finishing_title),
        )) {
            runAndroidComposeUiTest<ComponentActivity> {
                setContent { SignedOutPage(aSignedOutState(isAccountDeletion = isAccountDeletion)) }
                onNodeWithText(activity!!.getString(shown)).assertExists()
                onNodeWithText(activity!!.getString(notShown)).assertDoesNotExist()
            }
        }
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { SignedOutPage(aSignedOutState(isAccountDeletion = null)) }
            onNodeWithText(activity!!.getString(SpiralStrings.screen_signed_out_title_spiral)).assertDoesNotExist()
            onNodeWithText(activity!!.getString(SpiralStrings.screen_account_deletion_finishing_title)).assertDoesNotExist()
        }
    }

    /**
     * 1.0.5 (iOS Q9, operator 2026-12-20): the server's sign-out is told in Spiral's words, a title and one body, with none of Element's
     * «Device removed», its subtitle or its three reasons, which name causes a Spiral account doesn't have.
     */
    @Test
    @Config(qualifiers = "h1024dp")
    fun `the server's sign-out shows Spiral's title and body, and none of Element's reasons`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { SignedOutPage(aSignedOutState(isAccountDeletion = false)) }
        onNodeWithText(activity!!.getString(SpiralStrings.screen_signed_out_title_spiral)).assertExists()
        onNodeWithText(activity!!.getString(SpiralStrings.screen_signed_out_content_spiral)).assertExists()
        for (upstream in listOf(
            R.string.screen_signed_out_title,
            R.string.screen_signed_out_subtitle_v2,
            R.string.screen_signed_out_reason_1,
            R.string.screen_signed_out_reason_2,
            R.string.screen_signed_out_reason_3,
        )) {
            onNodeWithText(activity!!.getString(upstream)).assertDoesNotExist()
        }
    }

    /**
     * Since the v26.12.3 sync the page is drawn over the root's splash, and a cold start's logo is up: once the page knows which it is,
     * either one, it lets the logo go, or a session ended while the app was stopped shows «Loading…» for good. While the mark is read,
     * the page alone keeps the logo (the splash under a signed-out session keeps none).
     */
    @Test
    @Config(qualifiers = "h1024dp")
    fun `the page lets the cold start's logo go once it knows which page it is, not before`() {
        for ((isAccountDeletion, title) in listOf(
            false to SpiralStrings.screen_signed_out_title_spiral,
            true to SpiralStrings.screen_account_deletion_finishing_title,
        )) {
            runAndroidComposeUiTest<ComponentActivity> {
                mainClock.autoAdvance = false
                val state = mutableStateOf<Boolean?>(null)
                var curtain: SpiralLaunchCurtain? = null
                setContent {
                    ElementPreview {
                        SpiralLaunchCurtainHost(isLaunch = true) {
                            curtain = LocalSpiralLaunchCurtain.current
                            SignedOutPage(aSignedOutState(isAccountDeletion = state.value))
                        }
                    }
                }
                mainClock.advanceTimeBy(LONGER_THAN_THE_HAND_OFF)
                waitForIdle()
                assertWithMessage("the logo while the mark is read").that(curtain!!.isOnScreen).isTrue()
                state.value = isAccountDeletion
                mainClock.advanceTimeBy(LONGER_THAN_THE_HAND_OFF)
                waitForIdle()
                assertWithMessage("the logo over the page, a deletion: $isAccountDeletion").that(curtain!!.isOnScreen).isFalse()
                onNodeWithText(activity!!.getString(title)).assertExists()
            }
        }
    }

    /** The same through the presenter: the deletion's mark, read from the store, picks the page and lets the logo go. */
    @Test
    @Config(qualifiers = "h1024dp")
    fun `the presenter's read of the mark picks the page and lets the cold start's logo go`() {
        for ((pending, title) in listOf(
            FakePendingAccountDeletions() to SpiralStrings.screen_signed_out_title_spiral,
            FakePendingAccountDeletions(A_SESSION_ID.value) to SpiralStrings.screen_account_deletion_finishing_title,
        )) {
            runAndroidComposeUiTest<ComponentActivity> {
                mainClock.autoAdvance = false
                val presenter = createSignedOutPresenter(
                    sessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = A_SESSION_ID.value, isTokenValid = false))),
                    pendingDeletions = pending,
                )
                var curtain: SpiralLaunchCurtain? = null
                setContent {
                    ElementPreview {
                        SpiralLaunchCurtainHost(isLaunch = true) {
                            curtain = LocalSpiralLaunchCurtain.current
                            SignedOutPage(presenter.present())
                        }
                    }
                }
                mainClock.advanceTimeBy(LONGER_THAN_THE_HAND_OFF)
                waitForIdle()
                assertWithMessage("the logo over the page").that(curtain!!.isOnScreen).isFalse()
                onNodeWithText(activity!!.getString(title)).assertExists()
            }
        }
    }

    private companion object {
        const val LONGER_THAN_THE_HAND_OFF = 2_000L
    }
}
