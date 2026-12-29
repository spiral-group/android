/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.roomtools.impl.kinds

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.testtags.TestTags
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolKindsViewTest : RobolectricTest() {
    // Review (A4a)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `what the call translation does now moves no row once it is read, whatever the language`() {
        nothingMoves(fontScale = 1f)
        nothingMoves(fontScale = 2f)
    }

    @Test
    @Config(qualifiers = "uk-w360dp-h800dp")
    fun `nor on a phone in Ukrainian`() {
        nothingMoves(fontScale = 1f)
        nothingMoves(fontScale = 2f)
    }

    @Test
    @Config(qualifiers = "fa-w360dp-h800dp")
    fun `nor in Persian`() {
        nothingMoves(fontScale = 1f)
        nothingMoves(fontScale = 2f)
    }

    private fun nothingMoves(fontScale: Float) = runAndroidComposeUiTest<ComponentActivity> {
        var line by mutableStateOf<ListeningLine>(ListeningLine.Reading)
        val kinds = KindsContent.Loaded(persistentListOf(), persistentListOf(RoomToolKind.LiveTranslate, RoomToolKind.CallSummary))
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ToolKindsView(ToolKindsState(agentName = "Nova", kinds = kinds, listening = line, eventSink = {}), onBackClick = {})
            }
        }
        fun next() = onAllNodesWithTag(TestTags.spiralRoomToolsKind.value)[1].getUnclippedBoundsInRoot().top
        val reading = next()
        for (known in listOf(null) + CATALOG) {
            line = ListeningLine.Known(known)
            waitForIdle()
            assertWithMessage("$known at $fontScale").that(next()).isEqualTo(reading)
        }
    }
}

/** The voice catalog's languages (the platform's `domain::language`). */
private val CATALOG = listOf(
    "af ak am ar az be bg bn bs ca cs cy da de el en es et eu fa fi fil fr gl gu ha he hi hr hu hy id is it ja jv ka kk km kn ko lo",
    "lt lv mk ml mn mr ms my nb ne nl pa pl pt-BR pt-PT ro ru rw sd si sk sl sq sr su sv sw ta te th tr uk ur uz vi zh-Hans zh-Hant zu",
).flatMap { it.split(' ') }
