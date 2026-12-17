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
import com.bumble.appyx.navmodel.backstack.operation.push
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.test.FakeElementCallEntryPoint
import io.element.android.features.knockrequests.test.FakeKnockRequestsListEntryPoint
import io.element.android.features.messages.test.FakeMessagesEntryPoint
import io.element.android.features.poll.test.history.FakePollHistoryEntryPoint
import io.element.android.features.reportroom.test.FakeReportRoomEntryPoint
import io.element.android.features.rolesandpermissions.test.FakeChangeRoomMemberRolesEntryPoint
import io.element.android.features.rolesandpermissions.test.FakeRolesAndPermissionsEntryPoint
import io.element.android.features.roomdetails.api.RoomDetailsEntryPoint
import io.element.android.features.roomdetails.impl.RoomDetailsFlowNode
import io.element.android.features.roomdetails.impl.RoomDetailsFlowNode.NavTarget
import io.element.android.features.roomdetails.impl.RoomDetailsNode
import io.element.android.features.roomdetailsedit.test.FakeRoomDetailsEditEntryPoint
import io.element.android.features.roomtools.api.RoomToolsEntryPoint
import io.element.android.features.roomtools.api.RoomToolsTarget
import io.element.android.features.roomtools.test.FakeRoomToolsEntryPoint
import io.element.android.features.securityandprivacy.test.FakeSecurityAndPrivacyEntryPoint
import io.element.android.features.verifysession.test.FakeOutgoingVerificationEntryPoint
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.mediaviewer.test.FakeMediaGalleryEntryPoint
import io.element.android.libraries.mediaviewer.test.FakeMediaViewerEntryPoint
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.FakeParentNode
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

/** The Agents row's way (A20, W6 S10): the chat's tools over the details, a profile from them over the details, and Back to the details. */
class RoomDetailsRoomToolsNavigationTest : RobolectricTest() {
    private val member = UserId("@agent-scout:spiral.md")

    @Test
    fun `the details' Agents row pushes the chat's tools, through the callback the details are made with`() {
        val given = mutableListOf<Plugin>()
        // The parent's graph makes the details: what they are made with is kept, and nothing else of them is needed here
        val graph = NodeFactoriesBindings {
            mapOf(
                RoomDetailsNode::class to AssistedNodeFactory<Node> { _, plugins ->
                    given += plugins
                    throw NotNeeded()
                }
            )
        }
        val buildContext = BuildContext(AncestryInfo.Child(anchor = FakeParentNode(graph)), null, NodeCustomisationDirectoryImpl())
        val flow = createFlowNode(FakeRoomToolsEntryPoint(), buildContext)
        try {
            flow.resolve(NavTarget.RoomDetails, BuildContext.root(null))
        } catch (_: NotNeeded) {
            // The details themselves aren't made
        }
        given.filterIsInstance<RoomDetailsNode.Callback>().single().navigateToRoomTools()
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.RoomTools)
    }

    private class NotNeeded : RuntimeException()

    @Test
    fun `the tools open as the chat's sheet, and Back from them is the details`() {
        val targets = mutableListOf<RoomToolsTarget>()
        val flow = createFlowNode(FakeRoomToolsEntryPoint { _, buildContext, target, _ ->
            targets += target
            Node(buildContext)
        })
        flow.backstack.push(NavTarget.RoomTools)
        flow.resolve(NavTarget.RoomTools, BuildContext.root(null))
        assertThat(targets).containsExactly(RoomToolsTarget.Sheet)
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.RoomTools)
        flow.backstack.pop()
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.RoomDetails)
    }

    @Test
    fun `a profile from the tools takes their place over the details, and Back from it is the details`() {
        var callback: RoomToolsEntryPoint.Callback? = null
        val flow = createFlowNode(FakeRoomToolsEntryPoint { _, buildContext, _, given ->
            callback = given
            Node(buildContext)
        })
        flow.backstack.push(NavTarget.RoomTools)
        flow.resolve(NavTarget.RoomTools, BuildContext.root(null))
        checkNotNull(callback).navigateToProfile(member)
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.RoomMemberDetails(member))
        // The tools were taken off first: Back from the profile is the details, not the tools
        flow.backstack.pop()
        assertThat(flow.backstack.activeElement).isEqualTo(NavTarget.RoomDetails)
    }

    private fun createFlowNode(roomTools: RoomToolsEntryPoint, buildContext: BuildContext = BuildContext.root(null)) = RoomDetailsFlowNode(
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
        messagesEntryPoint = FakeMessagesEntryPoint(),
        knockRequestsListEntryPoint = FakeKnockRequestsListEntryPoint(),
        mediaViewerEntryPoint = FakeMediaViewerEntryPoint(),
        mediaGalleryEntryPoint = FakeMediaGalleryEntryPoint(),
        outgoingVerificationEntryPoint = FakeOutgoingVerificationEntryPoint(),
        reportRoomEntryPoint = FakeReportRoomEntryPoint(),
        changeRoomMemberRolesEntryPoint = FakeChangeRoomMemberRolesEntryPoint(),
        rolesAndPermissionsEntryPoint = FakeRolesAndPermissionsEntryPoint(),
        securityAndPrivacyEntryPoint = FakeSecurityAndPrivacyEntryPoint(),
        roomDetailsEditEntryPoint = FakeRoomDetailsEditEntryPoint(),
        roomToolsEntryPoint = roomTools,
    )
}
