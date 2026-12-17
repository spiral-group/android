/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.joinroom.impl

import io.element.android.libraries.agents.api.AssistantInviteCandidate
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType

/** An invite to a chat with one is drawn as who sent it, as in Chats: round, and the Peek for an agent. Its room has no heroes yet. */
internal fun ContentState.Loaded.spiralAvatarData(size: AvatarSize): AvatarData {
    val inviter = (joinAuthorisationStatus as? JoinAuthorisationStatus.IsInvited)?.inviteSender
    return if (isDm && inviter != null) avatarData(size).copy(id = inviter.userId.value) else avatarData(size)
}

internal fun ContentState.Loaded.spiralAvatarType(): AvatarType = if (isSpace) AvatarType.Space() else AvatarType.Room(isDm = isDm)

private val ContentState.Loaded.isDm: Boolean
    get() = (details as? LoadedDetails.Room)?.isDm == true

/** A direct invite from an assistant's id: whose assistant it is decides what the screen offers (W5 § 12). */
internal fun ContentState.assistantInviteCandidate(): AssistantInviteCandidate? {
    val loaded = this as? ContentState.Loaded ?: return null
    val inviter = (loaded.joinAuthorisationStatus as? JoinAuthorisationStatus.IsInvited)?.inviteSender?.userId ?: return null
    return AssistantInviteCandidate(loaded.roomId, inviter).takeIf { AssistantInvite.isCandidate(inviter.value, loaded.isDm) }
}

/** A direct invite whose sender isn't known may be the person's assistant's: nothing declines it. */
internal fun ContentState.isDirectInviteWithoutSender(): Boolean {
    val loaded = this as? ContentState.Loaded ?: return false
    val invited = loaded.joinAuthorisationStatus as? JoinAuthorisationStatus.IsInvited ?: return false
    return loaded.isDm && invited.inviteSender == null
}
