/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.navmodel.backstack.operation.replace
import io.element.android.appnav.LoggedInFlowNode
import io.element.android.appnav.RootFlowNode
import io.element.android.appnav.room.RoomNavigationTarget
import io.element.android.features.spiralcatalog.api.SpiralCatalogLinkTarget
import io.element.android.libraries.androidutils.toast.ToastHelper
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.roomselect.api.RoomSelectEntryPoint
import io.element.android.libraries.roomselect.api.RoomSelectMode
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.launch

/*
 * A link to a template of the catalogue on the root stack (I7 § 5): the room picker asks which chat it goes to, and the chosen chat opens
 * over Chats with the catalogue on the template. [RootFlowNode] keeps the one slot a link waits in while nobody is signed in.
 */

/**
 * What [target] says of a catalogue link in the session [sessionId], once [session] has it: a template the catalogue has asks which chat,
 * once Home is there; anything else says why and asks nothing. A picker a former link left up gives way to this one, so one choice opens
 * one room.
 */
internal suspend fun RootFlowNode.openCatalogLink(
    sessionId: SessionId,
    target: SpiralCatalogLinkTarget,
    toastHelper: ToastHelper,
    session: suspend (SessionId) -> LoggedInFlowNode,
) {
    when (target) {
        is SpiralCatalogLinkTarget.Template -> {
            session(sessionId).waitForHome()
            val picker = RootFlowNode.NavTarget.CatalogueRoomSelect(sessionId, target.templateId)
            if (backstack.activeElement is RootFlowNode.NavTarget.CatalogueRoomSelect) backstack.replace(picker) else backstack.push(picker)
        }
        SpiralCatalogLinkTarget.NeedsUpdate -> toastHelper.show(SpiralStrings.screen_room_interactive_post_link_needs_update)
        SpiralCatalogLinkTarget.NotInCatalogue -> toastHelper.show(SpiralStrings.screen_room_interactive_post_link_not_in_catalogue)
        SpiralCatalogLinkTarget.Failed -> toastHelper.show(CommonStrings.error_unknown)
    }
}

/**
 * The person's rooms, one to pick, as iOS's picker; the chosen one opens over Chats with the catalogue on the template, in the session
 * [session] gives.
 */
internal fun RootFlowNode.catalogueRoomSelect(
    navTarget: RootFlowNode.NavTarget.CatalogueRoomSelect,
    buildContext: BuildContext,
    roomSelectEntryPoint: RoomSelectEntryPoint,
    session: suspend (SessionId) -> LoggedInFlowNode,
): Node {
    val callback = object : RoomSelectEntryPoint.Callback {
        override fun onRoomSelected(sessionId: SessionId, roomIds: List<RoomId>) {
            backstack.pop()
            val roomId = roomIds.singleOrNull() ?: return
            lifecycleScope.launch {
                session(sessionId).attachRoom(
                    roomIdOrAlias = roomId.toRoomIdOrAlias(),
                    initialElement = catalogueRoomTarget(navTarget.templateId),
                    clearBackstack = true,
                )
            }
        }

        override fun onCancel() {
            backstack.pop()
        }

        // Only the share mode switches accounts
        override fun onSessionVerificationRequired(sessionId: SessionId) = Unit
    }
    return roomSelectEntryPoint.createNode(
        parentNode = this,
        buildContext = buildContext,
        params = RoomSelectEntryPoint.Params(
            sessionId = navTarget.sessionId,
            // iOS's picker is titled screen_roomlist_main_space_title, «Chats»; this build has no such key, and common_chats says the same
            mode = RoomSelectMode.Spiral(titleRes = CommonStrings.common_chats, confirmRes = CommonStrings.action_continue, filter = null),
            maxNumberOfRooms = 1,
        ),
        callback = callback,
    )
}

/**
 * How the room chosen in a catalogue link's room picker opens, with the catalogue pushed over it on [templateId]'s page (I7 § 5 step 4,
 * `MessagesEntryPoint.InitialTarget.Catalogue`). The one target the link's route opens the room on.
 */
internal fun catalogueRoomTarget(templateId: String): RoomNavigationTarget = RoomNavigationTarget.Root(catalogueTemplateId = templateId)
