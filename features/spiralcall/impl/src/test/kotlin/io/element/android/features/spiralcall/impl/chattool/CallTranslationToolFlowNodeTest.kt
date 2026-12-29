/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.spiralcall.impl.chattool

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runAndroidComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.bumble.appyx.core.composable.PermanentChild
import com.bumble.appyx.core.integration.NodeHost
import com.bumble.appyx.core.integrationpoint.IntegrationPointStub
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.navigation.model.permanent.PermanentNavModel
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.node.ParentNode
import com.bumble.appyx.core.node.node
import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentEntryPoint
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.features.roomtools.test.FakeRoomToolsWriter
import io.element.android.features.spiralcall.api.CallTranslationToolEntryPoint
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.language.aCallLanguage
import io.element.android.features.spiralcall.impl.language.aLanguageOffer
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeToolsApi
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.architecture.AssistedNodeFactory
import io.element.android.libraries.architecture.NodeFactoriesBindings
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.DependencyInjectionGraphOwner
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Test
import org.robolectric.shadows.ShadowLooper

/** The real page and its flow, the AI consent page a stand-in: the question, and the process that dies under it. */
class CallTranslationToolFlowNodeTest : RobolectricTest() {
    private val session = MainScope()
    private val kept = FakeListeningLanguages()
    private val writer = FakeRoomToolsWriter()

    @After
    fun tearDown() = session.cancel()

    @Test
    fun `Allow after the process died under the question still turns it on`() = runAndroidComposeUiTest<ComponentActivity> {
        writer.armResults += ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
        val restoration = shown()
        turnOn()
        waitUntilExactlyOneExists(hasText("Allow"))
        restoration.emulateSaveAndRestore()
        onNodeWithText("Allow").performClick()
        waitUntil {
            // The page's work runs on the main looper, which only moves when it is idled
            ShadowLooper.idleMainLooper()
            kept.kept == "uk"
        }
        assertThat(writer.arms).hasSize(2)
        waitUntilExactlyOneExists(hasText("In this chat's calls you listen in Ukrainian"))
        onNodeWithText("On").assertIsOn()
    }

    @Test
    fun `Not now after the process died keeps the listening and says why nobody translates, and the row asks again`() =
        runAndroidComposeUiTest<ComponentActivity> {
            writer.armResult = ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
            val restoration = shown()
            turnOn()
            waitUntilExactlyOneExists(hasText("Not now"))
            restoration.emulateSaveAndRestore()
            onNodeWithText("Not now").performClick()
            waitUntilExactlyOneExists(hasText("AI isn't allowed yet"))
            onNodeWithText("On").assertIsOn()
            assertThat(kept.kept).isEqualTo("uk")
            assertThat(writer.arms).hasSize(1)
            onNodeWithText("AI isn't allowed yet").assertIsOff().performClick()
            waitUntilExactlyOneExists(hasText("Not now"))
            assertThat(writer.arms).hasSize(2)
        }

    private fun AndroidComposeUiTest<ComponentActivity>.turnOn() {
        waitUntilExactlyOneExists(hasText("Calls in this chat start in the original"))
        onNodeWithText("On").performClick()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.shown() = StateRestorationTester(this).apply {
        setContent { NodeHost(integrationPoint = IntegrationPointStub(), factory = ::Host) }
    }

    /** The graph the flow finds its page in, and the flow itself, as the chat's tools hold it. */
    private inner class Host(buildContext: BuildContext) :
        ParentNode<String>(navModel = PermanentNavModel(navTargets = setOf("flow"), savedStateMap = buildContext.savedStateMap), buildContext = buildContext),
        DependencyInjectionGraphOwner {
        override val graph: Any = NodeFactoriesBindings {
            mapOf(
                CallTranslationToolNode::class to AssistedNodeFactory { context, plugins ->
                    CallTranslationToolNode(context, plugins, ::createCallTranslationToolPresenter)
                }
            )
        }

        override fun resolve(navTarget: String, buildContext: BuildContext): Node =
            CallTranslationToolFlowNode(buildContext, listOf(CallTranslationToolEntryPoint.Params(AGENT, A_ROOM_ID)), AskingEntryPoint)

        @Composable
        override fun View(modifier: Modifier) = PermanentChild(permanentNavModel = navModel as PermanentNavModel<String>, navTarget = "flow")
    }

    private fun createCallTranslationToolPresenter(agentId: AgentId, roomId: RoomId, askAiConsent: () -> Unit): CallTranslationToolPresenter {
        val dispatchers = CoroutineDispatchers(io = Dispatchers.Main, computation = Dispatchers.Main, main = Dispatchers.Main)
        val matrixClient = FakeMatrixClient(sessionCoroutineScope = session)
        val rules = FakeRoomToolsRules(
            parseRoomToolsResult = { ROOM },
            callTranslationWriteResult = ::aCallTranslationWrite,
        )
        val undecided = AiConsent(granted = false, currentVersion = "2", decidedVersion = null)
        val consent = FakeAiConsentService(initialValue = undecided, refreshResult = { AiConsentRead.Known(undecided) })
        val tools = FakeToolsApi(getRoomToolsResult = { AgentPlatformResult.Success("the room".toResponseBody()) })
        val readers = CallTranslationReaders({ FakeAgentPlatformClient(tools = tools) }, rules, kept, dispatchers)
        return CallTranslationToolPresenter(
            agentId = agentId,
            roomId = roomId,
            askAiConsent = askAiConsent,
            callTranslations = CallTranslationStore(matrixClient, readers, kept, writer, rules, consent, FakeAiNotNows()),
            languages = FakeCallLanguages(join = aCallLanguage("uk")).apply { offer.value = aLanguageOffer() },
            agentsStore = FakeAgentsStore(),
            matrixClient = matrixClient,
            sessionCoroutineScope = session,
            dispatchers = dispatchers,
        )
    }

    private object AskingEntryPoint : AiConsentEntryPoint {
        override fun createNode(parentNode: Node, buildContext: BuildContext) = error("the first run's")

        override fun createToolNode(parentNode: Node, buildContext: BuildContext, toolName: Int, callback: AiConsentEntryPoint.ToolCallback) =
            node(buildContext) {
                Column {
                    TextButton(onClick = { callback.onAnswered(true) }) { Text("Allow") }
                    TextButton(onClick = { callback.onAnswered(false) }) { Text("Not now") }
                }
            }
    }

    private companion object {
        val AGENT = AgentId.of("mine")
        val ROOM = RoomToolsRead(
            A_ROOM_ID,
            persistentListOf(RoomToolsAgent(AGENT, "@assistant-me:spiral.test", "Nova", null, isMine = true, tools = persistentListOf())),
        )
    }
}
