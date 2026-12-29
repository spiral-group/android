/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runEmptyComposeUiTest
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.impl.registry.CallTitles
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.preferences.test.InMemoryAppPreferencesStore
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * The question before a call that would end the one the person is in (operator, 2026-12-23; iOS `CallStartQuestionTests`). Which calls a
 * start ends is `EndedByStartTest`'s.
 */
class EndCurrentCallActivityTest : RobolectricTest() {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val me = SessionId("@me:server")
    private val olena = RoomId("!olena:server")
    private val taras = RoomId("!taras:server")
    private val registry = FakeCallRegistry()
    private val starts = CallStarts(registry)
    private var titles = CallTitles { _, roomId -> if (roomId == olena) "Olena Koval" else "Taras" }
    private val screens = mutableListOf<ActivityController<EndCurrentCallActivity>>()

    @Before
    fun setUp() {
        EndCurrentCallActivity.bindingsOf = {
            object : EndCurrentCallActivityBindings {
                override fun inject(activity: EndCurrentCallActivity) {
                    activity.registry = registry
                    activity.titles = titles
                    activity.appPreferencesStore = InMemoryAppPreferencesStore()
                    activity.featureFlagService = FakeFeatureFlagService()
                    activity.enterpriseService = FakeEnterpriseService()
                    activity.buildMeta = aBuildMeta()
                }
            }
        }
    }

    @After
    fun tearDown() {
        screens.forEach { it.close() }
        ShadowLooper.idleMainLooper()
        EndCurrentCallActivity.bindingsOf = { error("not set") }
    }

    private fun intentTo(roomId: RoomId = olena) = starts.intent(app, me, roomId, CallMedia.VIDEO)

    /** The question as [CallStarts] opens it, over the calls [FakeCallRegistry.endedByStart] says. */
    private fun ComposeUiTest.ask(): ActivityController<EndCurrentCallActivity> {
        val intent = intentTo()
        assertThat(intent.component?.className).isEqualTo(EndCurrentCallActivity::class.java.name)
        return screen(intent, saved = null)
    }

    private fun ComposeUiTest.screen(intent: Intent, saved: Bundle?): ActivityController<EndCurrentCallActivity> {
        val controller = Robolectric.buildActivity(EndCurrentCallActivity::class.java, intent).also { screens += it }
        if (saved == null) controller.setup() else controller.setup(saved)
        waitForIdle()
        return controller
    }

    private fun startedCall(): Intent? = shadowOf(app).nextStartedActivity
    private val title = "End the current call?"

    @Test
    fun `a start that ends no call opens the call's screen at once, with nothing in between`() {
        val intent = intentTo()
        assertThat(intent.component?.className).isEqualTo(SpiralCallActivity::class.java.name)
        assertThat(intent.filterEquals(SpiralCallActivity.startIntent(app, me, olena, CallMedia.VIDEO))).isTrue()
        assertThat(starts.question(app, me, olena, CallMedia.VIDEO)).isNull()
    }

    @Test
    fun `it asks in the approved words, and Cancel leaves everything as it was`() = runEmptyComposeUiTest {
        registry.endedByStart.value = listOf("team")
        val screen = ask()
        onNodeWithText(title).assertExists()
        onNodeWithText("Calling Olena Koval ends the call you're in.").assertExists()
        onNodeWithText("End and call").assertExists()
        assertThat(startedCall()).isNull()
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        assertThat(screen.get().isFinishing).isTrue()
        assertThat(startedCall()).isNull()
        assertThat(registry.hungUp).isEmpty()
    }

    @Test
    @Config(qualifiers = "uk")
    fun `in Ukrainian it asks in the operator's words`() = runEmptyComposeUiTest {
        titles = CallTitles { _, _ -> "Команда дизайну" }
        registry.endedByStart.value = listOf("team")
        ask()
        listOf("Завершити поточний дзвінок?", "Щоб подзвонити Команда дизайну, цю розмову буде завершено.", "Завершити й подзвонити", "Скасувати")
            .forEach { onNodeWithText(it).assertExists() }
    }

    @Test
    fun `a yes starts the call it was asked about, once however often it is tapped`() = runEmptyComposeUiTest {
        registry.endedByStart.value = listOf("team")
        val screen = ask()
        val yes = onNodeWithText("End and call").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        // The screen is on its way out after the first, the button still under the finger
        runOnIdle { repeat(2) { yes() } }
        val started = startedCall()!!
        val expected = SpiralCallActivity.startIntent(app, me, olena, CallMedia.VIDEO)
        assertThat(started.component).isEqualTo(expected.component)
        assertThat(started.extras!!.keySet().associateWith { started.getStringExtra(it) })
            .isEqualTo(expected.extras!!.keySet().associateWith { expected.getStringExtra(it) })
        assertThat(startedCall()).isNull()
        assertThat(screen.get().isFinishing).isTrue()
        // The slots end the call as the new one registers, as before; the question ends nothing itself
        assertThat(registry.hungUp).isEmpty()
    }

    /** iPhone's rule (2026-12-23): else «End the current call?» stands with no call on, and its yes rings somebody by surprise. */
    @Test
    fun `the question goes when the call it was asked about ends, and nothing starts by itself`() = goesWhenTheCallsBecome(emptyList())

    @Test
    fun `it goes when another call is answered meanwhile`() = goesWhenTheCallsBecome(listOf("taras", "team"))

    @Test
    fun `it goes when the two calls are swapped`() = goesWhenTheCallsBecome(listOf("held", "team"), asked = listOf("team", "held"))

    private fun goesWhenTheCallsBecome(now: List<String>, asked: List<String> = listOf("team")) = runEmptyComposeUiTest {
        registry.endedByStart.value = asked
        val screen = ask()
        onNodeWithText(title).assertExists()
        assertThat(screen.get().isFinishing).isFalse()
        registry.endedByStart.value = now
        waitForIdle()
        assertThat(screen.get().isFinishing).isTrue()
        assertThat(startedCall()).isNull()
        assertThat(registry.hungUp).isEmpty()
    }

    @Test
    fun `a yes in the very moment the calls change starts nothing`() = runEmptyComposeUiTest {
        registry.endedByStart.value = listOf("team")
        val screen = ask()
        val yes = onNodeWithText("End and call").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        runOnIdle {
            registry.endedByStart.value = listOf("taras", "team")
            yes()
        }
        assertThat(startedCall()).isNull()
        assertThat(screen.get().isFinishing).isTrue()
    }

    @Test
    fun `a second tap asks nothing more, and the question is then about the calls of the second`() = runEmptyComposeUiTest {
        registry.endedByStart.value = listOf("team")
        val screen = ask()
        screen.newIntent(intentTo())
        // Not gone for a frame either
        onNodeWithText(title).assertExists()
        waitForIdle()
        onNodeWithText("Calling Olena Koval ends the call you're in.").assertExists()
        onNodeWithText("End and call").performClick()
        assertThat(startedCall()).isNotNull()
        assertThat(startedCall()).isNull()
        // Android keeps one of it
        val info = app.packageManager.getActivityInfo(ComponentName(app, EndCurrentCallActivity::class.java), 0)
        assertThat(info.launchMode).isEqualTo(ActivityInfo.LAUNCH_SINGLE_TASK)
        assertThat(info.exported).isFalse()
    }

    @Test
    fun `a start in another chat while it stands is asked about in its place`() = runEmptyComposeUiTest {
        registry.endedByStart.value = listOf("team")
        val screen = ask()
        screen.newIntent(intentTo(taras))
        waitForIdle()
        onNodeWithText("Calling Olena Koval ends the call you're in.").assertDoesNotExist()
        onNodeWithText("Calling Taras ends the call you're in.").assertExists()
        onNodeWithText("End and call").performClick()
        assertThat(startedCall()?.getStringExtra("md.spiral.EXTRA_ROOM_ID")).isEqualTo(taras.value)
    }

    @Test
    fun `a rotation keeps the question, and its yes calls`() = runEmptyComposeUiTest {
        registry.endedByStart.value = listOf("team")
        rotate(ask())
        onNodeWithText(title).assertExists()
        onNodeWithText("Calling Olena Koval ends the call you're in.").assertExists()
        assertThat(startedCall()).isNull()
        onNodeWithText("End and call").performClick()
        assertThat(startedCall()?.component?.className).isEqualTo(SpiralCallActivity::class.java.name)
    }

    @Test
    fun `a call that comes on as the phone turns takes the question with it`() = runEmptyComposeUiTest {
        registry.endedByStart.value = listOf("team")
        val first = ask()
        val saved = Bundle()
        first.saveInstanceState(saved).pause().stop().destroy()
        registry.endedByStart.value = listOf("taras", "team")
        assertThat(screen(first.get().intent, saved).get().isFinishing).isTrue()
        assertThat(startedCall()).isNull()
    }

    /** As Android makes a screen again: its state saved, the old one gone, a new one from that state. */
    private fun ComposeUiTest.rotate(screen: ActivityController<EndCurrentCallActivity>): ActivityController<EndCurrentCallActivity> {
        val saved = Bundle()
        screen.saveInstanceState(saved).pause().stop().destroy()
        return screen(screen.get().intent, saved)
    }

    @Test
    fun `a chat whose name can't be read is asked about all the same, after a moment`() = runEmptyComposeUiTest {
        titles = CallTitles { _, _ -> awaitCancellation() }
        registry.endedByStart.value = listOf("team")
        ask()
        onNodeWithText(title).assertDoesNotExist()
        ShadowLooper.idleMainLooper(1_100, java.util.concurrent.TimeUnit.MILLISECONDS)
        waitForIdle()
        onNodeWithText(title).assertExists()
        onNodeWithText("Calling No room name ends the call you're in.").assertExists()
    }

    @Test
    fun `an intent that names no call asks nothing`() = runEmptyComposeUiTest {
        val screen = screen(Intent(app, EndCurrentCallActivity::class.java), saved = null)
        assertThat(screen.get().isFinishing).isTrue()
    }
}
