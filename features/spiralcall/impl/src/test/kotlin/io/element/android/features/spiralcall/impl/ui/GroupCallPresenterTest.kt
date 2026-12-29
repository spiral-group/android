/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import app.cash.turbine.ReceiveTurbine
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.CallMembership
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.DerivationInputs
import io.element.android.features.spiralcall.core.SeatNote
import io.element.android.features.spiralcall.core.TrackKind
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.features.spiralcall.core.derive
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.session.CallLog
import io.element.android.features.spiralcall.impl.session.CallSessionState
import io.element.android.features.spiralcall.impl.session.FakeCallAudio
import io.element.android.tests.testutils.consumeItemsUntilTimeout
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A group call on the screen (W7 § 4.9, § 9, § 4.11): the session's stage, the strip, names, the PiP picture, the agents. */
class GroupCallPresenterTest {
    @Test
    fun `the stage is the session's staged person, the strip the others with me last, and no agent sits anywhere`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = BOHDAN), scope = CallScope.GROUP)
        presenter(registry, members = mapOf(ANNA to MemberProfile("Anna Kovalenko", "mxc://spiral.md/anna"))).test {
            val group = awaitLast().group!!
            assertThat(group.stage?.userId).isEqualTo(BOHDAN)
            assertThat(group.strip.map { it.userId }).containsExactly(ANNA, ME).inOrder()
            // Named by the room, else by their id; oneself reads «You»
            assertThat(group.strip[0].name).isEqualTo("Anna Kovalenko")
            assertThat(group.strip[0].avatarUrl).isEqualTo("mxc://spiral.md/anna")
            assertThat(group.stage?.name).isEqualTo("Bohdan")
            assertThat(group.strip[1].name).isNull()
        }
    }

    @Test
    fun `a name the room learns after the roster replaces the id's fallback`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = BOHDAN), scope = CallScope.GROUP)
        val members = MutableStateFlow(emptyMap<String, MemberProfile>())
        presenter(registry, members).test {
            assertThat(awaitLast().group?.strip?.first()?.name).isEqualTo("Anna")
            members.value = mapOf(ANNA to MemberProfile("Anna Kovalenko", null))
            assertThat(awaitLast().group?.strip?.first()?.name).isEqualTo("Anna Kovalenko")
        }
    }

    @Test
    fun `with only my own camera on there is no picture for PiP, and mine is mirrored only from the front camera`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = ANNA, myCamera = true), scope = CallScope.GROUP)
        presenter(registry).test {
            val state = awaitLast()
            assertThat(state.group?.hasVideo).isTrue()
            assertThat(state.group?.strip?.last()?.video?.isLocal).isTrue()
            assertThat(state.remoteVideo).isNull()
            assertThat(state.isOwnPictureMirrored).isTrue()
            registry.put(group(staged = ANNA, myCamera = true).copy(isFrontCamera = false), scope = CallScope.GROUP)
            assertThat(awaitLast().isOwnPictureMirrored).isFalse()
        }
    }

    @Test
    fun `the agents are counted in the status and their recording is said, never seated`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = ANNA, isRecording = true), scope = CallScope.GROUP)
        presenter(registry).test {
            val state = awaitLast()
            assertThat(state.status).isEqualTo(CallStatus.Present(people = 3, agents = 1))
            assertThat(state.isRecording).isTrue()
            assertThat((listOfNotNull(state.group?.stage) + state.group!!.strip).map { it.userId }).doesNotContain(AGENT)
        }
    }

    @Test
    fun `pictures make it Focus, the stage's picture is the PiP's, and a screen shared is the sharer's picture`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = BOHDAN, cameras = setOf(ANNA_IDENTITY), screens = setOf(BOHDAN_IDENTITY)), scope = CallScope.GROUP)
        presenter(registry).test {
            val state = awaitLast()
            assertThat(state.group?.hasVideo).isTrue()
            assertThat(state.group?.stage?.video?.source).isEqualTo(TrackSource.SCREEN_SHARE_VIDEO)
            assertThat(state.remoteVideo?.identity).isEqualTo(BOHDAN_IDENTITY)
        }
    }

    @Test
    fun `with no picture on the stage the PiP shows whoever speaks with one`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = BOHDAN, cameras = setOf(ANNA_IDENTITY), speaking = setOf(ANNA_IDENTITY)), scope = CallScope.GROUP)
        presenter(registry).test {
            val state = awaitLast()
            assertThat(state.group?.stage?.video).isNull()
            assertThat(state.remoteVideo?.identity).isEqualTo(ANNA_IDENTITY)
        }
    }

    @Test
    fun `a person's state and mute mark reach their seat, a hold outranking the mark`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = ANNA, muted = setOf(ANNA_IDENTITY, BOHDAN_IDENTITY), held = setOf(BOHDAN_IDENTITY)), scope = CallScope.GROUP)
        presenter(registry).test {
            val group = awaitLast().group!!
            assertThat(group.stage?.isMuted).isTrue()
            val bohdan = group.strip.first { it.userId == BOHDAN }
            assertThat(bohdan.note).isEqualTo(SeatNote.ON_HOLD)
            assertThat(bohdan.isMuted).isFalse()
        }
    }

    @Test
    fun `once over, the pictures go and the faces stay`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = ANNA, cameras = setOf(ANNA_IDENTITY)).copy(end = CallEnd.EveryoneLeft), scope = CallScope.GROUP)
        presenter(registry).test {
            val state = awaitLast()
            assertThat(state.group?.hasVideo).isFalse()
            assertThat(state.group?.stage?.video).isNull()
            assertThat(state.remoteVideo).isNull()
        }
    }

    // C4 keeps a paused picture on the 1:1 stage only: a group's seats say their own pause, and its PiP skips a paused picture
    @Test
    fun `a group with one paused picture says no 1-1 pause, and its PiP shows the picture that streams`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = ANNA, cameras = setOf(ANNA_IDENTITY, BOHDAN_IDENTITY), paused = setOf(ANNA_IDENTITY)), scope = CallScope.GROUP)
        presenter(registry).test {
            val state = awaitLast()
            assertThat(state.isRemoteVideoPaused).isFalse()
            assertThat(state.remoteVideo?.identity).isEqualTo(BOHDAN_IDENTITY)
            assertThat(state.group?.stage?.isStreamPaused).isTrue()
        }
    }

    @Test
    fun `a 1-1 call has no group`() = runTest {
        val registry = FakeCallRegistry()
        registry.put(group(staged = null))
        presenter(registry).test {
            assertThat(awaitLast().group).isNull()
        }
    }

    /** The screen once the names have come: the last of what it shows. */
    private suspend fun ReceiveTurbine<CallScreenState>.awaitLast(): CallScreenState = consumeItemsUntilTimeout().last()

    private fun presenter(registry: FakeCallRegistry, members: Map<String, MemberProfile> = emptyMap()) =
        presenter(registry, MutableStateFlow(members))

    private fun presenter(registry: FakeCallRegistry, members: Flow<Map<String, MemberProfile>>) = CallScreenPresenter(
        languages = FakeCallLanguages(),
        callId = MutableStateFlow(PRESENTER_CALL),
        startAlert = MutableStateFlow(null),
        registry = registry,
        audio = FakeCallAudio(CallLog()),
        clock = { 0L },
        hasCameraPermission = { true },
        onEndWhileStarting = {},
        members = { _, _ -> members },
    )

    /** A connected group with Anna, Bohdan and an agent; the session staged [staged]. */
    private fun group(
        staged: String?,
        cameras: Set<String> = emptySet(),
        screens: Set<String> = emptySet(),
        speaking: Set<String> = emptySet(),
        muted: Set<String> = emptySet(),
        held: Set<String> = emptySet(),
        paused: Set<String> = emptySet(),
        isRecording: Boolean = false,
        myCamera: Boolean = false,
    ): CallSessionState {
        val people = listOf(ANNA_IDENTITY, BOHDAN_IDENTITY).map { identity ->
            TransportParticipant(
                identity,
                isSpeaking = identity in speaking,
                isAudioEnabled = identity !in muted,
                isCameraEnabled = identity in cameras || identity in screens,
                isOnHold = identity in held,
            )
        }
        val agent = TransportParticipant(AGENT_IDENTITY, isAgent = true)
        val tracks = cameras.map { video(it, TrackSource.CAMERA, isPaused = it in paused) } + screens.map { video(it, TrackSource.SCREEN_SHARE_VIDEO) }
        val derived = derive(
            DerivationInputs(
                memberships = listOf(
                    CallMembership(ME, "PHONE", ME_IDENTITY),
                    CallMembership(ANNA, "A", ANNA_IDENTITY),
                    CallMembership(BOHDAN, "B", BOHDAN_IDENTITY),
                    CallMembership(AGENT, "AGENT", AGENT_IDENTITY),
                ),
                transportParticipants = people + agent,
                transportTracks = tracks,
                transportLocalIdentity = ME_IDENTITY,
                ownIdentity = ME_IDENTITY,
                isCameraEnabled = myCamera,
                stagedUserId = staged,
                agents = setOf(AGENT),
                isRecording = isRecording,
            )
        )
        return CallSessionState.INITIAL.copy(state = CallState.CONNECTED, connectedAtMs = 0, derived = derived, stagedUserId = staged)
    }

    private fun video(identity: String, source: TrackSource, isPaused: Boolean = false) = TransportTrack(
        identity,
        name = source.name,
        isSubscribed = true,
        kind = TrackKind.VIDEO,
        trackId = "TR_${source.name}_$identity",
        source = source,
        isStreamPaused = isPaused,
        isEncrypted = true,
    )

    private companion object {
        const val ME = "@me:spiral.md"
        const val ANNA = "@anna:spiral.md"
        const val BOHDAN = "@bohdan:spiral.md"
        const val AGENT = "@agent-mira:spiral.md"
        const val ME_IDENTITY = "$ME:PHONE"
        const val ANNA_IDENTITY = "$ANNA:A"
        const val BOHDAN_IDENTITY = "$BOHDAN:B"
        const val AGENT_IDENTITY = "$AGENT:AGENT"
    }
}
