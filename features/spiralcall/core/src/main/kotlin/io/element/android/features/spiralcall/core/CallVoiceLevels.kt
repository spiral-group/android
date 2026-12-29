/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/**
 * How loud the voices of a call are at this moment, for what draws them (iOS `NativeCallVoiceLevelReading`). Read, never told: a level is no
 * event and changes no state. From any thread, at a drawing's own rate.
 */
interface CallVoiceLevels {
    /** The SFU's amplitude of [userId]'s voice, 0..1; of several devices of theirs the loudest. 0 while nothing of them is to be heard. */
    fun levelOf(userId: String): Double

    /** The loudest voice of the call, one's own among them. */
    val loudest: Double

    companion object {
        /** No call yet. */
        val Silence: CallVoiceLevels = object : CallVoiceLevels {
            override fun levelOf(userId: String): Double = 0.0

            override val loudest: Double = 0.0
        }
    }
}

/**
 * Whose voice may move a drawing: by user id, their devices. Of the others, who may be heard ([authorizedIdentities]), isn't holding us,
 * has a key that fits, and sends no sound Rust calls unencrypted in this call: a face never speaks where there is only silence. Oneself while
 * the microphone is on, [isMicrophoneWanted] being ahead of the engine. Nobody in a call that is held here. How loud we play somebody changes
 * nothing, as on iOS.
 */
fun audibleVoices(inputs: DerivationInputs, authorizedIdentities: Set<String>, isMicrophoneWanted: Boolean): Map<String, Set<String>> {
    if (inputs.isLocalOnHold) return emptyMap()
    val userIds = inputs.memberships.associate { it.identity to it.userId }
    val refused = inputs.transportTracks
        .filter { it.kind == TrackKind.AUDIO && TrackKey(it.identity, it.trackId, it.name) in inputs.unencryptedTracks }
        .map { it.identity }
        .toSet()
    val others = inputs.transportParticipants
        .filter { it.identity in authorizedIdentities && !it.isOnHold && it.identity !in refused + inputs.identitiesWithEncryptionFailure }
        .map { it.identity }
    val own = (inputs.transportLocalIdentity ?: inputs.ownIdentity).takeIf { isMicrophoneWanted && inputs.isMicrophoneEnabled }
    return (others + listOfNotNull(own)).groupBy { userIds[it] ?: userId(it) }.mapValues { (_, identities) -> identities.toSet() }
}
