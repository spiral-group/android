/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.securebackup.impl.setup.views

import android.app.assist.AssistStructure
import android.view.View
import android.view.ViewGroup
import android.view.ViewStructure
import android.view.accessibility.AccessibilityNodeInfo
import android.view.autofill.AutofillValue
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.view.children
import com.google.common.truth.Truth.assertThat
import io.element.android.features.securebackup.impl.check.SecureBackupCheckKeyView
import io.element.android.features.securebackup.impl.check.aSecureBackupCheckKeyState
import io.element.android.features.securebackup.impl.enter.SecureBackupEnterRecoveryKeyView
import io.element.android.features.securebackup.impl.enter.aSecureBackupEnterRecoveryKeyState
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.lang.reflect.Proxy

/**
 * What an accessibility service and a password manager are told of a recovery key on both pages that take one. Seen on the staging walk,
 * 2026-12-24: the service heard the key itself. The manager must get it, for it would save the dots instead and the key would be lost.
 */
class RecoveryKeyAccessibilityTest : RobolectricTest() {
    @Test
    fun `a hidden key is a password of as many dots as it has characters, a shown one its text`() = onBothPages { show ->
        val hidden = toldOfTheKey()
        assertThat(hidden.text.toString()).isEqualTo("\u2022".repeat(A_KEY.length))
        assertThat(hidden.isPassword).isTrue()

        show()
        val shown = toldOfTheKey()
        assertThat(shown.text.toString()).isEqualTo(A_KEY)
        assertThat(shown.isPassword).isFalse()
    }

    @Test
    fun `a password manager gets the key itself, hidden or shown`() = onBothPages { show ->
        assertThat(savedOfTheKey()).isEqualTo(A_KEY)
        // Typed on while the manager listens: it is told of each change by itself
        val changes = changesTold()
        onNodeWithTag(TestTags.recoveryKey.value).performTextInput("!")
        waitForIdle()
        assertThat(changes.distinct()).containsExactly("$A_KEY!")
        show()
        assertThat(savedOfTheKey()).isEqualTo("$A_KEY!")
    }

    /** [test] on each page, with a key typed into its hidden field; its argument shows the key. */
    private fun onBothPages(test: AndroidComposeUiTest<ComponentActivity>.(show: () -> Unit) -> Unit) {
        for (isCheck in listOf(true, false)) {
            runAndroidComposeUiTest<ComponentActivity> {
                var isShown by mutableStateOf(false)
                val check = aSecureBackupCheckKeyState(isSubmitEnabled = true)
                val enter = aSecureBackupEnterRecoveryKeyState(recoveryKey = "", isSubmitEnabled = true)
                setContent {
                    if (isCheck) {
                        SecureBackupCheckKeyView(
                            state = check.copy(recoveryKeyViewState = check.recoveryKeyViewState.copy(displayTextFieldContents = isShown)),
                            doneButtonText = CommonStrings.action_done,
                            onDone = {},
                            onBackClick = {},
                        )
                    } else {
                        SecureBackupEnterRecoveryKeyView(
                            state = enter.copy(recoveryKeyViewState = enter.recoveryKeyViewState.copy(displayTextFieldContents = isShown)),
                            onSuccess = {},
                            onBackClick = {},
                        )
                    }
                }
                onNodeWithTag(TestTags.recoveryKey.value).performTextInput(A_KEY)
                assertThat((if (isCheck) check.recoveryKey else enter.recoveryKey).text.toString()).isEqualTo(A_KEY)
                test {
                    isShown = true
                    waitForIdle()
                }
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.toldOfTheKey(): AccessibilityNodeInfo {
        val id = onNodeWithTag(TestTags.recoveryKey.value).fetchSemanticsNode().id
        return checkNotNull(composeView().accessibilityNodeProvider.createAccessibilityNodeInfo(id))
    }

    /** The one value in the structure Android hands to the password manager, built by Android's own builder. */
    private fun AndroidComposeUiTest<ComponentActivity>.savedOfTheKey(): String {
        waitForIdle()
        val page = ReflectionHelpers.callConstructor(AssistStructure.ViewNode::class.java)
        val builder = ReflectionHelpers.callConstructor(
            Class.forName("android.app.assist.AssistStructure\$ViewNodeBuilder").asSubclass(ViewStructure::class.java),
            ClassParameter.from(AssistStructure::class.java, AssistStructure()),
            ClassParameter.from(AssistStructure.ViewNode::class.java, page),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false),
        )
        composeView().onProvideAutofillVirtualStructure(builder, 0)
        return page.andBelow().single { View.AUTOFILL_HINT_PASSWORD in it.autofillHints.orEmpty() }.autofillValue!!.textValue.toString()
    }

    /** The values Android's autofill is told of from now on, as they change. */
    private fun AndroidComposeUiTest<ComponentActivity>.changesTold(): List<String> {
        val told = mutableListOf<String>()
        val platform = Class.forName("androidx.compose.ui.autofill.PlatformAutofillManager")
        val listening = Proxy.newProxyInstance(platform.classLoader, arrayOf(platform)) { _, _, arguments ->
            arguments.orEmpty().filterIsInstance<AutofillValue>().mapTo(told) { it.textValue.toString() }
            null
        }
        val manager = ReflectionHelpers.callInstanceMethod<Any>(composeView(), "getAutofillManager")
        ReflectionHelpers.callInstanceMethod<Unit>(manager, "setPlatformAutofillManager", ClassParameter(platform, listening))
        return told
    }

    private fun AssistStructure.ViewNode.andBelow(): List<AssistStructure.ViewNode> = listOf(this) + (0..<childCount).flatMap { getChildAt(it).andBelow() }

    private fun AndroidComposeUiTest<ComponentActivity>.composeView(): View =
        generateSequence(listOf<View>(activity!!.window.decorView)) { views ->
            views.flatMap { (it as? ViewGroup)?.children?.toList().orEmpty() }.ifEmpty { null }
        }.flatten().first { it.javaClass.simpleName == "AndroidComposeView" }

    private companion object {
        const val A_KEY = "a pass phrase"
    }
}
