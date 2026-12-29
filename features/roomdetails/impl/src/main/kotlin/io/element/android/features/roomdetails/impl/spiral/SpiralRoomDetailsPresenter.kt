/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.call.api.CurrentCallService
import io.element.android.features.call.api.isIn
import io.element.android.features.roomdetails.impl.RoomDetailsNavigator
import io.element.android.features.roomdetails.impl.RoomDetailsPresenter
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.agents.api.isPausedOrUnknown
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.room.join.JoinRule
import io.element.android.libraries.matrix.api.room.powerlevels.canCall
import io.element.android.libraries.matrix.api.room.powerlevels.permissionsFlow
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRules
import io.element.android.libraries.matrix.api.spiral.calls.isCallShown
import io.element.android.libraries.matrix.ui.room.rememberPeopleCount
import io.element.android.libraries.matrix.ui.spiral.PeoplePresence
import io.element.android.libraries.matrix.ui.spiral.collectPerson
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Element's room details presenter with Spiral's part (A16-2, W10 § 7.2): the own agent's slots, the action row and the red rows by
 * [RoomDetailsRules], the security facts, and the rule that no row appears late (W10 § 1 rule 3): the rows that a right decides wait
 * for the room's power levels before the page draws them; every other row that waits on a read holds its place from the first frame.
 */
@AssistedInject
class SpiralRoomDetailsPresenter(
    @Assisted navigator: RoomDetailsNavigator,
    upstream: RoomDetailsPresenter.Factory,
    private val client: MatrixClient,
    private val room: JoinedRoom,
    private val agentsStore: AgentsStore,
    private val buildMeta: BuildMeta,
    private val peoplePresence: PeoplePresence,
    private val callRules: SpiralCallRules,
    private val currentCallService: CurrentCallService,
) : Presenter<SpiralRoomDetailsState> {
    @AssistedFactory
    fun interface Factory {
        fun create(navigator: RoomDetailsNavigator): SpiralRoomDetailsPresenter
    }

    private val upstreamPresenter = upstream.create(navigator)

    @Composable
    override fun present(): SpiralRoomDetailsState {
        val details = upstreamPresenter.present()
        val roomInfo by room.roomInfoFlow.collectAsState()
        val membersState by room.membersStateFlow.collectAsState()
        val peopleCount = room.rememberPeopleCount(membersState, roomInfo.joinedMembersCount)
        val canReportRoom by produceState<Boolean?>(null) { value = client.canReportRoom() }
        // The right to call, read here as the call's state reads it, so the call slots know when that state is whole (ANDROID-PLAN K3)
        val canCall: Boolean? by remember(room) { room.permissionsFlow(false) { it.canCall() } }.collectAsState(null)
        val holdExpired by produceState(false) {
            delay(SHAPE_HOLD)
            value = true
        }
        // As the call's state will say it, so the places kept are the buttons that come
        val currentCall by currentCallService.currentCall.collectAsState()
        val isCallShown by remember {
            derivedStateOf { callRules.isCallShown(roomInfo, room.sessionId, isThisDeviceInCall = currentCall.isIn(room.roomId)) }
        }
        val isEmptyDm = roomInfo.isDm && roomInfo.joinedMembersCount <= 1
        val awaitsCallPresenter = awaitsCallPresenter(details.roomCallState, canCall, isEmptyDm)
        // The call presenter's read of the right failed when it hasn't agreed with the page's by then: the page's read answers for it
        val hasWaitedForCallPresenter by produceState(false, awaitsCallPresenter) {
            value = false
            if (awaitsCallPresenter) {
                delay(CALL_STATE_WAIT)
                value = true
            }
        }
        val callState = drawnCallState(details.roomCallState, canCall, isEmptyDm, hasWaitedForCallPresenter)

        val other = directChatOther(details)
        val ownership = ownershipOf(other)
        val ownAgent = when (ownership) {
            is AgentOwnership.Own -> OwnAgentSlot.Own(ownership.card.id, ownership.card.userId)
            is AgentOwnership.Unknown -> if (ownership.isReading) OwnAgentSlot.Reading else OwnAgentSlot.None
            AgentOwnership.SomeoneElses, null -> OwnAgentSlot.None
        }
        val agentsCount = agentsCountOf(isGroup = !details.isDm)
        val presence = peoplePresence.collectPerson(
            user = other,
            isAgentPaused = if (ownership == null) false else ownership.isPausedOrUnknown(),
            // Not while another screen is over it (notification settings, a member's profile)
            lifecycle = LocalLifecycleOwner.current.lifecycle,
        )
        val isAssistant = other?.let { SpiralAgentId.kind(it.value) == SpiralAgentId.Kind.Assistant } == true
        val isEncrypted = roomInfo.isEncrypted
        val notificationSettings = details.roomNotificationSettings
        // A quick answer, from what is cached, shows the page whole; a slow one, its placeholders after the hold
        val isShapeKnown = details.arePermissionsKnown &&
            (details.isDm || canReportRoom != null) &&
            isEncrypted != null &&
            ownAgent != OwnAgentSlot.Reading

        return SpiralRoomDetailsState(
            details = details,
            showsBody = isShapeKnown || holdExpired,
            ownAgent = ownAgent,
            isAgentChat = isAgentChat(details),
            actions = roomActions(
                isDm = details.isDm,
                ownAgent = ownAgent,
                callState = callState,
                isMuted = notificationSettings?.let { it.mode == RoomNotificationMode.MUTE },
                // Until the right to call and whether calls are on are read, a chat keeps its call slots (a group's too, K4)
                isCallStateKnown = isCallStateKnown(callState = callState, canCall = canCall, isEmptyDm = isEmptyDm),
                isCallShown = isCallShown,
            ).toImmutableList(),
            isNotificationModeKnown = notificationSettings != null,
            securityFacts = securityFacts(
                isEncrypted = isEncrypted,
                isPublic = roomInfo.joinRule == JoinRule.Public,
                isDm = details.isDm,
                history = roomInfo.historyVisibility,
            ).toImmutableList(),
            end = roomEnd(
                isDm = details.isDm,
                isDmMemberLoading = details.isDmMemberLoading,
                hasDmMember = details.dmOtherMemberDetailsState != null,
                canReportRoom = canReportRoom,
                offersLeave = details.offersLeave,
                isLeaveReading = isAssistant && ownAgent == OwnAgentSlot.Reading,
            ),
            showsDebugInfo = details.showDebugInfo && buildMeta.isDebuggable,
            agentsCount = agentsCount,
            peopleCount = peopleCount.takeUnless { details.isDm },
            presence = presence,
            hasPresenceLine = other != null && client.spiral.accountKind(other.value) != SpiralAccountKind.BRIDGE,
        )
    }

    /**
     * How many agents a group has (A20, W10 § 7.2; iOS `showRoomTools`), read each time the page comes into view, back from the chat's
     * tools too: others' agents never come on the person's stream. `null` until a read answered and after a failed first read: no number,
     * never 0. A failed re-read keeps the count read before, as the store keeps every value it showed and the chat's tools behind the row
     * list those agents (iOS `showRoomTools` the same); the store reads it again, and a room answered without agents is a true 0.
     */
    @Composable
    private fun agentsCountOf(isGroup: Boolean): Int? {
        val resource = remember { AgentsResource.RoomTools(room.roomId) }
        val read by agentsStore.collectShown(resource, isVisible = isGroup)
        LifecycleStartEffect(isGroup) {
            if (isGroup) agentsStore.refresh(resource)
            onStopOrDispose {}
        }
        return read.valueOrNull()?.agents?.size.takeIf { isGroup }
    }

    /** The owner of a direct chat's agent, read while the page shows; `null` for a person, or before anyone is known. */
    @Composable
    private fun ownershipOf(userId: UserId?): AgentOwnership? {
        val agent = userId?.takeIf { SpiralAgentId.kind(it.value) != null }
        DisposableEffect(agent) {
            val shown = agent?.let { agentsStore.show(AgentsResource.Spaces) }
            onDispose { shown?.close() }
        }
        val ownership by remember(agent) { agent?.let(agentsStore::ownership) ?: flowOf(null) }.collectAsState(
            initial = agent?.let { AgentOwnership.Unknown(isReading = true) }
        )
        return ownership
    }

    internal companion object {
        /** W10 § 1 rule 3: placeholders appear only after a short wait; a quick read shows the page whole. */
        private val SHAPE_HOLD = 250.milliseconds

        /**
         * How long the call slots wait for the call presenter to agree with the page's own read of the right to call. Its read is one
         * call to the SDK beside the page's; one that hasn't landed by then has failed, and nothing reads it again.
         */
        val CALL_STATE_WAIT = 2.seconds
    }
}
