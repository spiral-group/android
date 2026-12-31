/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.login.impl.screens.start

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.common.truth.Truth.assertThat
import io.element.android.features.login.impl.R
import io.element.android.features.login.impl.error.ChangeServerError
import io.element.android.features.login.impl.login.LoginMode
import io.element.android.features.login.impl.login.aLoginModeState
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.auth.OAuthDetails
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spirallinks.InviteLookup
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.EnsureNeverCalledWithParam
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Native, so that the text is measured as on a device
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp")
class SpiralStartViewTest : RobolectricTest() {
    @Test
    fun `create account is above sign in, with and without an invitation`() = runAndroidComposeUiTest<ComponentActivity> {
        var invite by mutableStateOf<StartInvite?>(null)
        setStartView { aSpiralStartState(invite = invite) }
        listOf(null, StartInvite.Campaign, aStartInvitePerson()).forEach {
            invite = it
            val createAccount = button(R.string.screen_create_account_title).assertHasClickAction().assertHeightIsAtLeast(48.dp).getBoundsInRoot()
            val signIn = button(SpiralStrings.screen_start_sign_in).assertHasClickAction().assertHeightIsAtLeast(48.dp).getBoundsInRoot()
            assertThat(createAccount.bottom).isLessThan(signIn.top)
        }
    }

    @Test
    fun `an invitation that can't be used says why, over buttons that stay where they are`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(aSpiralStartState(invite = StartInvite.Campaign))
        setStartView { state }
        val createAccount = button(R.string.screen_create_account_title).getBoundsInRoot()
        val signIn = button(SpiralStrings.screen_start_sign_in).getBoundsInRoot()
        mapOf(
            InviteLookup.Dead.Expired to SpiralStrings.screen_start_invitation_expired,
            InviteLookup.Dead.UsedUp to SpiralStrings.screen_start_invitation_used_up,
            InviteLookup.Dead.Unknown to SpiralStrings.screen_start_invitation_unknown,
        ).forEach { (why, words) ->
            state = aSpiralStartState(deadInvite = why)
            onNodeWithText(activity!!.getString(words))
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            onNodeWithText(activity!!.getString(SpiralStrings.screen_start_invited)).assertDoesNotExist()
            assertThat(button(R.string.screen_create_account_title).assertHeightIsAtLeast(48.dp).getBoundsInRoot()).isEqualTo(createAccount)
            assertThat(button(SpiralStrings.screen_start_sign_in).getBoundsInRoot()).isEqualTo(signIn)
        }
    }

    @Test
    fun `the buttons send their events`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralStartEvent>()
        setStartView { aSpiralStartState(eventSink = events.ignoringResumed()) }
        clickOn(R.string.screen_create_account_title)
        events.assertSingle(SpiralStartEvent.CreateAccount)
        events.clear()
        clickOn(SpiralStrings.screen_start_sign_in)
        events.assertSingle(SpiralStartEvent.SignIn)
    }

    @Test
    fun `while a button is at work both are disabled, and it says so`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView { aSpiralStartState(phase = StartPhase.Starting, flow = StartFlow.SignIn) }
        button(SpiralStrings.screen_start_sign_in)
            .assertIsNotEnabled()
            .assert(hasStateDescription(activity!!.getString(CommonStrings.common_loading)))
        button(R.string.screen_create_account_title)
            .assertIsNotEnabled()
            .assert(!SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun `back from the page the buttons work`() = runAndroidComposeUiTest<ComponentActivity> {
        setStartView { aSpiralStartState(phase = StartPhase.Returned, flow = StartFlow.SignIn) }
        button(SpiralStrings.screen_start_sign_in).assertIsEnabled()
        button(R.string.screen_create_account_title).assertIsEnabled()
    }

    @Test
    fun `the page's address is opened once, after the presenter knows`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = mutableListOf<SpiralStartEvent>()
        val details = OAuthDetails("https://auth.example")
        var state by mutableStateOf(aSpiralStartState())
        val opened = mutableListOf<OAuthDetails>()
        setStartView(onOAuthDetails = {
            assertThat(events.last()).isEqualTo(SpiralStartEvent.WebOpened)
            opened.add(it)
        }) { state }
        state = aSpiralStartState(
            phase = StartPhase.Starting,
            loginModeState = aLoginModeState(AsyncData.Success(LoginMode.OAuth(details))),
            eventSink = {
                events.add(it)
                if (it == SpiralStartEvent.ClearError) state = aSpiralStartState(phase = StartPhase.WebOpen)
            },
        )
        waitForIdle()
        assertThat(opened).containsExactly(details)
        assertThat(events.filter { it != SpiralStartEvent.Resumed }).containsExactly(SpiralStartEvent.WebOpened, SpiralStartEvent.ClearError).inOrder()
    }

    @Test
    fun `an error is Element's dialog`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralStartEvent>()
        setStartView {
            aSpiralStartState(
                loginModeState = aLoginModeState(AsyncData.Failure(AN_EXCEPTION)),
                eventSink = events.ignoringResumed(),
            )
        }
        onNodeWithText(activity!!.getString(CommonStrings.error_unknown)).assertIsDisplayed()
        clickOn(CommonStrings.action_ok)
        events.assertSingle(SpiralStartEvent.ClearError)
    }

    @Test
    fun `another error of the server is still Element's dialog`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralStartEvent>()
        setStartView {
            aSpiralStartState(
                flow = StartFlow.SignIn,
                loginModeState = aLoginModeState(AsyncData.Failure(ChangeServerError.UnsupportedServer)),
                eventSink = events.ignoringResumed(),
            )
        }
        button(SpiralStrings.screen_start_no_connection).assertDoesNotExist()
        clickOn(CommonStrings.action_ok)
        events.assertSingle(SpiralStartEvent.ClearError)
    }

    @Test
    fun `a server that gives no answer says so and offers Try again`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralStartEvent>()
        setStartView {
            aSpiralStartState(
                flow = StartFlow.SignIn,
                loginModeState = aLoginModeState(AsyncData.Failure(ChangeServerError.InvalidServer)),
                eventSink = events.ignoringResumed(),
            )
        }
        button(SpiralStrings.screen_start_no_connection).assertExists()
        onNodeWithText(activity!!.getString(R.string.screen_change_server_error_invalid_homeserver)).assertDoesNotExist()
        button(SpiralStrings.screen_start_no_connection_try_again).performClick()
        button(CommonStrings.action_cancel).performClick()
        events.assertList(listOf(SpiralStartEvent.TryAgain, SpiralStartEvent.ClearError))
    }

    @Test
    fun `another invitation asks, and each answer is the person's`() {
        listOf(SpiralStrings.screen_start_invite_replace_open to SpiralStartEvent.OpenOfferedInvite).plus(
            SpiralStrings.screen_start_invite_replace_keep to SpiralStartEvent.KeepCurrentInvite
        ).forEach { (button, event) ->
            runAndroidComposeUiTest<ComponentActivity> {
                val events = EventsRecorder<SpiralStartEvent>()
                setStartView {
                    aSpiralStartState(
                        invite = aStartInvitePerson(),
                        offeredInvite = aStartInvitePerson(name = "Bob"),
                        eventSink = events.ignoringResumed(),
                    )
                }
                onNodeWithText(activity!!.getString(SpiralStrings.screen_start_invite_replace_title, "Bob")).assertIsDisplayed()
                clickOn(button)
                events.assertSingle(event)
            }
        }
    }

    @Test
    fun `with no invitation yet, the question replaces nothing and says so`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralStartEvent>()
        setStartView {
            aSpiralStartState(
                phase = StartPhase.Returned,
                flow = StartFlow.Register,
                offeredInvite = StartInvite.Campaign,
                eventSink = events.ignoringResumed(),
            )
        }
        onNodeWithText(activity!!.getString(SpiralStrings.screen_start_invite_offer_title_unnamed)).assertIsDisplayed()
        onNodeWithText(activity!!.getString(SpiralStrings.screen_start_invite_offer_message)).assertIsDisplayed()
        clickOn(CommonStrings.action_not_now)
        events.assertSingle(SpiralStartEvent.KeepCurrentInvite)
    }

    @Test
    fun `the exchange is the logo alone`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView { aSpiralStartState(phase = StartPhase.Exchanging) }
        assertOnlyLogo(true)
    }

    @Test
    fun `the start is drawn until the page covers it, and the logo when the page goes`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        val events = mutableListOf<SpiralStartEvent>()
        val owner = runOnUiThread { TestOwner(Lifecycle.State.RESUMED) }
        var phase by mutableStateOf(StartPhase.Starting)
        setStartView(lifecycleOwner = owner) { aSpiralStartState(phase = phase, flow = StartFlow.SignIn, eventSink = events::add) }
        mainClock.advanceTimeBy(100)
        phase = StartPhase.WebOpen
        mainClock.advanceTimeBy(100)
        assertOnlyLogo(false)

        moveTo(owner, Lifecycle.State.CREATED)
        mainClock.advanceTimeBy(8000)
        events.clear()
        moveTo(owner, Lifecycle.State.STARTED)
        assertOnlyLogo(true)
        assertThat(events).isEmpty()
        moveTo(owner, Lifecycle.State.RESUMED)
        mainClock.advanceTimeBy(100)
        assertThat(events).containsExactly(SpiralStartEvent.Resumed)
        assertOnlyLogo(true)

        phase = StartPhase.Returned
        waitForIdle()
        mainClock.advanceTimeBy(100)
        assertOnlyLogo(false)
    }

    @Test
    fun `a page that never came in front is given up`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        val events = mutableListOf<SpiralStartEvent>()
        var phase by mutableStateOf(StartPhase.Starting)
        setStartView { aSpiralStartState(phase = phase, flow = StartFlow.SignIn, eventSink = events::add) }
        mainClock.advanceTimeBy(100)
        events.clear()
        phase = StartPhase.WebOpen
        mainClock.advanceTimeBy(4800)
        assertThat(events).isEmpty()
        mainClock.advanceTimeBy(400)
        assertThat(events).containsExactly(SpiralStartEvent.Resumed)
    }

    @Test
    fun `another screen, and Back, are told of, and an activity that Android takes away behind the page is not`() {
        fun left(activity: ComponentActivity) = runAndroidComposeUiTest<ComponentActivity> {
            mainClock.autoAdvance = false
            val events = mutableListOf<SpiralStartEvent>()
            var isShown by mutableStateOf(true)
            setContent {
                CompositionLocalProvider(LocalActivity provides activity) {
                    if (isShown) {
                        SpiralStartView(
                            state = aSpiralStartState(phase = StartPhase.WebOpen, eventSink = events::add),
                            onOAuthDetails = EnsureNeverCalledWithParam(),
                            onLearnMoreClick = EnsureNeverCalled(),
                            onDeveloperSettingsClick = EnsureNeverCalled(),
                        )
                    }
                }
            }
            mainClock.advanceTimeByFrame()
            isShown = false
            waitForIdle()
            mainClock.advanceTimeByFrame()
            assertThat(SpiralStartEvent.Left in events).isEqualTo(activity.isFinishing || activity.lifecycle.currentState == Lifecycle.State.STARTED)
        }
        left(Robolectric.buildActivity(ComponentActivity::class.java).create().start().get())
        left(Robolectric.buildActivity(ComponentActivity::class.java).create().get().apply { finish() })
        left(Robolectric.buildActivity(ComponentActivity::class.java).create().get())
    }

    @Test
    fun `a screen that is made anew behind the page is the logo from its first frame`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView { aSpiralStartState(phase = StartPhase.WebOpen) }
        assertOnlyLogo(true)
    }

    @Test
    fun `a screen reader has one heading for the story, and changes its slide`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView { aSpiralStartState() }
        StartSlide.entries.forEachIndexed { index, slide ->
            story(index)
                .assert(isHeading())
                .assert(
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.ContentDescription,
                        listOf("${activity!!.getString(slide.title)}\n${activity!!.getString(slide.subtitle)}"),
                    )
                )
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(index.toFloat(), 0f..3f, 2)))
            // The words are in the description, once
            onNodeWithText(activity!!.getString(slide.title)).assertDoesNotExist()
            if (index < 3) {
                story(index).performSemanticsAction(SemanticsActions.SetProgress) { it(index + 1f) }
                mainClock.advanceTimeBy(600)
            }
        }
        // It has an end, where a tap wraps
        story(3).performSemanticsAction(SemanticsActions.SetProgress) { it(9f) }
        mainClock.advanceTimeBy(600)
        story(3).assertExists()
    }

    @Test
    fun `nothing moves with the slides`() {
        listOf(1f, 2f).forEach { fontScale -> assertNothingMoves(fontScale) }
    }

    @Test
    @Config(qualifiers = "uk-w320dp-h568dp")
    fun `nothing moves with the slides on a small screen in another language`() {
        listOf(1f, 2f).forEach { fontScale -> assertNothingMoves(fontScale) }
    }

    private fun assertNothingMoves(fontScale: Float) = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView(fontScale = fontScale) { aSpiralStartState(invite = aStartInvitePerson()) }
        val places = StartSlide.entries.indices.map { index ->
            val place = story(index).getUnclippedBoundsInRoot() to button(SpiralStrings.screen_start_sign_in).getUnclippedBoundsInRoot()
            if (index < 3) {
                story(index).performSemanticsAction(SemanticsActions.SetProgress) { it(index + 1f) }
                mainClock.advanceTimeBy(600)
            }
            place
        }
        assertThat(places.toSet()).hasSize(1)
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp")
    fun `what does not fit is scrolled to`() = runAndroidComposeUiTest<ComponentActivity> {
        setStartView(fontScale = 2f) { aSpiralStartState() }
        button(SpiralStrings.screen_start_sign_in).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a tap goes on at the trailing side and back at the leading one`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView { aSpiralStartState() }
        tapStory(0, x = 0.9f)
        tapStory(1, x = 0.4f)
        tapStory(2, x = 0.1f)
        tapStory(1, x = 0.1f)
        tapStory(0, x = 0.1f)
        tapStory(3, x = 0.9f)
        story(0).assertExists()
    }

    @Test
    fun `a tap is mirrored in a right-to-left language`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView(layoutDirection = LayoutDirection.Rtl) { aSpiralStartState() }
        tapStory(0, x = 0.1f)
        tapStory(1, x = 0.9f)
        story(0).assertExists()
    }

    @Test
    fun `the arrows of a keyboard change the slide, and its focus stops the time`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView { aSpiralStartState() }
        story(0).requestFocus()
        mainClock.advanceTimeBy(20_000)
        story(0).performKeyInput { pressKey(Key.DirectionRight) }
        mainClock.advanceTimeBy(600)
        story(1).performKeyInput { pressKey(Key.DirectionLeft) }
        mainClock.advanceTimeBy(600)
        story(0).assertExists()
    }

    @Test
    fun `a slide moves on after 4 s, and wraps`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView { aSpiralStartState() }
        mainClock.advanceTimeBy(3500)
        story(0).assertExists()
        repeat(4) { index ->
            mainClock.advanceTimeUntil(timeoutMillis = 5000) { onAllStories(index + 1) }
        }
        story(0).assertExists()
    }

    @Test
    fun `a hold stops the time, and is no tap`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        setStartView { aSpiralStartState() }
        story(0).performTouchInput { down(center) }
        mainClock.advanceTimeBy(20_000)
        story(0).performTouchInput { up() }
        mainClock.advanceTimeBy(600)
        story(0).assertExists()
    }

    @Test
    fun `nothing moves by itself when animations are removed, and when the screen is not in front`() = runAndroidComposeUiTest<ComponentActivity> {
        mainClock.autoAdvance = false
        val owner = runOnUiThread { TestOwner(Lifecycle.State.STARTED) }
        setStartView(lifecycleOwner = owner) { aSpiralStartState() }
        mainClock.advanceTimeBy(20_000)
        story(0).assertExists()
        Settings.Global.putFloat(activity!!.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        moveTo(owner, Lifecycle.State.RESUMED)
        mainClock.advanceTimeBy(20_000)
        story(0).assertExists()
        moveTo(owner, Lifecycle.State.STARTED)
        Settings.Global.putFloat(activity!!.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        moveTo(owner, Lifecycle.State.RESUMED)
        mainClock.advanceTimeBy(5000)
        story(1).assertExists()
    }

    @Test
    fun `the invitation says who invites`() = runAndroidComposeUiTest<ComponentActivity> {
        var invite by mutableStateOf<StartInvite?>(StartInvite.Campaign)
        setStartView { aSpiralStartState(invite = invite) }
        // One element, the avatar is not read
        onNodeWithText(activity!!.getString(SpiralStrings.screen_start_invited)).assertIsDisplayed()
            .assert(SemanticsMatcher("has two texts") { it.config[SemanticsProperties.Text].size == 2 })
        invite = aStartInvitePerson("Alice")
        onNodeWithText(activity!!.getString(SpiralStrings.screen_start_invited_by, "Alice")).assertIsDisplayed()
            .assert(SemanticsMatcher("has two texts") { it.config[SemanticsProperties.Text].size == 2 })
        invite = null
        onNodeWithText(activity!!.getString(SpiralStrings.screen_start_invited_by, "Alice")).assertDoesNotExist()
    }

    @Test
    fun `an age that couldn't be checked says so and offers Try again`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralStartEvent>()
        setStartView { aSpiralStartState(flow = StartFlow.Register, isAgeUnknown = true, eventSink = events.ignoringResumed()) }
        button(SpiralStrings.screen_age_check_failed).assertExists()
        button(SpiralStrings.screen_age_check_try_again).performClick()
        button(CommonStrings.action_cancel).performClick()
        events.assertList(listOf(SpiralStartEvent.TryAgeCheckAgain, SpiralStartEvent.ClearError))
    }

    @Test
    fun `the developer settings are there only when they are to be`() = runAndroidComposeUiTest<ComponentActivity> {
        var isShown by mutableStateOf(true)
        ensureCalledOnce { callback ->
            setStartView(onDeveloperSettingsClick = callback) { aSpiralStartState(showDeveloperSettings = isShown) }
            onNodeWithContentDescription(activity!!.getString(CommonStrings.common_developer_options)).performClick()
        }
        isShown = false
        onNodeWithContentDescription(activity!!.getString(CommonStrings.common_developer_options)).assertDoesNotExist()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setStartView(
        fontScale: Float = 1f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        lifecycleOwner: LifecycleOwner? = null,
        onOAuthDetails: (OAuthDetails) -> Unit = EnsureNeverCalledWithParam(),
        onDeveloperSettingsClick: () -> Unit = EnsureNeverCalled(),
        state: () -> SpiralStartState,
    ) {
        setContent {
            val owner = lifecycleOwner ?: LocalLifecycleOwner.current
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
                LocalLayoutDirection provides layoutDirection,
                LocalLifecycleOwner provides owner,
            ) {
                SpiralStartView(
                    state = state(),
                    onOAuthDetails = onOAuthDetails,
                    onLearnMoreClick = EnsureNeverCalled(),
                    onDeveloperSettingsClick = onDeveloperSettingsClick,
                )
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.button(text: Int) = onNodeWithText(activity!!.getString(text))

    private fun AndroidComposeUiTest<ComponentActivity>.position(index: Int) =
        activity!!.getString(SpiralStrings.a11y_start_slides_position, index % 4 + 1, 4)

    private fun AndroidComposeUiTest<ComponentActivity>.story(index: Int) = onNode(hasStateDescription(position(index)))

    private fun AndroidComposeUiTest<ComponentActivity>.onAllStories(index: Int) =
        onAllNodes(hasStateDescription(position(index))).fetchSemanticsNodes().isNotEmpty()

    private fun AndroidComposeUiTest<ComponentActivity>.tapStory(index: Int, x: Float) {
        story(index).performTouchInput {
            down(Offset(width * x, height / 2f))
            advanceEventTime(50)
            up()
        }
        mainClock.advanceTimeBy(600)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertOnlyLogo(isLogo: Boolean) {
        val logo = onNodeWithContentDescription(activity!!.getString(CommonStrings.common_loading))
        val signIn = button(SpiralStrings.screen_start_sign_in)
        if (isLogo) {
            logo.assertExists()
            signIn.assertDoesNotExist()
        } else {
            logo.assertDoesNotExist()
            signIn.assertExists()
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.moveTo(owner: TestOwner, state: Lifecycle.State) {
        runOnUiThread { owner.registry.currentState = state }
        waitForIdle()
        mainClock.advanceTimeByFrame()
    }

    private fun EventsRecorder<SpiralStartEvent>.ignoringResumed(): (SpiralStartEvent) -> Unit = { if (it != SpiralStartEvent.Resumed) invoke(it) }
}

private class TestOwner(state: Lifecycle.State) : LifecycleOwner {
    val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = state }
    override val lifecycle: Lifecycle = registry
}
