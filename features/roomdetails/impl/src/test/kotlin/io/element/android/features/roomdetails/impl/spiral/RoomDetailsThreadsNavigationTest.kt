/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import com.bumble.appyx.core.modality.AncestryInfo
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.activeElement
import com.bumble.appyx.navmodel.backstack.operation.pop
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.test.FakeElementCallEntryPoint
import io.element.android.features.knockrequests.test.FakeKnockRequestsListEntryPoint
import io.element.android.features.messages.api.MessagesEntryPoint
import io.element.android.features.poll.test.history.FakePollHistoryEntryPoint
import io.element.android.features.reportroom.test.FakeReportRoomEntryPoint
import io.element.android.features.rolesandpermissions.test.FakeChangeRoomMemberRolesEntryPoint
import io.element.android.features.rolesandpermissions.test.FakeRolesAndPermissionsEntryPoint
import io.element.android.features.roomdetails.api.RoomDetailsEntryPoint
import io.element.android.features.roomdetails.impl.RoomDetailsFlowNode
import io.element.android.features.roomdetails.impl.RoomDetailsFlowNode.NavTarget
import io.element.android.features.roomdetails.impl.RoomDetailsNode
import io.element.android.features.roomdetailsedit.test.FakeRoomDetailsEditEntryPoint
import io.element.android.features.roomtools.test.FakeRoomToolsEntryPoint
import io.element.android.features.securityandprivacy.test.FakeSecurityAndPrivacyEntryPoint
import io.element.android.features.verifysession.test.FakeOutgoingVerificationEntryPoint
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.mediaviewer.test.FakeMediaGalleryEntryPoint
import io.element.android.libraries.mediaviewer.test.FakeMediaViewerEntryPoint
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The Threads row's way (decision 344): the room's threads list over the details, and Back from it is the details. */
class RoomDetailsThreadsNavigationTest : RobolectricTest() {
    @Test
    fun `the details' Threads row pushes the threads list, through the callback the details are made with`() {
        val given = mutableListOf<Plugin>()
        val graph = NodeFactoriesBindings {
            mapOf(
                RoomDetailsNode::class to AssistedNodeFactory<Node> { _, plugins ->
                    given += plugins
                    throw NotNeeded()
                }
            )
        }
        val buildContext = BuildContext(AncestryInfo.Child(anchor = FakeParentNode(graph)), null, NodeCustomisationDirectoryImpl())
        val flow = createFlowNode(RecordingMessagesEntryPoint(), buildContext)
        try {
            flow.resolve(NavTarget.RoomDetails, BuildContext.root(null))
        } catch (_: NotNeeded) {
            // The details themselves aren't made
        }
        given.filterIsInstance<RoomDetailsNode.Callback>().single().navigateToThreadsList()
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.ThreadsList)
        flow.backstack.pop()
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.RoomDetails)
    }

    @Test
    fun `the threads list is the room's messages flow opened at its threads list`() {
        val messages = RecordingMessagesEntryPoint()
        val flow = createFlowNode(messages)
        flow.resolve(NavTarget.ThreadsList, BuildContext.root(null))
        assertThat(messages.targets).containsExactly(MessagesEntryPoint.InitialTarget.ThreadsList)
    }

    private class NotNeeded : RuntimeException()

    private class RecordingMessagesEntryPoint : MessagesEntryPoint {
        val targets = mutableListOf<MessagesEntryPoint.InitialTarget>()

        override fun createNode(
            parentNode: Node,
            buildContext: BuildContext,
            params: MessagesEntryPoint.Params,
            callback: MessagesEntryPoint.Callback,
        ): Node {
            targets += params.initialTarget
            return Node(buildContext)
        }
    }

    private fun createFlowNode(messages: MessagesEntryPoint, buildContext: BuildContext = BuildContext.root(null)) = RoomDetailsFlowNode(
        buildContext = buildContext,
        plugins = listOf(
            RoomDetailsEntryPoint.Params(initialElement = RoomDetailsEntryPoint.InitialTarget.RoomDetails),
            object : RoomDetailsEntryPoint.Callback {
                override fun onDone() = lambdaError()
                override fun navigateToGlobalNotificationSettings() = lambdaError()
                override fun navigateToDeveloperSettings() = lambdaError()
                override fun navigateToRoom(roomId: RoomId, serverNames: List<String>, clearBackStack: Boolean) = lambdaError()
                override fun handlePermalinkClick(data: PermalinkData, pushToBackstack: Boolean) = lambdaError()
                override fun startForwardEventFlow(eventId: EventId) = lambdaError()
            },
        ),
        pollHistoryEntryPoint = FakePollHistoryEntryPoint(),
        elementCallEntryPoint = FakeElementCallEntryPoint(),
        room = FakeJoinedRoom(),
        analyticsService = FakeAnalyticsService(),
        messagesEntryPoint = messages,
        knockRequestsListEntryPoint = FakeKnockRequestsListEntryPoint(),
        mediaViewerEntryPoint = FakeMediaViewerEntryPoint(),
        mediaGalleryEntryPoint = FakeMediaGalleryEntryPoint(),
        outgoingVerificationEntryPoint = FakeOutgoingVerificationEntryPoint(),
        reportRoomEntryPoint = FakeReportRoomEntryPoint(),
        changeRoomMemberRolesEntryPoint = FakeChangeRoomMemberRolesEntryPoint(),
        rolesAndPermissionsEntryPoint = FakeRolesAndPermissionsEntryPoint(),
        securityAndPrivacyEntryPoint = FakeSecurityAndPrivacyEntryPoint(),
        roomDetailsEditEntryPoint = FakeRoomDetailsEditEntryPoint(),
        roomToolsEntryPoint = FakeRoomToolsEntryPoint(),
    )
}
