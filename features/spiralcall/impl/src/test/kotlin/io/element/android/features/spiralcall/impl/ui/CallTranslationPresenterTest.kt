/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallMembership
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.DerivationInputs
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.derive
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.language.aLanguageOffer
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.features.spiralcall.impl.session.ShownCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslateMenuItem
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import io.element.android.libraries.matrix.test.spiral.calls.aTranslationOption
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The call screen's 文A button, its menu, the language page and the capsule (W8 § 7.2–7.4) as the presenter gives them. */
@OptIn(ExperimentalCoroutinesApi::class)
class CallTranslationPresenterTest {
    private val registry = FakeCallRegistry()
    private val languages = FakeCallLanguages()
    private val assistant = FakeOwnAssistant()

    @Test
    fun `the button is there only while Rust says so, and goes with the call`() = runTest {
        assertThat(shown(aCallTranslationState(isButtonVisible = false, menu = MENU)).translate).isNull()
        assertThat(shown(translation = null).translate).isNull()
        assertThat(shown(aCallTranslationState(isButtonVisible = true, menu = MENU)).translate).isNotNull()
        val ended = shown(aCallTranslationState(isButtonVisible = true, menu = MENU), end = CallEnd.RemoteEnded, capsule = AVAILABLE)
        assertThat(ended.translate).isNull()
        assertThat(ended.capsule).isNull()
    }

    @Test
    fun `the menu is Rust's, in its order, with names, and without what needs one's own assistant while there is none`() = runTest {
        languages.offer.value = aLanguageOffer()
        val translation = aCallTranslationState(
            playingLanguage = "uk",
            isButtonVisible = true,
            hasNewLanguage = true,
            options = listOf(
                aTranslationOption("uk", covered = 1, needed = 2, producers = listOf(HELPER), owners = listOf(BOHDAN)),
                aTranslationOption("en", isYours = true),
                aTranslationOption("de", producers = listOf(HELPER)),
            ),
            menu = MENU,
        )
        val button = checkNotNull(shown(translation).translate)
        assertThat(button.listening?.chip).isEqualTo("UA")
        assertThat(button.hasNewLanguage).isTrue()
        val rows = listOf(
            TranslateMenuRow.Original(isSelected = false),
            TranslateMenuRow.Track(label("uk", "Ukrainian"), isSelected = true, TrackMaker.Free("Bohdan", covered = 1, needed = 2, isPartial = true)),
            TranslateMenuRow.Track(label("en", "English"), isSelected = false, TrackMaker.YourAssistant),
            TranslateMenuRow.Track(label("de", "German"), isSelected = false, TrackMaker.Free(null, covered = 1, needed = 1, isPartial = false)),
        )
        assertThat(button.menu.dropLast(1)).containsExactlyElementsIn(rows).inOrder()
        assertThat(button.menu.last()).isInstanceOf(TranslateMenuRow.SpokenLanguage::class.java)

        val withAssistant = checkNotNull(shown(translation, assistant = assistant).translate).menu
        assertThat(withAssistant.map { it::class }).containsExactly(
            TranslateMenuRow.Original::class,
            TranslateMenuRow.Track::class,
            TranslateMenuRow.Track::class,
            TranslateMenuRow.Track::class,
            TranslateMenuRow.Stopped::class,
            TranslateMenuRow.Own::class,
            TranslateMenuRow.SpokenLanguage::class,
        ).inOrder()
    }

    @Test
    fun `I speak offers the first four of the page's five`() = runTest {
        languages.offer.value = aLanguageOffer()
        assertThat(aLanguageOffer().suggested).hasSize(5)
        val menu = checkNotNull(shown(aCallTranslationState(isButtonVisible = true, menu = MENU)).translate).menu
        val spoken = menu.filterIsInstance<TranslateMenuRow.SpokenLanguage>().single()
        assertThat(spoken.likely.map { it.code }).containsExactly("uk", "en", "pl", "de").inOrder()
    }

    // Review (V5, B10): whose names a 1:1 call reads, and what the capsule does without them
    @Test
    fun `a 1-1 call reads the room's members once an assistant is in it, not before`() = runTest {
        registry.put(connected(translation = null))
        val reads = mutableListOf<String>()
        presenter(members = { _, room -> flowOf(PROFILES).also { reads += room.value } }).test {
            consumeItemsUntilTimeout()
            assertThat(reads).isEmpty()
            registry.put(connected(translation = null, withAssistant = true))
            consumeItemsUntilTimeout()
            assertThat(reads).hasSize(1)
            // Nor is it read again for the button or the capsule
            registry.put(connected(aCallTranslationState(isButtonVisible = true, menu = MENU), AVAILABLE, withAssistant = true))
            consumeItemsUntilTimeout()
            assertThat(reads).hasSize(1)
        }
    }

    @Test
    fun `the capsule waits a moment for the name of whom it is about`() = runTest {
        val profiles = MutableSharedFlow<Map<String, MemberProfile>>()
        registry.put(connected(aCallTranslationState(isButtonVisible = true), AVAILABLE))
        presenter(members = { _, _ -> profiles }).test {
            runCurrent()
            assertThat(expectMostRecentItem().capsule).isNull()
            profiles.emit(PROFILES)
            runCurrent()
            assertThat(expectMostRecentItem().capsule?.owner).isEqualTo("Bohdan")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a name that doesn't come is left out, and doesn't come in later under the words`() = runTest {
        val profiles = MutableSharedFlow<Map<String, MemberProfile>>()
        registry.put(connected(aCallTranslationState(isButtonVisible = true), AVAILABLE))
        presenter(members = { _, _ -> profiles }).test {
            runCurrent()
            advanceTimeBy(CAPSULE_NAME_WAIT_MS + 1)
            val unnamed = checkNotNull(expectMostRecentItem().capsule)
            assertThat(unnamed.owner).isNull()
            assertThat(unnamed.agent).isEqualTo(CapsuleAgent(HELPER, null, null))
            profiles.emit(PROFILES)
            runCurrent()
            registry.put(connected(aCallTranslationState(isButtonVisible = true, hasNewLanguage = true), AVAILABLE))
            runCurrent()
            assertThat(expectMostRecentItem().capsule).isEqualTo(unnamed)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the menu names an owner only once they are read`() = runTest {
        val option = aTranslationOption("uk", producers = listOf(HELPER), owners = listOf("@stranger:spiral.test"))
        val menu = checkNotNull(shown(aCallTranslationState(isButtonVisible = true, options = listOf(option), menu = MENU)).translate).menu
        assertThat(menu.filterIsInstance<TranslateMenuRow.Track>().first().maker).isEqualTo(TrackMaker.Free(null, 1, 1, isPartial = false))
    }

    @Test
    fun `a choice, the menu shown, and what needs the assistant each go where they belong`() = runTest {
        registry.put(connected(aCallTranslationState(isButtonVisible = true, menu = MENU)))
        presenter(assistant).test {
            val state = awaitItem()
            state.eventSink(CallScreenEvent.TranslateMenuShown)
            state.eventSink(CallScreenEvent.Listen("uk"))
            state.eventSink(CallScreenEvent.Listen(null))
            state.eventSink(CallScreenEvent.OpenOwnAssistant)
            state.eventSink(CallScreenEvent.ContinueTranslation("pl"))
            assertThat(registry.translations).containsExactly("$CALL: seen", "$CALL: listen uk", "$CALL: listen null").inOrder()
            assertThat(assistant.asked).containsExactly("open", "continue pl").inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `other language opens the page, a pick is the person's language and closes it, and so does leaving it`() = runTest {
        languages.offer.value = aLanguageOffer()
        registry.put(connected(aCallTranslationState(isButtonVisible = true, menu = MENU)))
        presenter().test {
            var state = consumeItemsUntilTimeout().last()
            assertThat(state.spokenLanguages).isNull()
            state.eventSink(CallScreenEvent.ShowSpokenLanguages)
            state = consumeItemsUntilTimeout().last()
            assertThat(state.spokenLanguages).isEqualTo(SpokenLanguagePageState(aLanguageOffer(), isFailed = false))
            state.eventSink(CallScreenEvent.Speak("pl"))
            state = consumeItemsUntilTimeout().last()
            assertThat(state.spokenLanguages).isNull()
            assertThat(languages.picked).containsExactly("pl")

            state.eventSink(CallScreenEvent.ShowSpokenLanguages)
            state = consumeItemsUntilTimeout().last()
            state.eventSink(CallScreenEvent.DismissSpokenLanguages)
            assertThat(consumeItemsUntilTimeout().last().spokenLanguages).isNull()
            assertThat(languages.picked).hasSize(1)
        }
    }

    @Test
    fun `with no catalog the page reads it, says a failure, and reads it again at Retry`() = runTest {
        val reads = mutableListOf<CompletableDeferred<Boolean>>()
        val languages = FakeCallLanguages(load = { CompletableDeferred<Boolean>().also { reads += it }.await() })
        registry.put(connected(aCallTranslationState(isButtonVisible = true, menu = MENU)))
        presenter(languages = languages).test {
            val state = consumeItemsUntilTimeout().last()
            assertThat(reads).isEmpty()
            state.eventSink(CallScreenEvent.ShowSpokenLanguages)
            assertThat(consumeItemsUntilTimeout().last().spokenLanguages).isEqualTo(SpokenLanguagePageState(offer = null, isFailed = false))
            reads.single().complete(false)
            assertThat(consumeItemsUntilTimeout().last().spokenLanguages?.isFailed).isTrue()
            state.eventSink(CallScreenEvent.RetryLanguages)
            assertThat(consumeItemsUntilTimeout().last().spokenLanguages?.isFailed).isFalse()
            languages.offer.value = aLanguageOffer()
            reads.last().complete(true)
            assertThat(consumeItemsUntilTimeout().last().spokenLanguages).isEqualTo(SpokenLanguagePageState(aLanguageOffer(), isFailed = false))
            assertThat(reads).hasSize(2)
        }
    }

    @Test
    fun `the capsule names whose assistant it is and what can be done, which is nothing where one's own would do it`() = runTest {
        val translation = aCallTranslationState(isButtonVisible = true, menu = MENU)
        val available = checkNotNull(shown(translation, capsule = AVAILABLE).capsule)
        assertThat(available.owner).isEqualTo("Bohdan")
        assertThat(available.agent).isEqualTo(CapsuleAgent(HELPER, "Helper", "mxc://h/helper"))
        assertThat(available.action).isEqualTo(CapsuleAction.Listen)
        assertThat(available.canOpen).isFalse()

        val stopped = SpiralCapsuleEvent.Stopped("pl", HELPER, null, SpiralCapsuleEvent.Stopped.Reason.Limit)
        assertThat(shown(translation, capsule = stopped).capsule?.action).isNull()
        val withAssistant = checkNotNull(shown(translation, capsule = stopped, assistant = assistant).capsule)
        assertThat(withAssistant.action).isEqualTo(CapsuleAction.Continue)
        assertThat(withAssistant.canOpen).isTrue()
        // Its assistants aren't read yet: the menu's «Continue» waits, and so does this one
        assertThat(withAssistant.isActionEnabled).isFalse()

        assertThat(shown(translation, capsule = SpiralCapsuleEvent.ToolSwitchedOn("uk")).capsule?.action).isNull()
        val own = checkNotNull(shown(translation, capsule = SpiralCapsuleEvent.OwnTranslating("uk", listOf(BOHDAN))).capsule)
        assertThat(own.speakers).containsExactly("Bohdan")
        assertThat(own.agent).isNull()
        assertThat(shown(translation, capsule = translatingYou(isConfirmation = false)).capsule?.action).isEqualTo(CapsuleAction.Change)
        assertThat(shown(translation, capsule = translatingYou(isConfirmation = true)).capsule?.action).isNull()
    }

    @Test
    fun `the capsule's button does its one thing and lets the next event show, an old one nothing`() = runTest {
        val cases = mapOf(
            AVAILABLE to listOf("listen uk"),
            SpiralCapsuleEvent.Stopped("pl", HELPER, null, SpiralCapsuleEvent.Stopped.Reason.Owner) to listOf("continue pl"),
            SpiralCapsuleEvent.ToolSwitchedOn("uk") to listOf("undo"),
            translatingYou(isConfirmation = false) to emptyList(),
        )
        for ((event, done) in cases) {
            registry.translations.clear()
            assistant.asked.clear()
            registry.put(connected(aCallTranslationState(isButtonVisible = true, menu = MENU), event))
            presenter(assistant).test {
                val state = consumeItemsUntilTimeout().last()
                state.eventSink(CallScreenEvent.RunCapsuleAction(EVENT_ID - 1))
                assertThat(registry.translations).isEmpty()
                state.eventSink(CallScreenEvent.RunCapsuleAction(EVENT_ID))
                val asked = registry.translations.map { it.removePrefix("$CALL: ") } + assistant.asked
                assertThat(asked).containsExactlyElementsIn(listOf("done $EVENT_ID") + done)
                val opensPage = event is SpiralCapsuleEvent.TranslatingYou
                assertThat(consumeItemsUntilTimeout().lastOrNull()?.spokenLanguages != null).isEqualTo(opensPage)
            }
        }
    }

    @Test
    fun `a 1-1 peer is marked with the language they are heard in, a group's people on their seats`() = runTest {
        val translation = aCallTranslationState(isButtonVisible = true, heardIn = mapOf(MIRA to "uk"))
        assertThat(shown(translation).heardIn?.chip).isEqualTo("UA")
        assertThat(shown(aCallTranslationState(isButtonVisible = true)).heardIn).isNull()

        val group = shown(translation, scope = CallScope.GROUP)
        assertThat(group.heardIn).isNull()
        val seats = checkNotNull(group.group).let { listOfNotNull(it.stage) + it.strip }
        assertThat(seats.associate { it.userId to it.heardIn?.code }).containsExactly(MIRA, "uk", ME, null)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.shown(
        translation: SpiralCallTranslationState?,
        capsule: SpiralCapsuleEvent? = null,
        end: CallEnd? = null,
        scope: CallScope = CallScope.DIRECT,
        assistant: OwnAssistant? = null,
    ): CallScreenState {
        registry.put(connected(translation, capsule, end), scope = scope)
        lateinit var state: CallScreenState
        presenter(assistant).test {
            // Short of the end's linger
            runCurrent()
            state = expectMostRecentItem()
            cancelAndIgnoreRemainingEvents()
        }
        return state
    }

    private fun connected(
        translation: SpiralCallTranslationState?,
        capsule: SpiralCapsuleEvent? = null,
        end: CallEnd? = null,
        withAssistant: Boolean = false,
    ) = CallSessionState.INITIAL.copy(
        state = CallState.CONNECTED,
        end = end,
        connectedAtMs = 0,
        derived = derive(
            DerivationInputs(
                memberships = listOfNotNull(
                    CallMembership(ME, "PHONE", "$ME:PHONE"),
                    CallMembership(MIRA, "PIXEL", "$MIRA:PIXEL"),
                    CallMembership(HELPER, "AGENT", "$HELPER:AGENT").takeIf { withAssistant },
                ),
                transportParticipants = listOfNotNull(
                    TransportParticipant("$MIRA:PIXEL"),
                    TransportParticipant("$HELPER:AGENT", isAgent = true).takeIf { withAssistant },
                ),
                transportLocalIdentity = "$ME:PHONE",
                ownIdentity = "$ME:PHONE",
                agents = setOfNotNull(HELPER.takeIf { withAssistant }),
            )
        ),
        translation = translation,
        capsule = capsule?.let { ShownCapsuleEvent(EVENT_ID, it) },
    )

    private fun presenter(
        assistant: OwnAssistant? = null,
        languages: FakeCallLanguages = this.languages,
        members: CallMembers = CallMembers { _, _ -> flowOf(PROFILES) },
    ) = CallScreenPresenter(
        callId = MutableStateFlow(CALL),
        startAlert = MutableStateFlow(null),
        registry = registry,
        audio = FakeCallAudio(CallLog()),
        clock = { 0L },
        hasCameraPermission = { true },
        onEndWhileStarting = {},
        members = members,
        languages = languages,
        assistant = assistant,
    )

    private class FakeOwnAssistant : OwnAssistant {
        val asked = mutableListOf<String>()

        override fun open() {
            asked += "open"
        }

        override fun continueTranslation(language: String) {
            asked += "continue $language"
        }

        override fun undoTool() {
            asked += "undo"
        }
    }

    private companion object {
        const val CALL = PRESENTER_CALL
        const val EVENT_ID = 7L
        const val ME = "@me:spiral.test"
        const val MIRA = "@mira:spiral.test"
        const val BOHDAN = "@bohdan:spiral.test"
        const val HELPER = "@assistant-bohdan:spiral.test"
        val PROFILES = mapOf(BOHDAN to MemberProfile("Bohdan Kovalenko", null), HELPER to MemberProfile("Helper", "mxc://h/helper"))
        val AVAILABLE = SpiralCapsuleEvent.Available("uk", HELPER, BOHDAN)
        val MENU = listOf(
            SpiralTranslateMenuItem.Original(isSelected = false),
            SpiralTranslateMenuItem.Track("uk", isSelected = true),
            SpiralTranslateMenuItem.Track("en", isSelected = false),
            SpiralTranslateMenuItem.Track("de", isSelected = false),
            SpiralTranslateMenuItem.Stopped("pl", canContinue = false),
            SpiralTranslateMenuItem.Own(isRunning = false),
            SpiralTranslateMenuItem.SpokenLanguage("uk"),
        )

        fun label(code: String, name: String) = LanguageLabel(code, if (code == "uk") "UA" else code.uppercase(), name)

        fun translatingYou(isConfirmation: Boolean) = SpiralCapsuleEvent.TranslatingYou("uk", HELPER, BOHDAN, isConfirmation)
    }
}
