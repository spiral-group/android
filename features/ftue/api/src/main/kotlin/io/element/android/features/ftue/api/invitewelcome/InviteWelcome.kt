/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.api.invitewelcome

import android.os.Parcelable
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import io.element.android.libraries.architecture.FeatureEntryPoint
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.flow.StateFlow
import kotlinx.parcelize.Parcelize

/**
 * The welcome a person invited to Spiral is owed after sign-up (W10 § 3.7, A12-4): the platform says whether it is owed, and the app
 * shows it once. One per session.
 */
interface InviteWelcomeOffers {
    /** Who invited the person, read before it is offered, while their welcome waits to be shown in this run; `null` otherwise. */
    val offer: StateFlow<Inviter?>

    /** The welcome is really on screen: never shown again on this device, then recorded on the platform. */
    fun onShown()

    /** The person closed it (Later, or a chat opened): it is not offered again in this run. */
    fun onClosed()
}

/** The person who invited, as their profile was read before the welcome is offered: the page has its words from the first frame. */
@Parcelize
data class Inviter(val userId: UserId, val displayName: String?, val avatarUrl: String?) : Parcelable {
    /** The navigation prints its targets in the log: nobody's name goes there. */
    override fun toString(): String = "Inviter"
}

/** The welcome's cover. Back does nothing: the person answers with Message or Later. */
interface InviteWelcomeEntryPoint : FeatureEntryPoint {
    fun createNode(parentNode: Node, buildContext: BuildContext, inviter: Inviter, callback: Callback): Node

    interface Callback : Plugin {
        /** Later: the cover goes, Chats stays. */
        fun onLater()

        /** The chat with the inviter, found or made: the cover goes and the chat opens. */
        fun onChatOpened(roomId: RoomId)
    }
}
