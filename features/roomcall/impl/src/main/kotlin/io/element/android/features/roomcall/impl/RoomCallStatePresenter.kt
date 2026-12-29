/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomcall.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import dev.zacsweers.metro.Inject
import io.element.android.features.call.api.CurrentCallService
import io.element.android.features.call.api.isIn
import io.element.android.features.enterprise.api.SessionEnterpriseService
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.room.CallIntentConsensus
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.powerlevels.canCall
import io.element.android.libraries.matrix.api.room.powerlevels.permissionsAsState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRules
import io.element.android.libraries.matrix.api.spiral.calls.isCallShown

@Inject
class RoomCallStatePresenter(
    private val room: JoinedRoom,
    private val currentCallService: CurrentCallService,
    private val sessionEnterpriseService: SessionEnterpriseService,
    private val callRules: SpiralCallRules, // AGENT-PLATFORM
) : Presenter<RoomCallState> {
    @Composable
    override fun present(): RoomCallState {
        val isAvailable by produceState(false) {
            value = sessionEnterpriseService.isElementCallAvailable()
        }
        val roomInfo by room.roomInfoFlow.collectAsState()
        val canJoinCall by room.permissionsAsState(false) { perms -> perms.canCall() }
        val isUserInTheCall by remember {
            derivedStateOf {
                room.sessionId in roomInfo.activeRoomCallParticipants
            }
        }
        val currentCall by currentCallService.currentCall.collectAsState()
        val isUserLocallyInTheCall by remember {
            derivedStateOf {
                // AGENT-PLATFORM: a held call is this device's too
                currentCall.isIn(room.roomId)
            }
        }
        // AGENT-PLATFORM: a call with nobody to join reads as none, since a tap rings; the one this device is in stays its call (D12)
        val isCallShown by remember {
            derivedStateOf { callRules.isCallShown(roomInfo, room.sessionId, isThisDeviceInCall = isUserLocallyInTheCall) }
        }
        val callState by remember {
            derivedStateOf {
                when {
                    isAvailable.not() -> RoomCallState.Unavailable
                    isCallShown -> RoomCallState.OnGoing(
                        canJoinCall = canJoinCall,
                        isUserInTheCall = isUserInTheCall,
                        isUserLocallyInTheCall = isUserLocallyInTheCall,
                        isAudioCall = roomInfo.activeCallIntentConsensus.isAudio(),
                    )
                    else -> {
                        val isEmptyDm = roomInfo.isDm && roomInfo.joinedMembersCount <= 1
                        RoomCallState.StandBy(
                            canStartCall = canJoinCall && !isEmptyDm,
                            isDM = roomInfo.isDm
                        )
                    }
                }
            }
        }
        return callState
    }
}

fun CallIntentConsensus.isAudio(): Boolean {
    val intent = when (this) {
        is CallIntentConsensus.Full -> callIntent
        is CallIntentConsensus.Partial -> callIntent
        is CallIntentConsensus.None -> return false
    }
    return intent == CallIntent.AUDIO
}
