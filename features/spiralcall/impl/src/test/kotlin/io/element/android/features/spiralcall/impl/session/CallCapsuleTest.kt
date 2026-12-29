/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallTranslation
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The capsule's queue and what it counts as said (W8 § 7.4; the Rust rules it asks have their vectors in the SDK). */
@OptIn(ExperimentalCoroutinesApi::class)
class CallCapsuleTest {
    private val translation = FakeSpiralCallTranslation()
    private var changes = 0

    @Test
    fun `events show one at a time, five seconds each, in the order they came`() = runTest {
        val capsule = capsule()
        capsule.follow(listOf(AVAILABLE, STOPPED, OWN))
        assertThat(capsule.shown?.event).isEqualTo(AVAILABLE)
        advanceTimeBy(CAPSULE_DURATION.inWholeMilliseconds)
        assertThat(capsule.shown?.event).isEqualTo(AVAILABLE)
        runCurrent()
        assertThat(capsule.shown?.event).isEqualTo(STOPPED)
        assertThat(changes).isEqualTo(1)
        advanceTimeBy(5_001)
        assertThat(capsule.shown?.event).isEqualTo(OWN)
        advanceTimeBy(5_001)
        assertThat(capsule.shown).isNull()
        assertThat(changes).isEqualTo(3)
    }

    @Test
    fun `an event that shows or waits isn't taken again, and one that is over is`() = runTest {
        val capsule = capsule()
        capsule.follow(listOf(AVAILABLE, STOPPED, AVAILABLE, STOPPED))
        advanceTimeBy(10_002)
        assertThat(capsule.shown).isNull()
        capsule.follow(listOf(AVAILABLE))
        val again = checkNotNull(capsule.shown)
        assertThat(again.event).isEqualTo(AVAILABLE)
        assertThat(again.id).isEqualTo(3)
    }

    @Test
    fun `its button brings the next one, with five seconds of its own, and an old button does nothing`() = runTest {
        val capsule = capsule()
        capsule.follow(listOf(AVAILABLE, STOPPED))
        advanceTimeBy(4_000)
        val first = checkNotNull(capsule.shown).id
        capsule.done(first)
        assertThat(capsule.shown?.event).isEqualTo(STOPPED)
        capsule.done(first)
        assertThat(capsule.shown?.event).isEqualTo(STOPPED)
        advanceTimeBy(4_999)
        assertThat(capsule.shown?.event).isEqualTo(STOPPED)
        advanceTimeBy(2)
        assertThat(capsule.shown).isNull()
    }

    @Test
    fun `a language the person picked meanwhile isn't offered any more, shown or waiting`() = runTest {
        val capsule = capsule()
        capsule.follow(listOf(STOPPED, AVAILABLE))
        capsule.follow(emptyList(), choice = "uk")
        assertThat(capsule.shown?.event).isEqualTo(STOPPED)
        advanceTimeBy(5_001)
        assertThat(capsule.shown).isNull()

        capsule.follow(listOf(AVAILABLE))
        capsule.follow(emptyList(), choice = "uk")
        assertThat(capsule.shown).isNull()
    }

    @Test
    fun `what Rust calls stale goes, shown or waiting`() = runTest {
        val capsule = capsule()
        capsule.follow(listOf(STOPPED, OWN))
        translation.staleness = { it == STOPPED }
        capsule.follow(emptyList())
        assertThat(capsule.shown?.event).isEqualTo(OWN)
    }

    @Test
    fun `what comes while nobody sees the call isn't told later, and leaving it empties the capsule`() = runTest {
        val capsule = capsule()
        capsule.follow(listOf(AVAILABLE, STOPPED))
        capsule.setSeen(false)
        assertThat(capsule.shown).isNull()
        capsule.follow(listOf(OWN))
        capsule.setSeen(true)
        capsule.follow(emptyList())
        assertThat(capsule.shown).isNull()
    }

    @Test
    fun `that somebody translates you is said once the call is connected, and counts once it was seen`() = runTest {
        translation.spokenLanguage = { announced -> you("uk").takeIf { announced == null } }
        val capsule = capsule()
        capsule.follow(emptyList(), isConnected = false)
        assertThat(capsule.shown).isNull()
        // Behind another event, and the person leaves before its turn: it is told when they are back
        capsule.follow(listOf(STOPPED))
        capsule.follow(emptyList())
        capsule.setSeen(false)
        capsule.follow(emptyList())
        capsule.setSeen(true)
        capsule.follow(emptyList())
        assertThat(capsule.shown?.event).isEqualTo(you("uk"))
        advanceTimeBy(5_001)
        capsule.follow(emptyList())
        assertThat(capsule.shown).isNull()
    }

    @Test
    fun `a pick is confirmed while somebody translates you, and not later when somebody starts again`() = runTest {
        val asked = mutableListOf<String?>()
        translation.spokenLanguage = { announced ->
            asked += announced
            if (announced == null) you("uk") else null
        }
        val capsule = capsule()
        capsule.follow(emptyList())
        capsule.languageChanged("uk", "pl", isPicked = true, isVoiceTranslated = true)
        capsule.follow(emptyList())
        assertThat(asked.last()).isEqualTo("uk")
        capsule.languageChanged("pl", "de", isPicked = true, isVoiceTranslated = false)
        capsule.follow(emptyList())
        assertThat(asked.last()).isEqualTo("de")
    }

    @Test
    fun `a code that moved with the catalog is never confirmed, and one announced for another language still is`() = runTest {
        val asked = mutableListOf<String?>()
        translation.spokenLanguage = { announced ->
            asked += announced
            if (announced == null) you("pt") else null
        }
        val capsule = capsule()
        capsule.languageChanged("uk", "pt", isPicked = false, isVoiceTranslated = false)
        capsule.follow(emptyList())
        assertThat(asked.last()).isNull()
        capsule.languageChanged("pt", "pt-BR", isPicked = false, isVoiceTranslated = true)
        capsule.follow(emptyList())
        assertThat(asked.last()).isEqualTo("pt-BR")
        capsule.languageChanged("en", "de", isPicked = false, isVoiceTranslated = true)
        capsule.follow(emptyList())
        assertThat(asked.last()).isEqualTo("pt-BR")
    }

    @Test
    fun `a confirmation counts as said whether it was seen or not`() = runTest {
        translation.spokenLanguage = { announced -> if (announced == null) you("uk") else you("pl", isConfirmation = true).takeIf { announced != "pl" } }
        val capsule = capsule()
        capsule.follow(emptyList())
        capsule.setSeen(false)
        capsule.follow(emptyList())
        capsule.setSeen(true)
        capsule.follow(emptyList())
        assertThat(capsule.shown).isNull()
    }

    @Test
    fun `a language changed from the capsule is confirmed in it, once`() = runTest {
        // Rust's answers: the first time as the person speaks, then again once they speak another language than the one named
        translation.spokenLanguage = { announced ->
            when (announced) {
                null -> you("uk")
                "uk" -> you("pl", isConfirmation = true)
                else -> null
            }
        }
        val capsule = capsule()
        capsule.follow(emptyList(), myLanguage = "uk")
        capsule.done(checkNotNull(capsule.shown).id)
        capsule.languageChanged("uk", "pl", isPicked = true, isVoiceTranslated = true)
        capsule.follow(emptyList(), myLanguage = "pl")
        assertThat(capsule.shown?.event).isEqualTo(you("pl", isConfirmation = true))
        advanceTimeBy(5_001)
        capsule.follow(emptyList(), myLanguage = "pl")
        assertThat(capsule.shown).isNull()
    }

    @Test
    fun `that the chat's tool turned it on is told once a call, before that my assistant translates`() = runTest {
        val capsule = capsule()
        val state = aCallTranslationState()
        capsule.follow(listOf(OWN), state, isConnected = true, toolLanguage = "uk")
        assertThat(capsule.shown?.event).isEqualTo(SpiralCapsuleEvent.ToolSwitchedOn("uk"))
        advanceTimeBy(5_001)
        assertThat(capsule.shown?.event).isEqualTo(OWN)
        advanceTimeBy(5_001)
        // Undone and on again by the tool: its «Undo» was for the start
        capsule.follow(emptyList(), state, isConnected = true, toolLanguage = null)
        capsule.follow(emptyList(), state, isConnected = true, toolLanguage = "uk")
        assertThat(capsule.shown).isNull()
    }

    // Review (B8): the call is looked at on every change of who speaks
    @Test
    fun `Rust is asked who translates the person only when what it answers from changed`() = runTest {
        val asked = mutableListOf<String?>()
        translation.spokenLanguage = { announced -> null.also { asked += announced } }
        val capsule = capsule()
        repeat(5) { capsule.follow(emptyList()) }
        assertThat(asked).hasSize(1)
        capsule.follow(emptyList(), myLanguage = "pl")
        assertThat(asked).hasSize(2)
        capsule.follow(emptyList(), aCallTranslationState(myLanguage = "pl", isVoiceTranslated = true), isConnected = true)
        assertThat(asked).hasSize(3)
        capsule.follow(emptyList(), aCallTranslationState(myLanguage = "pl", isVoiceTranslated = true, isLanguageChosen = true), isConnected = true)
        assertThat(asked).hasSize(4)
        repeat(5) {
            capsule.follow(emptyList(), aCallTranslationState(myLanguage = "pl", isVoiceTranslated = true, isLanguageChosen = true), isConnected = true)
        }
        assertThat(asked).hasSize(4)
    }

    private fun TestScope.capsule() = CallCapsule(translation, backgroundScope) { changes++ }.apply { setSeen(true) }

    private fun CallCapsule.follow(events: List<SpiralCapsuleEvent>, choice: String? = null, isConnected: Boolean = true, myLanguage: String = "uk") =
        follow(events, aCallTranslationState(choice = choice, myLanguage = myLanguage), isConnected)

    private companion object {
        const val BOHDANS = "@assistant-bohdan:spiral.test"
        val AVAILABLE = SpiralCapsuleEvent.Available("uk", BOHDANS, null)
        val STOPPED = SpiralCapsuleEvent.Stopped("de", BOHDANS, null, SpiralCapsuleEvent.Stopped.Reason.Owner)
        val OWN = SpiralCapsuleEvent.OwnTranslating("uk", emptyList())

        fun you(language: String, isConfirmation: Boolean = false) = SpiralCapsuleEvent.TranslatingYou(language, BOHDANS, null, isConfirmation)
    }
}
