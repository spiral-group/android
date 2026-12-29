/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.compose.runtime.Composable
import com.bumble.appyx.core.modality.AncestryInfo // AGENT-PLATFORM
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.EmptyNodeView // AGENT-PLATFORM
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import com.bumble.appyx.navmodel.backstack.BackStack // AGENT-PLATFORM
import com.bumble.appyx.navmodel.backstack.active // AGENT-PLATFORM
import com.bumble.appyx.navmodel.backstack.operation.pop // AGENT-PLATFORM
import com.bumble.appyx.navmodel.backstack.operation.push // AGENT-PLATFORM
import com.bumble.appyx.testing.junit4.util.MainDispatcherRule
import com.bumble.appyx.utils.customisations.NodeCustomisationDirectoryImpl // AGENT-PLATFORM
import com.google.common.truth.Truth.assertThat
import io.element.android.features.call.test.FakeElementCallEntryPoint
import io.element.android.features.forward.test.FakeForwardEntryPoint
import io.element.android.features.ftue.api.SessionVerificationEntryPoint // AGENT-PLATFORM
import io.element.android.features.hometabs.api.HomeRoute // AGENT-PLATFORM
import io.element.android.features.knockrequests.test.FakeKnockRequestsListEntryPoint
import io.element.android.features.location.test.FakeLocationService
import io.element.android.features.location.test.FakeShareLocationEntryPoint
import io.element.android.features.location.test.FakeShowLocationEntryPoint
import io.element.android.features.messages.api.MessagesEntryPoint
import io.element.android.features.messages.impl.pinned.banner.createPinnedEventsTimelineProvider
import io.element.android.features.messages.impl.report.ReportMessageNode // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.drafts.SpiralCatalogueOpens // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.drafts.SpiralPostHostsHarness // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.drafts.SpiralSessionVerificationAsks // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.media.MediaReplyRequests // AGENT-PLATFORM
import io.element.android.features.messages.impl.timeline.createTimelineController
import io.element.android.features.poll.test.create.FakeCreatePollEntryPoint
import io.element.android.features.roomtools.test.FakeRoomToolsEntryPoint // AGENT-PLATFORM
import io.element.android.features.spiralcatalog.api.SpiralCatalogEntryPoint // AGENT-PLATFORM
import io.element.android.features.spiralcatalog.test.FakeSpiralCatalogEntryPoint // AGENT-PLATFORM
import io.element.android.features.spiralpost.api.SpiralPostViewers // AGENT-PLATFORM
import io.element.android.libraries.androidutils.system.DeviceHasVulkanSupport
import io.element.android.libraries.architecture.AssistedNodeFactory // AGENT-PLATFORM
import io.element.android.libraries.architecture.NodeFactoriesBindings // AGENT-PLATFORM
import io.element.android.libraries.architecture.spiral.KeptForms // AGENT-PLATFORM
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles // AGENT-PLATFORM
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.ui.messages.RoomMemberProfilesCache
import io.element.android.libraries.matrix.ui.messages.RoomNamesCache
import io.element.android.libraries.mediaviewer.test.FakeMediaViewerEntryPoint
import io.element.android.libraries.textcomposer.mentions.MentionSpanTheme
import io.element.android.libraries.textcomposer.mentions.MentionSpanUpdater
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.node.FakeParentNode // AGENT-PLATFORM
import io.element.android.tests.testutils.node.TestParentNode
import io.element.android.tests.testutils.testCoroutineDispatchers
import io.mockk.mockk
import kotlinx.coroutines.async // AGENT-PLATFORM
import kotlinx.coroutines.flow.MutableStateFlow // AGENT-PLATFORM
import kotlinx.coroutines.flow.flowOf // AGENT-PLATFORM
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent // AGENT-PLATFORM
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class DefaultMessagesEntryPointTest {
    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `test node builder`() = runTest {
        val entryPoint = DefaultMessagesEntryPoint()
        val parentNode = TestParentNode.create { buildContext, plugins -> aMessagesFlowNode(buildContext, plugins) } // AGENT-PLATFORM
        val callback = object : MessagesEntryPoint.Callback {
            override fun navigateToRoomDetails() = lambdaError()
            override fun navigateToRoomMemberDetails(userId: UserId) = lambdaError()
            override fun handlePermalinkClick(data: PermalinkData, pushToBackstack: Boolean) = lambdaError()
            override fun forwardEvent(eventId: EventId) = lambdaError()
            override fun navigateToRoom(roomId: RoomId) = lambdaError()
            override fun navigateToDeveloperSettings() = lambdaError()
        }
        val initialTarget = MessagesEntryPoint.InitialTarget.Messages(focusedEventId = AN_EVENT_ID)
        val params = MessagesEntryPoint.Params(initialTarget)
        val result = entryPoint.createNode(
            parentNode = parentNode,
            buildContext = BuildContext.root(null),
            params = params,
            callback = callback,
        )
        assertThat(result).isInstanceOf(MessagesFlowNode::class.java)
        assertThat(result.plugins).contains(MessagesEntryPoint.Params(initialTarget))
        assertThat(result.plugins).contains(callback)
    }

    @Test
    fun `test initial target to nav target mapping`() {
        assertThat(MessagesEntryPoint.InitialTarget.Messages(focusedEventId = AN_EVENT_ID).toNavTarget())
            .isEqualTo(MessagesFlowNode.NavTarget.Messages(focusedEventId = AN_EVENT_ID))
        assertThat(MessagesEntryPoint.InitialTarget.PinnedMessages.toNavTarget())
            .isEqualTo(MessagesFlowNode.NavTarget.PinnedMessagesList)
        // AGENT-PLATFORM: room details' Threads row (W10 § 7, decision 344)
        assertThat(MessagesEntryPoint.InitialTarget.ThreadsList.toNavTarget())
            .isEqualTo(MessagesFlowNode.NavTarget.ThreadsList)
        // AGENT-PLATFORM: the room under the catalogue, which the flow pushes over it (I7 § 5)
        assertThat(MessagesEntryPoint.InitialTarget.Catalogue(templateId = "dots").toNavTarget())
            .isEqualTo(MessagesFlowNode.NavTarget.Messages(focusedEventId = null))
    }

    // AGENT-PLATFORM: «+» with one agent opens the catalogue over the room (I7 § 1.1)
    @Test
    fun `an open of the catalogue pushes it onto the room's flow`() = runTest {
        val backstack = BackStack<MessagesFlowNode.NavTarget>(
            initialElement = MessagesFlowNode.NavTarget.Messages(focusedEventId = AN_EVENT_ID),
            savedStateMap = null,
        )
        val opens = SpiralCatalogueOpens()
        opens.openIn(backstack, backgroundScope)
        runCurrent()

        opens.open()
        runCurrent()

        assertThat(backstack.elements.value.last().key.navTarget).isEqualTo(MessagesFlowNode.NavTarget.Catalogue(templateId = null))
    }

    // AGENT-PLATFORM: a catalogue link opens the room with the catalogue over it, once, not when its stack is restored (I7 § 5)
    @Test
    fun `a room opened for a catalogue link puts the catalogue over it, once`() {
        val link = MessagesEntryPoint.InitialTarget.Catalogue(templateId = "dots")

        assertThat(link.catalogueToOpen(BuildContext.root(null))).isEqualTo(MessagesFlowNode.NavTarget.Catalogue(templateId = "dots"))
        assertThat(link.catalogueToOpen(BuildContext.root(savedStateMap = emptyMap()))).isNull()
        assertThat(MessagesEntryPoint.InitialTarget.Messages(focusedEventId = null).catalogueToOpen(BuildContext.root(null))).isNull()
    }

    // AGENT-PLATFORM: I7 row 23, the room a catalogue link opened is built with the catalogue over it, asked for the link's template (§ 5 step 4)
    @Test
    fun `a room built for a catalogue link has the catalogue on that template over it`() = runTest {
        var asked: SpiralCatalogEntryPoint.Params? = null
        val catalogEntryPoint = FakeSpiralCatalogEntryPoint { _, buildContext, params, _ ->
            asked = params
            Node(buildContext, view = EmptyNodeView)
        }
        val plugins = listOf(MessagesEntryPoint.Params(MessagesEntryPoint.InitialTarget.Catalogue(templateId = "dots")), roomCallback)
        // The room's own screen under the catalogue needs the room's graph: a stand-in is enough here
        val graph = NodeFactoriesBindings { mapOf(MessagesNode::class to AssistedNodeFactory { _, _ -> mockk<MessagesNode>(relaxed = true) }) }
        val buildContext = BuildContext(AncestryInfo.Child(anchor = FakeParentNode(graph)), null, NodeCustomisationDirectoryImpl())
        val node = aMessagesFlowNode(buildContext, plugins, catalogEntryPoint).apply { onBuilt() }

        val stack = node.backstack.elements.value.map { it.key.navTarget }
        assertThat(stack).containsExactly(
            MessagesFlowNode.NavTarget.Messages(focusedEventId = null),
            MessagesFlowNode.NavTarget.Catalogue(templateId = "dots"),
        ).inOrder()
        node.resolve(stack.last(), BuildContext.root(null))
        assertThat(asked).isEqualTo(SpiralCatalogEntryPoint.Params("dots"))
    }

    // AGENT-PLATFORM: ✕ or Back on the catalogue's root closes it, back on the room (I7 § 1.1 step 4)
    @Test
    fun `the catalogue's close pops it off the room's flow`() = runTest {
        var catalogueCallback: SpiralCatalogEntryPoint.Callback? = null
        var asked: SpiralCatalogEntryPoint.Params? = null
        val catalogEntryPoint = FakeSpiralCatalogEntryPoint { _, buildContext, params, callback ->
            asked = params
            catalogueCallback = callback
            Node(buildContext, view = EmptyNodeView)
        }
        val plugins = listOf(MessagesEntryPoint.Params(MessagesEntryPoint.InitialTarget.Messages(focusedEventId = null)), roomCallback)
        val node = aMessagesFlowNode(BuildContext.root(null), plugins, catalogEntryPoint)
        node.backstack.push(MessagesFlowNode.NavTarget.Catalogue(templateId = "dots"))

        node.resolve(MessagesFlowNode.NavTarget.Catalogue(templateId = "dots"), BuildContext.root(null))
        assertThat(asked).isEqualTo(SpiralCatalogEntryPoint.Params("dots"))
        catalogueCallback!!.onClose()

        assertThat(node.backstack.active?.key?.navTarget).isEqualTo(MessagesFlowNode.NavTarget.Messages(focusedEventId = null))
    }

    // AGENT-PLATFORM: a template sent from the catalogue closes it, and the room goes to the post once in front (I7 § 2.4)
    @Test
    fun `a template sent from the catalogue closes it, and the room is to go to its post`() = runTest {
        val hosts = SpiralPostHostsHarness()
        val node = catalogueOver(hosts)

        catalogue!!.onPublished(EventId("\$sent"))

        assertThat(node.backstack.active?.key?.navTarget).isEqualTo(MessagesFlowNode.NavTarget.Messages(focusedEventId = null))
        assertThat(hosts.openedThreads.publishedPosts.value).containsExactly(hosts.group, EventId("\$sent"))
    }

    // AGENT-PLATFORM: «Create an agent» opens the Agents tab's root, which takes the place of the room's flow (I7 § 1.4, iOS `presentAgentsTab`)
    @Test
    fun `create an agent on the catalogue opens the Agents tab`() = runTest {
        val hosts = SpiralPostHostsHarness()
        catalogueOver(hosts)

        catalogue!!.onShowAgents()

        assertThat(hosts.routes.opened).containsExactly(HomeRoute.AgentsTab)
    }

    private var catalogue: SpiralCatalogEntryPoint.Callback? = null

    /** A room's flow with its catalogue pushed and resolved, its callback in [catalogue]. */
    private fun TestScope.catalogueOver(hosts: SpiralPostHostsHarness): MessagesFlowNode {
        val catalogEntryPoint = FakeSpiralCatalogEntryPoint { _, buildContext, _, callback ->
            catalogue = callback
            Node(buildContext, view = EmptyNodeView)
        }
        val plugins = listOf(MessagesEntryPoint.Params(MessagesEntryPoint.InitialTarget.Messages(focusedEventId = null)), roomCallback)
        val node = aMessagesFlowNode(BuildContext.root(null), plugins, catalogEntryPoint, hosts)
        node.backstack.push(MessagesFlowNode.NavTarget.Catalogue(templateId = null))
        node.resolve(MessagesFlowNode.NavTarget.Catalogue(templateId = null), BuildContext.root(null))
        return node
    }

    // AGENT-PLATFORM: one room callback that no test expects to be called
    private val roomCallback = object : MessagesEntryPoint.Callback {
        override fun navigateToRoomDetails() = lambdaError()
        override fun navigateToRoomMemberDetails(userId: UserId) = lambdaError()
        override fun handlePermalinkClick(data: PermalinkData, pushToBackstack: Boolean) = lambdaError()
        override fun forwardEvent(eventId: EventId) = lambdaError()
        override fun navigateToRoom(roomId: RoomId) = lambdaError()
        override fun navigateToDeveloperSettings() = lambdaError()
    }

    // AGENT-PLATFORM: «Review» on a move refused because this session isn't verified opens Element's chooser over the room
    @Test
    fun `an ask for this session's verification pushes it onto the room's flow`() = runTest {
        val backstack = BackStack<MessagesFlowNode.NavTarget>(
            initialElement = MessagesFlowNode.NavTarget.Messages(focusedEventId = AN_EVENT_ID),
            savedStateMap = null,
        )
        asks.openIn(backstack, backgroundScope)
        runCurrent()

        asks.ask()
        runCurrent()

        assertThat(backstack.elements.value.last().key.navTarget).isEqualTo(MessagesFlowNode.NavTarget.VerifyThisSession)
    }

    // AGENT-PLATFORM: 1.0.5, a route from outside waits while the room's flow shows Report a message, and goes on when it closes
    @Test
    fun `report a message on the room's flow holds a route from outside until it closes`() = runTest {
        val forms = KeptForms()
        val graph = NodeFactoriesBindings {
            mapOf(
                MessagesNode::class to AssistedNodeFactory { _, _ -> mockk<MessagesNode>(relaxed = true) },
                ReportMessageNode::class to AssistedNodeFactory { _, _ -> mockk<ReportMessageNode>(relaxed = true) },
            )
        }
        val buildContext = BuildContext(AncestryInfo.Child(anchor = FakeParentNode(graph)), null, NodeCustomisationDirectoryImpl())
        val plugins = listOf(MessagesEntryPoint.Params(MessagesEntryPoint.InitialTarget.Messages(focusedEventId = null)), roomCallback)
        val node = aMessagesFlowNode(buildContext, plugins, keptForms = forms).apply { onBuilt() }
        node.backstack.push(MessagesFlowNode.NavTarget.ReportMessage(AN_EVENT_ID, A_USER_ID))
        runCurrent()
        val route = backgroundScope.async { forms.awaitNone() }
        runCurrent()
        assertThat(route.isCompleted).isFalse()

        node.backstack.pop()
        runCurrent()
        assertThat(route.await()).isTrue()
    }

    // AGENT-PLATFORM: one place for the node's construction
    private val asks = SpiralSessionVerificationAsks()
    private val sessionVerificationEntryPoint = object : SessionVerificationEntryPoint {
        override fun createNode(parentNode: Node, buildContext: BuildContext, callback: SessionVerificationEntryPoint.Callback): Node =
            lambdaError()
    }

    private fun TestScope.aMessagesFlowNode(
        buildContext: BuildContext,
        plugins: List<Plugin>,
        spiralCatalogEntryPoint: SpiralCatalogEntryPoint = FakeSpiralCatalogEntryPoint(), // AGENT-PLATFORM
        spiralPostHosts: SpiralPostHostsHarness = SpiralPostHostsHarness(), // AGENT-PLATFORM
        keptForms: KeptForms = KeptForms(), // AGENT-PLATFORM
    ) =
    MessagesFlowNode(
        buildContext = buildContext,
        plugins = plugins,
        roomListService = FakeRoomListService(),
        sessionId = A_SESSION_ID,
        spiralPostViewers = object : SpiralPostViewers { // AGENT-PLATFORM: a post open full screen (W9 § 4.8)
            override val isOpen = MutableStateFlow(false) // AGENT-PLATFORM
        }, // AGENT-PLATFORM
        shareLocationEntryPoint = FakeShareLocationEntryPoint(),
        showLocationEntryPoint = FakeShowLocationEntryPoint(),
        createPollEntryPoint = FakeCreatePollEntryPoint(),
        elementCallEntryPoint = FakeElementCallEntryPoint(),
        mediaViewerEntryPoint = FakeMediaViewerEntryPoint(),
        forwardEntryPoint = FakeForwardEntryPoint(),
        analyticsService = FakeAnalyticsService(),
        locationService = FakeLocationService(),
        room = FakeBaseRoom(),
        roomMemberProfilesCache = RoomMemberProfilesCache(),
        roomNamesCache = RoomNamesCache(),
        templateTitles = SpiralTemplateTitles.None, // AGENT-PLATFORM
        mentionSpanUpdater = object : MentionSpanUpdater {
            override fun updateMentionSpans(text: CharSequence) = text

            @Composable
            override fun rememberMentionSpans(text: CharSequence) = text
        },
        mentionSpanTheme = MentionSpanTheme(A_USER_ID),
        pinnedEventsTimelineProvider = createPinnedEventsTimelineProvider(),
        timelineController = createTimelineController(),
        knockRequestsListEntryPoint = FakeKnockRequestsListEntryPoint(),
        roomToolsEntryPoint = FakeRoomToolsEntryPoint(), // AGENT-PLATFORM
        dateFormatter = FakeDateFormatter(),
        coroutineDispatchers = testCoroutineDispatchers(),
        hasVulkanSupport = DeviceHasVulkanSupport(mockk(relaxed = true)),
        mediaReplyRequests = MediaReplyRequests(), // AGENT-PLATFORM
        sessionVerificationEntryPoint = sessionVerificationEntryPoint, // AGENT-PLATFORM
        sessionVerificationAsks = asks, // AGENT-PLATFORM
        spiralCatalogEntryPoint = spiralCatalogEntryPoint, // AGENT-PLATFORM
        spiralCatalogueOpens = SpiralCatalogueOpens(), // AGENT-PLATFORM
        spiralPostHosts = spiralPostHosts.hosts, // AGENT-PLATFORM
        keptForms = keptForms, // AGENT-PLATFORM
        sessionVerificationKeptStep = { flowOf(false) }, // AGENT-PLATFORM
    )
}
