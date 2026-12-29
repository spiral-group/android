/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.hometabs.api

import androidx.compose.runtime.Immutable
import io.element.android.features.agents.api.AgentsInitialTarget
import io.element.android.features.feed.api.FeedTarget
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.permalink.PermalinkData

/** What a tab asks the session's flow to push. Feed and Agents add their own with their modules. */
@Immutable
sealed interface HomeRoute {
    data object StartChat : HomeRoute

    /** The person has no recovery key any more: a new digital identity. */
    data object ResetEncryption : HomeRoute

    data class Settings(val target: SettingsTarget) : HomeRoute

    /** The Agents tab's root, with nothing over Home: the catalogue's «Create an agent» (I7 § 1.4; iOS `presentAgentsTab`). */
    data object AgentsTab : HomeRoute

    /** A screen of the Agents tab over Home. */
    data class Agents(val target: AgentsInitialTarget) : HomeRoute

    /** A page of the Feed tab over Home. */
    data class Feed(val target: FeedTarget) : HomeRoute

    /** A person, room or message link tapped on a tab without a room (the feed's posts): as a link from outside (W2 § 5.1). */
    data class Link(val permalink: PermalinkData) : HomeRoute

    /** The chat [roomId], at [eventId] if there is one, over the tab it was asked from, Back returning there: a call's chat, at the call. */
    data class Chat(val roomId: RoomId, val eventId: EventId? = null) : HomeRoute

    /**
     * The generation thread [threadId] of the DM [roomId] over the chat [overRoomId] it was opened from, Back returning there (I6 § 2.2
     * step 7).
     */
    data class Thread(val roomId: RoomId, val threadId: ThreadId, val overRoomId: RoomId) : HomeRoute

    /**
     * The person's agent DM [roomId], still an invite, over the chat a post's thread was asked from: its page, whose Start is the person's
     * own accept (ADR-0017), Back returning to that chat.
     */
    data class AgentInvite(val roomId: RoomId) : HomeRoute

    /**
     * The post [postId] went from the generation thread on top, of the DM [threadRoomId], into the chat [roomId] it was opened over: that
     * chat, on the post, in place of the thread and of the chat under it (I6 § 2.6.8).
     */
    data class PublishedPost(val threadRoomId: RoomId, val roomId: RoomId, val postId: EventId) : HomeRoute
}

/** The pages that the Settings tab opens over Home. The ones that Spiral adds come with their screens. */
enum class SettingsTarget {
    EditProfile,
    InviteToSpiral,
    PhoneNumber,
    Encryption,
    ScreenLock,
    Security,
    Privacy,
    Notifications,
    YourData,
    AppearanceAndMedia,
    About,
    SignOut,
    DeleteAccount,
    DeveloperSettings,
}
