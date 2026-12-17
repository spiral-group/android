/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.navigation.NavElements
import com.bumble.appyx.core.navigation.NavKey
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.BackStackElement
import com.bumble.appyx.navmodel.backstack.BackStackElements
import com.bumble.appyx.navmodel.backstack.operation.BackStackOperation
import io.element.android.appnav.LoggedInFlowNode
import io.element.android.appnav.room.RoomFlowNode
import io.element.android.appnav.room.RoomNavigationTarget
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.libraries.architecture.waitForChildAttached
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import kotlinx.coroutines.launch
import kotlinx.parcelize.Parcelize

/*
 * An interactive post's generation flow on the session's stack (I6 § 2.2 step 7, § 2.6.8), one unit with the chat it was opened from: it
 * opens over that chat, Back returns to it, and once a post went from it into that chat, the flow and the chat give way to the chat on
 * the post.
 */

/**
 * The generation thread [HomeRoute.Thread.threadId] of the DM [HomeRoute.Thread.roomId] over the chat it was opened from: inside that
 * chat's own screen when it is the DM itself, so Back returns to the DM and not past it to Chats; else as the DM's screen, the thread
 * alone, over the chat.
 */
internal fun LoggedInFlowNode.openGenerationThread(route: HomeRoute.Thread) {
    lifecycleScope.launch {
        val top = backstack.elements.value.topRoom()
        if (route.overRoomId == route.roomId && top?.roomIdOrAlias == route.roomId.toRoomIdOrAlias()) {
            // Element's own way to a thread over a room's timeline, the one a link to a message in a thread takes
            waitForChildAttached<RoomFlowNode, LoggedInFlowNode.NavTarget> { it == top }.attachThread(route.threadId, focusedEventId = null)
        } else {
            attachRoom(route.roomId.toRoomIdOrAlias(), initialElement = RoomNavigationTarget.Root(threadId = route.threadId))
        }
    }
}

/**
 * The person's agent DM [HomeRoute.AgentInvite.roomId], still an invite, over the chat a post's start came from, Back returning there:
 * the room's own screen shows the invite, the assistant's page for the person's own assistant, whose Start is their accept (ADR-0017).
 */
internal fun LoggedInFlowNode.openAgentInvite(route: HomeRoute.AgentInvite) {
    lifecycleScope.launch { attachRoom(route.roomId.toRoomIdOrAlias()) }
}

/**
 * A post [HomeRoute.PublishedPost.postId] went from the generation thread into the chat it was opened from: the thread's screen, and the
 * chat's screen under it, give way to that chat opened on the post, as a link to the post opens it. It comes in from behind as on Back:
 * returning to the chat as it was and then going to the post showed the chat where the person had left it, then cut to the post. The
 * chat's room is read from [client] first, as the room list hands it over, so that its screen doesn't show the room loading on the way.
 */
internal fun LoggedInFlowNode.landOnPublishedPost(route: HomeRoute.PublishedPost, client: MatrixClient) {
    lifecycleScope.launch {
        val landing = publishedPostLanding(route, client)
        val operation = LandOnPublishedPost(route.threadRoomId, landing)
        if (operation.isApplicable(backstack.elements.value)) backstack.accept(operation) else landing.joinedRoom()?.destroy()
    }
}

/** [landOnPublishedPost]'s chat on the post, with its joined room read from [client] and handed over, as the room list hands it. */
internal suspend fun publishedPostLanding(route: HomeRoute.PublishedPost, client: MatrixClient) = LoggedInFlowNode.NavTarget.Room(
    roomIdOrAlias = route.roomId.toRoomIdOrAlias(),
    initialElement = RoomNavigationTarget.Root(eventId = route.postId, joinedRoom = client.getJoinedRoom(route.roomId)),
)

private fun LoggedInFlowNode.NavTarget.Room.joinedRoom() = (initialElement as? RoomNavigationTarget.Root)?.joinedRoom

/** The room on top of the stack, if a room is. */
private fun NavElements<LoggedInFlowNode.NavTarget, BackStack.State>.topRoom(): LoggedInFlowNode.NavTarget.Room? =
    lastOrNull { it.targetState == BackStack.State.ACTIVE }?.key?.navTarget as? LoggedInFlowNode.NavTarget.Room

/**
 * [landOnPublishedPost]: the thread's room on top ([threadRoomId]) and the chat right under it, when it is [landing]'s room and not the
 * thread's own (a thread opened inside its DM is the same element), are replaced by [landing]. Nothing happens once the thread's room is no
 * longer on top: the person left it while the post went.
 */
@Parcelize
internal class LandOnPublishedPost(
    private val threadRoomId: RoomId,
    private val landing: LoggedInFlowNode.NavTarget.Room,
) : BackStackOperation<LoggedInFlowNode.NavTarget> {
    override fun isApplicable(elements: NavElements<LoggedInFlowNode.NavTarget, BackStack.State>): Boolean =
        elements.topRoom()?.roomIdOrAlias == threadRoomId.toRoomIdOrAlias()

    override fun invoke(elements: BackStackElements<LoggedInFlowNode.NavTarget>): BackStackElements<LoggedInFlowNode.NavTarget> {
        val top = elements.indexOfLast { it.targetState == BackStack.State.ACTIVE }
        val below = elements.getOrNull(top - 1)?.key?.navTarget as? LoggedInFlowNode.NavTarget.Room
        val chatBelow = landing.roomIdOrAlias != threadRoomId.toRoomIdOrAlias() && below?.roomIdOrAlias == landing.roomIdOrAlias
        val kept = elements.filterIndexed { index, _ -> index != top && !(chatBelow && index == top - 1) }
        val comesFromBehind = BackStackElement(
            key = NavKey<LoggedInFlowNode.NavTarget>(landing),
            fromState = BackStack.State.STASHED,
            targetState = BackStack.State.ACTIVE,
            operation = this,
        )
        return kept + comesFromBehind + elements[top].transitionTo(BackStack.State.DESTROYED, this)
    }
}
