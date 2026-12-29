/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.securebackup.impl.setup

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.bumble.appyx.core.modality.BuildContext
import io.element.android.features.securebackup.impl.R
import io.element.android.libraries.androidutils.clipboard.FakeClipboardHelper
import io.element.android.libraries.androidutils.toast.FakeToastHelper
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.test.A_RECOVERY_KEY
import io.element.android.libraries.matrix.test.encryption.FakeEncryptionService
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "h1024dp")
class SecureBackupSetupNodeTest : RobolectricTest() {
    private var isKeyMade = false
    private val encryptionService = FakeEncryptionService(
        enableRecoveryLambda = { _, _ ->
            isKeyMade = true
            Result.success(A_RECOVERY_KEY)
        }
    )
    private var isCovered by mutableStateOf(false)

    @Test
    fun `a key made stays while another screen is over it`() = runAndroidComposeUiTest<ComponentActivity> {
        showNode()
        clickOn(R.string.screen_recovery_key_setup_generate_key)
        waitUntilExactlyOneExists(hasText(A_RECOVERY_KEY), timeoutMillis = WAIT_MS)

        isCovered = true
        waitForIdle()
        onNodeWithText(A_RECOVERY_KEY).assertDoesNotExist()

        isCovered = false
        waitUntilExactlyOneExists(hasText(A_RECOVERY_KEY), timeoutMillis = WAIT_MS)
    }

    @Test
    fun `a key that comes while another screen is over it is there on the way back`() = runAndroidComposeUiTest<ComponentActivity> {
        showNode()
        mainClock.autoAdvance = false
        clickOn(R.string.screen_recovery_key_setup_generate_key)
        isCovered = true
        mainClock.autoAdvance = true
        waitForIdle()
        waitUntil(timeoutMillis = WAIT_MS) { isKeyMade }

        isCovered = false
        waitUntilExactlyOneExists(hasText(A_RECOVERY_KEY), timeoutMillis = WAIT_MS)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.showNode() {
        val node = SecureBackupSetupNode(
            buildContext = BuildContext.root(savedStateMap = null),
            plugins = listOf(SecureBackupSetupNode.Inputs(isChangeRecoveryKeyUserStory = false)),
            presenterFactory = object : SecureBackupSetupPresenter.Factory {
                override fun create(isChangeRecoveryKeyUserStory: Boolean) = SecureBackupSetupPresenter(
                    isChangeRecoveryKeyUserStory = isChangeRecoveryKeyUserStory,
                    stateMachine = SecureBackupSetupStateMachine(),
                    encryptionService = encryptionService,
                    clipboardHelper = FakeClipboardHelper(),
                    toastHelper = FakeToastHelper(),
                )
            },
            snackbarDispatcher = SnackbarDispatcher(),
        )
        setContent { if (!isCovered) node.View(Modifier) }
    }

    private companion object {
        // The key is made off the main thread: the default second runs out on a busy Mac (merge gate, 2026-12-22)
        const val WAIT_MS = 10_000L
    }
}
