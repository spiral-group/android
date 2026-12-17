/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test
import java.io.File

/**
 * Security baseline F13: Spiral's screens where one tap decides hide other apps' overlays while shown, and their confirming buttons drop
 * obscured touches below Android 12. No other screen hides overlays: that would take screen dimmers away from the timeline or a list.
 * Element's own screens (device verification) stay as Element ships them until after 1.0.4 (operator, hardening 9 Q2).
 */
class KonsistSpiralOverlaysTest {
    private val files = Konsist.scopeFromProduction().files

    @Test
    fun `the approval card, the AI consent (also over a tool's arm) and the invitation offer hide overlays, and nothing else does`() {
        val hiding = files
            .filter { it.name != "HideOverlays" }
            .flatMap { file -> Regex("\\bHideOverlays\\(\\)").findAll(file.text).map { file.name } }
        assertThat(hiding).containsExactly("ApprovalView", "AiConsentView", "SpiralStartView")
    }

    @Test
    fun `the library that hides overlays declares the permission for it, and no manifest removes it`() {
        val root: File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val manifest = File(root, "libraries/androidutils/src/main/AndroidManifest.xml").readText()
        assertThat(manifest).contains("""<uses-permission android:name="android.permission.HIDE_OVERLAY_WINDOWS" />""")
        // The app removes other permissions this library declares (`tools:node="remove"`): none may name this one, the app's included
        val naming = root.walkTopDown()
            .onEnter { it.name != "build" && !it.name.startsWith(".") }
            .filter { it.name == "AndroidManifest.xml" && it.readText().contains("HIDE_OVERLAY_WINDOWS") }
            .map { it.relativeTo(root).path }
            .toList()
        assertThat(naming).containsExactly("libraries/androidutils/src/main/AndroidManifest.xml")
    }

    @Test
    fun `their confirming buttons drop obscured touches`() {
        fun text(name: String) = files.single { it.name == name }.text
        fun function(file: String, name: String) = files.single { it.name == file }.functions().single { it.name == name }.text
        val approval = text("ApprovalView")
        listOf("spiralApprovalApprove", "spiralApprovalReject", "spiralApprovalSave").forEach { tag ->
            assertThat(approval).contains("Modifier.dropObscuredTouches(obscuredTouches).testTag(TestTags.$tag)")
        }
        // The retry of a decision that failed sends it again: Element's dialog takes no modifier on its buttons, so the protected one
        val alert = function("ApprovalView", "AlertDialog")
        assertThat(alert.substringBefore("ErrorDialog(")).contains("ObscuredTouchConfirmationDialog(")
        assertThat(text("AiConsentView")).containsMatch("\\.dropObscuredTouches\\(obscuredTouches\\)\\s*\\.testTag\\(TestTags\\.spiralAiConsentAllow\\)")
        // The wrapper both dialogs use drops the obscured touch on its content: without it, their confirming taps would go through
        assertThat(function("ObscuredTouchConfirmationDialog", "ObscuredTouchConfirmationDialog"))
            .contains("BasicAlertDialog(modifier = modifier.dropObscuredTouches(notice)")
        val offer = function("SpiralStartView", "OfferedInviteDialog")
        assertThat(offer).contains("HideOverlays()")
        assertThat(offer).contains("ObscuredTouchConfirmationDialog(")
    }

    @Test
    fun `a screen that drops obscured touches says why inside it, never in a toast`() {
        // A toast is another window over the button: on Android 11 each retap was dropped again (2026-12-09)
        val dropping = files.filter { it.name != "HideOverlays" && it.text.contains(".dropObscuredTouches(") }.map { it.name }
        assertThat(dropping).isNotEmpty()
        dropping.forEach { name ->
            assertThat(files.single { it.name == name }.text).contains("ObscuredTouchMessage(")
        }
        val overlays = files.filter { it.name in setOf("HideOverlays", "ObscuredTouchNotice", "ObscuredTouchMessage", "ObscuredTouchConfirmationDialog") }
        assertThat(overlays).hasSize(4)
        overlays.forEach { assertThat(it.text).doesNotContain("Toast") }
    }
}
