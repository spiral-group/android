/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.chattool

import com.google.common.truth.Truth.assertThat
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.test.FakeAiConsentService
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.features.roomtools.test.FakeRoomToolsWriter
import io.element.android.features.spiralcall.impl.language.FakeCallLanguages
import io.element.android.features.spiralcall.impl.language.aCallLanguage
import io.element.android.features.spiralcall.impl.language.aLanguageOffer
import io.element.android.features.spiralcall.impl.ui.SpokenLanguagePageState
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeToolsApi
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.agents.api.tools.CallTranslationGesture
import io.element.android.libraries.agents.api.tools.CallTranslationStep
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.FakeCallTranslationWrite
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test

/** The page over its editor: what it opens, and what comes back to it. What it saves is [CallTranslationEditorTest]'s. */
class CallTranslationToolPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val kept = FakeListeningLanguages()
    private val writer = FakeRoomToolsWriter()
    private val notNows = FakeAiNotNows()
    private val languages = FakeCallLanguages(join = aCallLanguage("uk")).apply { offer.value = aLanguageOffer() }
    private val wanted = mutableListOf<CallTranslationTool>()
    private var consentAsks = 0

    @Test
    fun `it loads, off in my language, and a language picked on the calls' page is saved at once`() = runTest {
        kept.kept = "pl"
        createCallTranslationToolPresenter().test {
            assertThat(awaitItem().content).isEqualTo(CallTranslationToolContent.Loading)
            delay(100)
            val on = expectMostRecentItem()
            val content = on.content as CallTranslationToolContent.Loaded
            assertThat(on.agentName).isEqualTo("Nova")
            assertThat(content.isOn).isTrue()
            assertThat(content.isFallbackOn).isFalse()
            assertThat(content.languageCatalogName).isEqualTo("Polish")

            on.eventSink(CallTranslationToolEvent.OpenLanguages)
            delay(100)
            val open = expectMostRecentItem()
            assertThat(open.languages).isEqualTo(SpokenLanguagePageState(aLanguageOffer(selected = "pl"), isFailed = false))
            open.eventSink(CallTranslationToolEvent.PickLanguage("de"))
            delay(100)
            val picked = expectMostRecentItem()
            assertThat(picked.languages).isNull()
            assertThat((picked.content as CallTranslationToolContent.Loaded).language).isEqualTo("de")
            assertThat(kept.kept).isEqualTo("de")
            // The person's own language is another matter
            assertThat(languages.picked).isEmpty()
        }
    }

    @Test
    fun `an arm that needs AI opens the consent once, and a yes arms again`() = runTest {
        writer.armResults += ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
        val presenter = createCallTranslationToolPresenter()
        presenter.test {
            delay(100)
            expectMostRecentItem().eventSink(CallTranslationToolEvent.SetOn(true))
            delay(100)
            assertThat(consentAsks).isEqualTo(1)
            assertThat(kept.kept).isNull()
            presenter.aiConsentAnswered(isAllowed = true)
            delay(100)
            assertThat(writer.arms).hasSize(2)
            assertThat(kept.kept).isEqualTo("uk")
            assertThat(consentAsks).isEqualTo(1)
            assertThat((expectMostRecentItem().content as CallTranslationToolContent.Loaded).isSaving).isFalse()
        }
    }

    @Test
    fun `not now leaves it on for listening, with the reason, and is remembered`() = runTest {
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
        val presenter = createCallTranslationToolPresenter()
        presenter.test {
            delay(100)
            expectMostRecentItem().eventSink(CallTranslationToolEvent.SetOn(true))
            delay(100)
            presenter.aiConsentAnswered(isAllowed = false)
            delay(100)
            val content = expectMostRecentItem().content as CallTranslationToolContent.Loaded
            assertThat(content.isOn).isTrue()
            assertThat(content.isFallbackOn).isFalse()
            assertThat(content.blocked).isEqualTo(CallTranslationBlock.AiNotAllowed)
            assertThat(content.isNotSaved).isFalse()
            assertThat(writer.arms).hasSize(1)
            assertThat(kept.kept).isEqualTo("uk")
            assertThat(notNows.version).isEqualTo("2")
        }
    }

    @Test
    fun `with the page gone before the refusal nobody is asked, and the language is kept`() = runTest {
        val arm = CompletableDeferred<Unit>()
        writer.armWait = { arm.await() }
        writer.armResult = ToolWriteResult.Refused(ToolWriteError.AiConsentRequired)
        val presenter = createCallTranslationToolPresenter()
        presenter.test {
            delay(100)
            expectMostRecentItem().eventSink(CallTranslationToolEvent.SetOn(true))
            delay(100)
            cancelAndIgnoreRemainingEvents()
        }
        presenter.onPageGone()
        arm.complete(Unit)
        delay(100)
        assertThat(consentAsks).isEqualTo(0)
        assertThat(kept.kept).isEqualTo("uk")
    }

    @Test
    fun `Back right after a tap loses nothing`() = runTest {
        val arm = CompletableDeferred<Unit>()
        writer.armWait = { arm.await() }
        createCallTranslationToolPresenter().test {
            delay(100)
            expectMostRecentItem().eventSink(CallTranslationToolEvent.SetOn(true))
            delay(100)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(kept.kept).isNull()
        arm.complete(Unit)
        delay(100)
        assertThat(kept.kept).isEqualTo("uk")
    }

    private fun TestScope.createCallTranslationToolPresenter(): CallTranslationToolPresenter {
        val matrixClient = FakeMatrixClient(sessionCoroutineScope = backgroundScope)
        val dispatchers = testCoroutineDispatchers()
        val rules = FakeRoomToolsRules(
            parseRoomToolsResult = { ROOM },
            callTranslationWriteResult = { tool, gesture ->
                wanted += tool
                aCallTranslationWrite(tool, gesture)
            },
        )
        val consent = FakeAiConsentService(initialValue = UNDECIDED, refreshResult = { AiConsentRead.Known(UNDECIDED) })
        val tools = FakeToolsApi(getRoomToolsResult = { AgentPlatformResult.Success("the room".toResponseBody()) })
        val readers = CallTranslationReaders({ FakeAgentPlatformClient(tools = tools) }, rules, kept, dispatchers)
        return CallTranslationToolPresenter(
            agentId = AGENT,
            roomId = A_ROOM_ID,
            askAiConsent = { consentAsks++ },
            callTranslations = CallTranslationStore(matrixClient, readers, kept, writer, rules, consent, notNows),
            languages = languages,
            agentsStore = FakeAgentsStore(),
            matrixClient = matrixClient,
            sessionCoroutineScope = backgroundScope,
            dispatchers = dispatchers,
        )
    }

    private companion object {
        val AGENT = AgentId.of("mine")
        val UNDECIDED = AiConsent(granted = false, currentVersion = "2", decidedVersion = null)
        val ROOM = RoomToolsRead(
            A_ROOM_ID,
            persistentListOf(RoomToolsAgent(AGENT, "@assistant-me:spiral.test", "Nova", null, isMine = true, tools = persistentListOf())),
        )
    }
}

/** As Rust's goes: the arm where the assistant is wanted, and only listening where the person said no to AI or can't be asked. */
internal fun aCallTranslationWrite(wanted: CallTranslationTool, gesture: CallTranslationGesture): FakeCallTranslationWrite {
    val isNotNow = gesture is CallTranslationGesture.AfterNotNow
    val language = wanted.language.takeIf { wanted.isEnabled }
    val arm = CallTranslationStep.Arm(AgentId.of("mine"), wanted.language, replacesToolId = null, asksForAi = true).takeIf {
        wanted.translatesIfNobodyDoes && !isNotNow
    }
    val end = CallTranslationStep.Store(language, blocked = CallTranslationBlock.AiNotAllowed.takeIf { isNotNow }, remembersNotNow = isNotNow)
    return FakeCallTranslationWrite(listOfNotNull(arm, end))
}
