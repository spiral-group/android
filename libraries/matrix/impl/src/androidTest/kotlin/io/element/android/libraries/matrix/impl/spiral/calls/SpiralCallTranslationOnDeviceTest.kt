/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentRecordingRefusal
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAudioTrack
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallConnection
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFacts
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLook
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallMediaParticipant
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAssistants
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslateMenuItem
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslatedCall
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import org.junit.Test
import org.junit.runner.RunWith

/**
 * One call through the app's own way to Rust, look after look as the call's session looks: what a person listening to a translation hears as
 * the call changes under them. The rules are Rust's; that they add up to «never silence, never a lane nobody chose» is checked here.
 */
@RunWith(AndroidJUnit4::class)
class SpiralCallTranslationOnDeviceTest {
    @Test
    fun aCallNobodyChoseALanguageInPlaysTheOriginalsWhateverItsAssistantsDo() {
        val call = Call()
        for (step in 0..200) {
            call.isBobSpeaking = step % 3 != 0
            call.airs(call.bobLane, step % 2 == 0)
            call.assistantStage = if (step % 50 < 40) Stage.LIVE else Stage.GONE
            call.link = if (step % 70 < 60) SpiralCallLink.Up else SpiralCallLink.Reconnecting
            val look = call.look(at = step * 300L)
            assertWithMessage("step $step").that(look.quiet()).isEmpty()
            assertWithMessage("step $step").that(look.sids()).containsExactly(BOB_MICROPHONE, ANN_MICROPHONE)
            assertWithMessage("step $step").that(look.state.choice).isNull()
            assertWithMessage("step $step").that(look.state.playingLanguage).isNull()
            // But for the end of the 3 s after a lost link, when whoever it hid is given up
            val since = step % 70
            assertWithMessage("step $step").that(look.nextLookAtMs).isEqualTo(((step - since) * 300L + 3_000).takeIf { step >= 70 && since < 10 })
        }
        // There was something to hear all the same
        call.link = SpiralCallLink.Up
        call.assistantStage = Stage.LIVE
        assertThat(call.look(at = 100_000).state.options.map { it.language }).containsExactly("pl", "uk")
    }

    @Test
    fun aChosenLanguagePlaysItsLanesOnlyAndQuietsTheirSpeakersOnEveryDevice() {
        val call = Call()
        // Bob's other device
        call.other = track("$BOB:B2", "TR_M_bob2", "microphone", isSubscribed = true)
        call.look(at = 0)
        call.choose("uk")
        val look = call.look(at = 10)
        // Bob's lane into uk; neither his into pl, nor mine, nor the originals gone
        assertThat(look.sids()).containsExactly(BOB_MICROPHONE, "TR_M_bob2", ANN_MICROPHONE, BOB_LANE)
        assertThat(look.quiet()).containsExactly(BOB_MICROPHONE, "TR_M_bob2")
        // Every track has a gain, by the track: what plays in full, what is quiet, and what isn't played
        assertThat(look.trackGains.filterValues { it == 1f }.keys).containsExactly(ANN_MICROPHONE, BOB_LANE)
        assertThat(look.trackGains.filterValues { it == 0f }.keys).containsExactly("TR_pl_bob", "TR_de_me")
        call.other = null
        assertThat(look.state.playingLanguage).isEqualTo("uk")
        assertThat(look.state.duckedPeople).containsExactly(BOB)
        assertThat(look.state.heardIn).containsExactly(BOB, "uk")

        // Another language, then the originals again, each at once
        call.choose("pl")
        assertThat(call.look(at = 20).sids()).containsExactly(BOB_MICROPHONE, ANN_MICROPHONE, "TR_pl_bob")
        call.choose(null)
        val original = call.look(at = 30)
        assertThat(original.sids()).containsExactly(BOB_MICROPHONE, ANN_MICROPHONE)
        assertThat(original.quiet()).isEmpty()
    }

    /** The menu, its dot and the capsule through the SDK's own library, as the 文A button reads them. */
    @Test
    fun theMenuAndTheCapsuleFollowTheCall() {
        val call = Call()
        val first = call.look(at = 0)
        assertThat(first.events).isEmpty()
        assertThat(first.state.isButtonVisible).isTrue()
        assertThat(first.state.hasNewLanguage).isTrue()
        assertThat(first.state.menu).containsExactly(
            SpiralTranslateMenuItem.Original(isSelected = true),
            SpiralTranslateMenuItem.Track("uk", isSelected = false),
            SpiralTranslateMenuItem.Track("pl", isSelected = false),
            SpiralTranslateMenuItem.Own(isRunning = false),
            SpiralTranslateMenuItem.SpokenLanguage("uk"),
        ).inOrder()
        assertThat(checkNotNull(call.translation.spokenLanguageEvent(announced = null)).language).isEqualTo("uk")

        call.translation.markSeen()
        call.choose("uk")
        assertThat(call.look(at = 10).state.hasNewLanguage).isFalse()

        // Its translation stops while the person hears it: the capsule says so, and the menu keeps the language
        call.assistantStage = Stage.STOPPED
        val stopped = call.look(at = 20)
        assertThat(stopped.events).containsExactly(SpiralCapsuleEvent.Stopped("uk", call.assistant, ANN, SpiralCapsuleEvent.Stopped.Reason.Owner))
        assertThat(stopped.state.menu).contains(SpiralTranslateMenuItem.Stopped("uk", canContinue = false))

        // Somebody's assistant makes it again
        call.assistantStage = Stage.LIVE
        val again = call.look(at = 30)
        assertThat(again.state.menu.filterIsInstance<SpiralTranslateMenuItem.Stopped>()).isEmpty()
        assertThat(again.state.listeningLanguage).isEqualTo("uk")
    }

    /** Who the pill and the sheet are about, as the documents, my own writes and the link say. */
    @Test
    fun theAssistantsAreShownByTheirDocumentsAndMyOwnWrites() {
        val call = Call()
        val (theirs) = call.look(at = 0).assistants.agents
        assertThat(theirs.userId).isEqualTo(call.assistant)
        assertThat(theirs.isOwn).isFalse()
        assertThat(theirs.owner).isEqualTo(ANN)
        assertThat(theirs.translatesMeInto).containsExactly("de")

        // Mine, and I just turned its recording on: shown before its document says so
        call.ownAgents = SpiralOwnAgents.Read(listOf(call.assistant))
        call.isAssistantSpeaking = true
        val recording = AgentOverrides(languages = null, isRecording = true, isSummary = null, isConversation = null, isLeaving = false)
        call.ownAssistants = SpiralOwnAssistants(overrides = mapOf(call.assistant to recording), isListRead = true)
        val look = call.look(at = 10)
        val (mine) = look.assistants.agents
        assertThat(mine.isOwn).isTrue()
        assertThat(mine.shown.isRecording).isTrue()
        assertThat(mine.shown.isTranslating).isTrue()
        assertThat(mine.shown.event).isInstanceOf(AgentShown.Event.AiringTranslation::class.java)
        assertThat(look.assistants.pillAgent).isEqualTo(call.assistant)
        assertThat(look.state.ownLanguage).isNotNull()
        assertThat(look.state.menu).contains(SpiralTranslateMenuItem.Own(isRunning = true))

        // The link drops: they stay, and nobody is heard
        call.link = SpiralCallLink.Reconnecting
        call.isEverybodyGone = true
        val (kept) = call.look(at = 20).assistants.agents
        assertThat(kept.shown.isRecording).isTrue()
        assertThat(kept.shown.isAiring).isFalse()

        // Taken out of the call during it, it goes at once
        call.assistantStage = Stage.GONE
        assertThat(call.look(at = 30).assistants.agents).isEmpty()
    }

    /** REC (privacy): it stands as long as somebody's assistant records, whatever LiveKit lost for the moment. */
    @Test
    fun recordingIsSaidThroughEveryKindOfDropAndGoesAtOnceWithItsRecorder() {
        for (down in listOf(SpiralCallLink.Reconnecting, SpiralCallLink.Connecting)) {
            val call = Call()
            call.isAssistantRecording = true
            assertThat(call.look(at = 0).assistants.isRecording).isTrue()
            // LiveKit's own reconnect, or the connection lost and a new one being made: nobody is on the media server
            call.link = down
            call.isEverybodyGone = true
            assertThat(call.look(at = 1_000).assistants.isRecording).isTrue()
            assertThat(call.look(at = 40_000).assistants.isRecording).isTrue()
            // Up again before anybody is back
            call.link = SpiralCallLink.Up
            assertThat(call.look(at = 41_000).assistants.isRecording).isTrue()
            call.isEverybodyGone = false
            assertThat(call.look(at = 41_500).assistants.isRecording).isTrue()

            // It stopped while the link was down: its document says so with its return
            call.link = down
            call.isEverybodyGone = true
            assertThat(call.look(at = 50_000).assistants.isRecording).isTrue()
            call.isAssistantRecording = false
            call.link = SpiralCallLink.Up
            call.isEverybodyGone = false
            assertThat(call.look(at = 51_000).assistants.isRecording).isFalse()

            // Taken out of the call during it
            call.isAssistantRecording = true
            assertThat(call.look(at = 60_000).assistants.isRecording).isTrue()
            call.link = down
            call.isEverybodyGone = true
            call.look(at = 61_000)
            call.assistantStage = Stage.GONE
            assertThat(call.look(at = 61_100).assistants.isRecording).isFalse()
        }
    }

    /** The one recording of a call: nothing is said of whose before mine are known, though REC is, and my tap changes neither. */
    @Test
    fun somebodyElsesRecordingCoversTheCallOnceMineAreKnownAndARefusalDoesForAWhile() {
        val call = Call()
        call.ownAgents = SpiralOwnAgents.NotRead
        call.isAssistantRecording = true
        val early = call.look(at = 0).assistants
        assertThat(early.isRecording).isTrue()
        assertThat(early.recordingCover).isNull()
        call.ownAgents = SpiralOwnAgents.Read(listOf(MINE))
        assertThat(call.look(at = 10).assistants.recordingCover).isEqualTo(RecordingCover(call.assistant, ANN, RecordingCover.Phase.Recording))
        call.isAssistantRecording = false
        val stopped = call.look(at = 20).assistants
        assertThat(stopped.isRecording).isFalse()
        assertThat(stopped.recordingCover?.phase).isEqualTo(RecordingCover.Phase.Stopped)

        // Mine records: its «off», which is on its way, hides nothing
        val mine = Call()
        mine.ownAgents = SpiralOwnAgents.Read(listOf(mine.assistant))
        mine.isAssistantRecording = true
        val off = AgentOverrides(languages = null, isRecording = false, isSummary = null, isConversation = null, isLeaving = false)
        mine.ownAssistants = SpiralOwnAssistants(overrides = mapOf(mine.assistant to off))
        val tapped = mine.look(at = 0).assistants
        assertThat(tapped.agents.single().shown.isRecording).isFalse()
        assertThat(tapped.isRecording).isTrue()
        assertThat(tapped.recordingCover).isNull()

        // The platform refused my start: its word, for 20 s, while no document says so
        val refused = Call()
        refused.ownAgents = SpiralOwnAgents.Read(listOf(MINE))
        refused.ownAssistants = SpiralOwnAssistants(recordingRefusal = AgentRecordingRefusal(refused.assistant, ANN, atMs = 100))
        val look = refused.look(at = 100)
        assertThat(look.assistants.recordingCover?.phase).isEqualTo(RecordingCover.Phase.Recording)
        assertThat(look.assistants.isRecording).isTrue()
        assertThat(look.nextLookAtMs).isEqualTo(20_100)
        val over = refused.look(at = 20_100).assistants
        assertThat(over.recordingCover).isNull()
        assertThat(over.isRecording).isFalse()
    }

    /** Its assistant stopped just before the tap: waited for a moment, then the original again, and nothing starts by itself later. */
    @Test
    fun aLanguageNobodyMakesAnyMoreIsWaitedForAMomentAndLeft() {
        val call = Call()
        call.look(at = 0)
        call.assistantStage = Stage.STOPPED
        call.look(at = 1_000)
        call.choose("uk")
        val held = call.look(at = 1_010)
        assertThat(held.state.heldLanguage).isEqualTo("uk")
        assertThat(held.nextLookAtMs).isEqualTo(4_000)
        assertThat(call.look(at = 4_000).state.choice).isNull()
        call.assistantStage = Stage.LIVE
        assertThat(call.look(at = 5_000).state.choice).isNull()
    }

    @Test
    fun twoSpeakersAreEachQuietOnlyUnderTheirOwnTranslation() {
        val call = Call().airing()
        call.isAnnTranslated = true
        assertThat(call.look(at = 1_100).quiet()).containsExactly(BOB_MICROPHONE, ANN_MICROPHONE)

        // Ann talks and her lane never comes; Bob's went on, and he pauses: she is given back, he stays quiet
        call.annLane.isPublished = false
        call.isAnnSpeaking = true
        val waiting = call.look(at = 1_200)
        call.isBobSpeaking = false
        call.airs(call.bobLane, false)
        assertThat(call.look(at = 3_000).quiet()).containsExactly(BOB_MICROPHONE, ANN_MICROPHONE)
        val released = call.look(at = checkNotNull(waiting.nextLookAtMs))
        assertThat(released.quiet()).containsExactly(BOB_MICROPHONE)
        assertThat(released.state.playingLanguage).isEqualTo("uk")

        // The other way round: Bob's translation is over, Ann's lane came at last
        call.isBobTranslated = false
        call.annLane.isPublished = true
        call.annLane.isSubscribed = true
        call.airs(call.annLane, true)
        call.look(at = 6_000)
        val annOnly = call.look(at = 6_600)
        assertThat(annOnly.quiet()).containsExactly(ANN_MICROPHONE)
        assertThat(annOnly.sids()).containsExactly(BOB_MICROPHONE, ANN_MICROPHONE, ANN_LANE)
    }

    @Test
    fun aLaneThatNeverArrivesGivesItsSpeakerBackAtTheTimeAskedForAndQuietsThemOnceItDoes() {
        val call = Call()
        call.choose("uk")
        call.bobLane.isPublished = false
        call.isBobSpeaking = true
        val quiet = call.look(at = 1_000)
        assertThat(quiet.quiet()).isNotEmpty()
        val due = checkNotNull(quiet.nextLookAtMs)
        assertThat(call.look(at = due - 100).quiet()).isNotEmpty()
        // Nothing changed but the time
        val released = call.look(at = due)
        assertThat(released.quiet()).isEmpty()
        assertThat(released.nextLookAtMs).isNull()

        // The track lands late, and its assistant speaks
        call.bobLane.isPublished = true
        assertThat(call.look(at = due + 100).sids()).contains(BOB_LANE)
        call.bobLane.isSubscribed = true
        call.airs(call.bobLane, true)
        call.look(at = due + 200)
        assertThat(call.look(at = due + 800).quiet()).containsExactly(BOB_MICROPHONE)
    }

    /** Muted, unsubscribed, or its assistant silent: each alone means nothing of Bob's translation is heard, so he comes back in full. */
    @Test
    fun aLaneIsHeardOnlyWhileItIsSubscribedUnmutedAndItsAssistantSpeaks() {
        val silences = mapOf<String, Call.() -> Unit>(
            "muted" to { bobLane.isMuted = true },
            "unsubscribed" to { bobLane.isSubscribed = false },
            "its assistant silent" to { isAssistantSpeaking = false },
        )
        for ((why, silence) in silences) {
            val call = Call()
            call.choose("uk")
            call.isBobSpeaking = true
            call.bobLane.isSubscribed = true
            call.airs(call.bobLane, true)
            call.silence()
            call.look(at = 0)
            assertWithMessage(why).that(call.look(at = 3_900).quiet()).containsExactly(BOB_MICROPHONE)
            assertWithMessage(why).that(call.look(at = 4_100).quiet()).isEmpty()
        }
        // With none of them the same call keeps him quiet
        val heard = Call().airing()
        assertThat(heard.look(at = 4_100).quiet()).containsExactly(BOB_MICROPHONE)
    }

    @Test
    fun aLaneThatIsMutedOrGoneWhileItsSpeakerTalksGivesTheOriginalBackAtOnce() {
        val call = Call().airing()
        // The mute alone, its assistant's voice still up; then the whole track
        call.bobLane.isMuted = true
        val muted = call.look(at = 2_000)
        assertThat(muted.quiet()).isEmpty()
        assertThat(muted.state.falteredAgents).containsExactly(ASSISTANT)
        assertThat(muted.state.playingLanguage).isEqualTo("uk")
        call.bobLane.isPublished = false
        assertThat(call.look(at = 2_100).quiet()).isEmpty()

        call.bobLane.isPublished = true
        call.bobLane.isMuted = false
        assertThat(call.look(at = 2_200).quiet()).containsExactly(BOB_MICROPHONE)
    }

    @Test
    fun aSpeakerWhoPausesWithTheirLaneStaysQuietAndSoWhenTheyGoOn() {
        val call = Call().airing()
        call.isBobSpeaking = false
        call.airs(call.bobLane, false)
        val paused = call.look(at = 2_000)
        assertThat(paused.quiet()).containsExactly(BOB_MICROPHONE)
        assertThat(paused.state.falteredAgents).isEmpty()
        assertThat(call.look(at = 30_000).quiet()).containsExactly(BOB_MICROPHONE)

        call.isBobSpeaking = true
        call.airs(call.bobLane, true)
        assertThat(call.look(at = 31_000).quiet()).containsExactly(BOB_MICROPHONE)
    }

    /** An assistant gone, one that says it is leaving, and one whose translation was stopped: heard no more, and the choice held 3 s. */
    @Test
    fun anAssistantThatEndsGivesTheOriginalBackAtOnceAndTheChoiceAfterThreeSeconds() {
        for (end in listOf(Stage.GONE, Stage.LEAVING, Stage.STOPPED)) {
            val call = Call().airing()
            call.assistantStage = end
            val ended = call.look(at = 2_000)
            assertWithMessage("$end").that(ended.quiet()).isEmpty()
            assertWithMessage("$end").that(ended.state.choice).isEqualTo("uk")
            assertWithMessage("$end").that(ended.state.heldLanguage).isEqualTo("uk")
            assertWithMessage("$end").that(ended.state.listeningLanguage).isEqualTo("uk")
            assertWithMessage("$end").that(ended.state.options).isEmpty()
            assertWithMessage("$end").that(ended.nextLookAtMs).isEqualTo(5_000)
            if (end != Stage.LEAVING) assertWithMessage("$end").that(ended.state.playingLanguage).isNull()

            assertWithMessage("$end just before").that(call.look(at = 4_999).state.choice).isEqualTo("uk")
            val over = call.look(at = 5_000)
            assertWithMessage("$end over").that(over.state.choice).isNull()
            assertWithMessage("$end over").that(over.state.heldLanguage).isNull()
            assertWithMessage("$end over").that(over.sids()).containsExactly(BOB_MICROPHONE, ANN_MICROPHONE)
            assertWithMessage("$end over").that(over.nextLookAtMs).isNull()

            // Back later: heard only when chosen again
            call.assistantStage = Stage.LIVE
            assertWithMessage("$end back").that(call.look(at = 60_000).state.playingLanguage).isNull()
        }
    }

    @Test
    fun anotherAssistantThatTakesTheLanguageOverInTimeIsHeardWithoutChoosingAgain() {
        val call = Call().airing()
        call.assistantStage = Stage.GONE
        call.look(at = 2_000)
        call.assistantStage = Stage.LIVE
        call.assistant = "@assistant-c:h.test"
        val taken = call.look(at = 4_999)
        assertThat(taken.state.heldLanguage).isNull()
        assertThat(taken.state.playingLanguage).isEqualTo("uk")
        assertThat(taken.quiet()).containsExactly(BOB_MICROPHONE)
        assertThat(call.look(at = 10_000).state.choice).isEqualTo("uk")
    }

    @Test
    fun theSpeakersGoingLeavesNobodyQuietAndTheChoiceToTheOthersLanes() {
        val call = Call().airing()
        call.isAnnTranslated = true
        call.isBobHere = false
        val look = call.look(at = 2_000)
        assertThat(look.quiet()).containsExactly(ANN_MICROPHONE)
        assertThat(look.state.choice).isEqualTo("uk")
        assertThat(look.state.heldLanguage).isNull()
    }

    @Test
    fun aReconnectOfAnyLengthKeepsTheChoiceAndPlaysItAgain() {
        val call = Call().airing()
        call.link = SpiralCallLink.Reconnecting
        call.isEverybodyGone = true
        for (at in listOf(2_000L, 6_000L, 30_000L)) {
            val down = call.look(at)
            assertThat(down.state.choice).isEqualTo("uk")
            // Nothing it shows moves: the assistant is still in the call, and nobody holds anything
            assertThat(down.state.heldLanguage).isNull()
            assertThat(down.state.listeningLanguage).isEqualTo("uk")
            assertThat(down.state.options.map { it.language }).containsExactly("pl", "uk")
            assertThat(down.roster.agents).containsExactly(ASSISTANT)
            assertThat(down.events).isEmpty()
            assertThat(down.trackGains).isEmpty()
            assertThat(down.quiet()).isEmpty()
            assertThat(down.nextLookAtMs).isNull()
        }
        call.link = SpiralCallLink.Up
        call.isEverybodyGone = false
        val back = call.look(at = 31_000)
        assertThat(back.state.playingLanguage).isEqualTo("uk")
        assertThat(back.events).isEmpty()
        assertThat(back.sids()).contains(BOB_LANE)
        assertThat(back.quiet()).containsExactly(BOB_MICROPHONE)
    }

    @Test
    fun anAssistantStillMissingAfterAReconnectGoesInThreeSecondsAndTheChoiceThreeLater() {
        val call = Call().airing()
        call.link = SpiralCallLink.Reconnecting
        call.isEverybodyGone = true
        call.look(at = 2_000)
        call.link = SpiralCallLink.Up
        call.isEverybodyGone = false
        call.isAssistantLost = true
        val back = call.look(at = 10_000)
        assertThat(back.roster.agents).containsExactly(ASSISTANT)
        // Nobody plays over Bob, so he is heard in full at once
        assertThat(back.quiet()).isEmpty()
        assertThat(back.nextLookAtMs).isEqualTo(13_000)
        val gone = call.look(at = 13_000)
        // Its membership stands: it is in the call by that, with nothing it says
        assertThat(gone.state.options).isEmpty()
        assertThat(gone.state.heldLanguage).isEqualTo("uk")
        assertThat(gone.nextLookAtMs).isEqualTo(16_000)
        assertThat(call.look(at = 16_000).state.choice).isNull()
    }

    /** What the session's order is for: the roster emptied under a link that reads as up means they left. */
    @Test
    fun aRosterEmptiedBeforeTheDropIsToldKeepsNobody() {
        val call = Call().airing()
        call.isEverybodyGone = true
        assertThat(call.look(at = 2_000).state.heldLanguage).isEqualTo("uk")
        call.link = SpiralCallLink.Reconnecting
        assertThat(call.look(at = 2_100).state.options).isEmpty()
    }

    @Test
    fun anAssistantThatDidNotComeBackFromAReconnectGetsItsWholeHoldFromThere() {
        val call = Call().airing()
        call.link = SpiralCallLink.Reconnecting
        call.isEverybodyGone = true
        call.look(at = 2_000)
        call.link = SpiralCallLink.Up
        call.isEverybodyGone = false
        call.assistantStage = Stage.GONE
        assertThat(call.look(at = 30_000).state.heldLanguage).isEqualTo("uk")
        assertThat(call.look(at = 32_999).state.choice).isEqualTo("uk")
        assertThat(call.look(at = 33_000).state.choice).isNull()
    }

    @Test
    fun aCallHeldBehindAnotherKeepsTheChoiceWithNothingOfItSubscribed() {
        val call = Call().airing()
        call.bobLane.isSubscribed = false
        for (at in 2_000L..20_000L step 1_000) call.look(at)
        assertThat(call.look(at = 21_000).state.choice).isEqualTo("uk")
        call.bobLane.isSubscribed = true
        call.look(at = 21_100)
        // Its lane airs again: heard, and quiet under it
        val back = call.look(at = 21_800)
        assertThat(back.sids()).contains(BOB_LANE)
        assertThat(back.quiet()).containsExactly(BOB_MICROPHONE)
    }

    @Test
    fun aLaneInTheClearOfAnEncryptedCallIsNeverHeardNorIsALaneNoDocumentLists() {
        val call = Call(isEncrypted = true)
        call.choose("uk")
        call.isEveryLaneEncrypted = false
        assertThat(call.look(at = 0).sids()).containsExactly(BOB_MICROPHONE, ANN_MICROPHONE)
        call.isEveryLaneEncrypted = true
        call.other = track(ANN_DEVICE, "TR_forged", "lt:uk:$BOB")
        assertThat(call.look(at = 10).sids()).containsExactly(BOB_MICROPHONE, ANN_MICROPHONE, BOB_LANE)
    }

    private enum class Stage { LIVE, LEAVING, STOPPED, GONE }

    /** A lane's track as this device has it. */
    private class Lane {
        var isPublished = true
        var isSubscribed = false
        var isMuted = true
    }

    /** Me, Bob on two devices and Ann, with an assistant that translates Bob into uk and pl and me into de. */
    private class Call(isEncrypted: Boolean = false) {
        val translation = RustSpiralCallTranslation(SpiralTranslatedCall(UserId(ME), "$ME:PHONE", isEncrypted, chat = null))
        val bobLane = Lane()
        val annLane = Lane()
        var assistant = ASSISTANT
        var assistantStage = Stage.LIVE
        var isAssistantSpeaking = false
        var link = SpiralCallLink.Up
        var isEverybodyGone = false

        /** Its membership stands, and it isn't on the media server. */
        var isAssistantLost = false
        var isBobHere = true
        var isBobSpeaking = false
        var isAnnSpeaking = false
        var isBobTranslated = true
        var isAnnTranslated = false
        var isEveryLaneEncrypted = true
        var other: SpiralCallAudioTrack? = null
        var ownAgents: SpiralOwnAgents = SpiralOwnAgents.Read(emptyList())
        var ownAssistants = SpiralOwnAssistants()

        var isAssistantRecording = false

        /** The assistant speaks on the lane, or falls silent and mutes it, as the runtime does. */
        fun airs(lane: Lane, isAiring: Boolean) {
            lane.isMuted = !isAiring
            isAssistantSpeaking = isAiring
        }

        /** Listening to uk, with Bob's lane heard for a second. */
        fun airing(): Call = apply {
            choose("uk")
            isBobSpeaking = true
            bobLane.isSubscribed = true
            airs(bobLane, true)
            look(at = 0)
            assertThat(look(at = 1_000).quiet()).containsExactly(BOB_MICROPHONE)
        }

        private var now = 0L

        fun look(at: Long): SpiralCallLook {
            now = at
            return translation.look(facts(), at)
        }

        /** Picked right after the last look. */
        fun choose(language: String?) = translation.choose(language, now)

        private val isAssistantMember get() = assistantStage != Stage.GONE
        private val hasAssistant get() = isAssistantMember && !isAssistantLost

        private fun facts() = SpiralCallFacts(
            link = link,
            memberships = listOfNotNull(
                member(ME, "PHONE", "uk"),
                member(BOB, "B", "en").takeIf { isBobHere },
                member(BOB, "B2", "en").takeIf { isBobHere },
                member(ANN, "A", "de"),
                member(assistant, "X", null).takeIf { isAssistantMember },
            ),
            participants = if (isEverybodyGone) emptyList() else participants(),
            // Whoever is there is let in: the call is answered
            connections = if (isEverybodyGone) {
                emptyList()
            } else {
                participants().map { SpiralCallConnection(it.identity, it.isAgent, hasLiveMedia = true, isAuthorized = true) }
            },
            audioTracks = if (isEverybodyGone) emptyList() else tracks(),
            language = "uk",
            isLanguageChosen = false,
            appLanguage = "uk-UA",
            ownAgents = ownAgents,
            ownAssistants = ownAssistants,
        )

        private fun participants() = listOfNotNull(
            SpiralCallMediaParticipant("$BOB:B", isAgent = false, agentState = null, isSpeaking = isBobSpeaking).takeIf { isBobHere },
            SpiralCallMediaParticipant(ANN_DEVICE, isAgent = false, agentState = null, isSpeaking = isAnnSpeaking),
            SpiralCallMediaParticipant("$assistant:X", isAgent = true, agentState = document(), isSpeaking = isAssistantSpeaking).takeIf { hasAssistant },
        )

        private fun tracks() = listOfNotNull(
            track("$BOB:B", BOB_MICROPHONE, "microphone", isSubscribed = true).takeIf { isBobHere },
            track(ANN_DEVICE, ANN_MICROPHONE, "microphone", isSubscribed = true),
            lane(BOB_LANE, "lt:uk:$BOB", bobLane).takeIf { hasAssistant && isBobTranslated && bobLane.isPublished },
            lane("TR_pl_bob", "lt:pl:$BOB", Lane()).takeIf { hasAssistant && isBobTranslated },
            lane(ANN_LANE, "lt:uk:$ANN", annLane).takeIf { hasAssistant && isAnnTranslated && annLane.isPublished },
            lane("TR_de_me", "lt:de:$ME", Lane()).takeIf { hasAssistant },
            other,
        )

        private fun lane(sid: String, name: String, lane: Lane) =
            track("$assistant:X", sid, name, lane.isSubscribed, lane.isMuted, isEncrypted = isEveryLaneEncrypted)

        private fun document(): String {
            val isActive = assistantStage != Stage.STOPPED
            val lanes = listOfNotNull(
                (BOB to "uk").takeIf { isBobTranslated && isBobHere },
                (BOB to "pl").takeIf { isBobTranslated && isBobHere },
                (ANN to "uk").takeIf { isAnnTranslated },
                ME to "de",
            ).filter { isActive }.joinToString(",") { (speaker, language) -> """{"speaker":"$speaker","input":"voice","language":"$language"}""" }
            val (lifecycle, leaving) = if (assistantStage == Stage.LEAVING) "leaving" to "\"owner_left\"" else "live" to "null"
            val stopped = if (isActive) "null" else "{\"reason\":\"owner_stopped\"}"
            val recording = """{"kind":"recording","active":true,"owner":"$ANN"},""".takeIf { isAssistantRecording }.orEmpty()
            return """{"v":6,"agent":true,"lifecycle":"$lifecycle","leaving_reason":$leaving,"call":"live","functions":[$recording""" +
                """{"kind":"translation","active":$isActive,"style":"simultaneous","source":"override","owner":"$ANN","lanes":[$lanes],"stopped":$stopped}]}"""
        }

        private fun member(user: String, device: String, language: String?) = SpiralRtcMembership(UserId(user), DeviceId(device), "$user:$device", language)
    }

    private companion object {
        const val ME = "@me:h.test"
        const val BOB = "@bob:h.test"
        const val ANN = "@ann:h.test"
        const val ANN_DEVICE = "$ANN:A"
        const val ASSISTANT = "@assistant-b:h.test"
        const val MINE = "@assistant-me:h.test"
        const val BOB_MICROPHONE = "TR_M_bob"
        const val ANN_MICROPHONE = "TR_M_ann"
        const val BOB_LANE = "TR_uk_bob"
        const val ANN_LANE = "TR_uk_ann"

        fun SpiralCallLook.sids() = playedTracks.map { it.sid }

        /** What plays quietly, under its translation. */
        fun SpiralCallLook.quiet() = trackGains.filterValues { it > 0f && it < 1f }.keys

        fun track(
            identity: String,
            sid: String,
            name: String,
            isSubscribed: Boolean = false,
            isMuted: Boolean = false,
            isEncrypted: Boolean = true,
        ) = SpiralCallAudioTrack(identity, sid, name, isScreenShareAudio = false, isSubscribed, isMuted, isEncrypted)
    }
}
