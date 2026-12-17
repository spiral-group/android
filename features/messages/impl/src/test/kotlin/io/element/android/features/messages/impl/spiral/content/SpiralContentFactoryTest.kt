/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.content.SpiralContentFactory.Result
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralGeneratingContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.features.messages.impl.timeline.model.event.isEdited
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.agents.api.tools.ToolsRowLine
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.timeline.item.EventThreadInfo
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InteractivePostMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.SpiralCallOutcome
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.spiral.timeline.SpiralNotice
import org.junit.Test

/** W3 § 2.1, row by row: what each event becomes. */
class SpiralContentFactoryTest {
    private val me = SessionId("@alice:spiral.test")
    private val agent = UserId("@assistant-alice:spiral.test")
    private val foreignAgent = UserId("@assistant-bob:elsewhere.test")
    private val person = UserId("@mallory:spiral.test")
    private val asked = mutableListOf<List<String?>>()
    private val aRow = ToolsRow(listOf(ToolsRowLine.Updated), isByYou = false)

    /** The SDK's rows: one for a JSON that says `armed`, none otherwise. */
    private val factory = SpiralContentFactory(
        me,
        FakeRoomToolsRules(
            stateRowResult = { json, sender, stateKey, own ->
                asked += listOf("state", json, sender, stateKey, own)
                aRow.takeIf { json?.contains("armed") == true }
            },
            fallbackRowResult = { json, sender, own ->
                asked += listOf("fallback", json, sender, own)
                aRow.takeIf { json?.contains("armed") == true }
            },
        ),
        // The SDK's answers for a post's shape and runtime, each told apart from a default
        FakeSpiralPostArtifacts(
            displayAspectResult = { aspect -> if (aspect == "4:3") 4.0 / 3 else error("asked for $aspect") },
            isRuntimeSupportedResult = { runtime -> runtime == "1.2" },
        ),
        SpiralTemplateTitles.None,
    )

    @Test
    fun `an agent's notice is a card`() {
        val result = create(notice("""{"kind":"reply_failed"}"""), agent)
        assertThat(result).isEqualTo(Result.Row(SpiralNoticeContent(SpiralNotice.ReplyFailed, plainBody = "fallback")))
    }

    @Test
    fun `another server's agent's notice is its body (AD66)`() {
        assertThat(create(notice("""{"kind":"reply_failed"}"""), foreignAgent)).isEqualTo(Result.Upstream)
        assertThat(create(notice(SUMMARY), foreignAgent)).isEqualTo(Result.Upstream)
    }

    @Test
    fun `a person cannot forge a card`() {
        assertThat(create(notice("""{"kind":"reply_failed"}"""), person)).isEqualTo(Result.Upstream)
        assertThat(create(notice(SUMMARY), person)).isEqualTo(Result.Upstream)
    }

    @Test
    fun `a notice this build can't draw is its body`() {
        assertThat(create(notice("""{"kind":"from_the_future"}"""), agent)).isEqualTo(Result.Upstream)
        assertThat(create(notice("""{"kind":"referral_joined"}"""), agent)).isEqualTo(Result.Upstream)
        assertThat(create(notice("not json"), agent)).isEqualTo(Result.Upstream)
    }

    @Test
    fun `the welcome is a bubble with the owner's first name`() {
        val result =
            create(notice("""{"kind":"welcome","owner_display_name":" Anna Smith","agent_display_name":"Bob","behavior":"personal_assistant"}"""), agent)
        val expected = SpiralWelcomeContent(ownerFirstName = "Anna", isPersonalAssistant = true, senderId = agent, plainBody = "fallback")
        assertThat(result).isEqualTo(Result.Row(expected))
    }

    @Test
    fun `a readable call summary is a message`() {
        val content = (create(notice(SUMMARY), agent) as Result.Row).content as SpiralCallSummaryContent
        assertThat(content.summary.text).isEqualTo("We agreed.")
        assertThat(content.isMessage).isTrue()
        assertThat(content.plainBody).isEqualTo("fallback")
    }

    @Test
    fun `only this server's agent's generating marker is the row (AD66)`() {
        val marker = message(OtherMessageType("com.spiral.app.generating", "Making a poll", "{}"))
        assertThat(factory.create(marker, null, agent, "Bob", 42, null))
            .isEqualTo(Result.Row(SpiralGeneratingContent(body = "Making a poll", sinceMillis = 42)))
        assertThat(factory.create(marker, null, person, "Mallory", 42, null)).isEqualTo(Result.Upstream)
        assertThat(factory.create(marker, null, foreignAgent, "Bob", 42, null)).isEqualTo(Result.Upstream)
    }

    @Test
    fun `another unknown msgtype keeps upstream's body`() {
        assertThat(create(message(OtherMessageType("com.spiral.later", "Hi", "{}")), agent)).isEqualTo(Result.Upstream)
    }

    @Test
    fun `a post is its card, from anyone`() {
        val result = create(message(aPost()), person)
        assertThat(result).isEqualTo(
            Result.Row(
                SpiralPostContent(
                    title = "Poll",
                    appId = "tpl-poll",
                    displayAspect = 4.0 / 3,
                    runtime = "1.2",
                    isRuntimeSupported = true,
                    plainBody = "Where to?",
                    eventId = null,
                    senderId = person,
                    // The code it runs, which a live row fetches (I3d)
                    artifactSha256 = "abc",
                    artifactSource = MediaSource("mxc://server/a"),
                )
            )
        )
        // The event, whose actions the card reads
        val sent = factory.create(message(aPost()), EventId("\$post"), person, "Name", 0, null) as Result.Row
        assertThat((sent.content as SpiralPostContent).eventId).isEqualTo(EventId("\$post"))
    }

    @Test
    fun `a post «Update the post» replaced says «edited», as a message does (I6 § 2_7)`() {
        val post = (create(message(aPost()).copy(isEdited = true), person) as Result.Row).content as SpiralPostContent
        assertThat(post.isEdited()).isTrue()
        assertThat((create(message(aPost()), person) as Result.Row).content.isEdited()).isFalse()
    }

    @Test
    fun `a failure of the SDK's answers is a square post that doesn't play, not a broken timeline`() {
        val failing = FakeSpiralPostArtifacts(
            displayAspectResult = { error("panicked") },
            isRuntimeSupportedResult = { error("panicked") },
        )
        val factory = SpiralContentFactory(me, FakeRoomToolsRules(), failing, SpiralTemplateTitles.None)
        val post = (factory.create(message(aPost()), null, person, "Name", 0, null) as Result.Row).content as SpiralPostContent
        assertThat(post.displayAspect).isEqualTo(1.0)
        assertThat(post.isRuntimeSupported).isFalse()
    }

    @Test
    fun `a post for a runtime the SDK doesn't play says so on its card`() {
        val post = (create(message(aPost().copy(runtime = "9")), person) as Result.Row).content as SpiralPostContent
        assertThat(post.runtime).isEqualTo("9")
        assertThat(post.isRuntimeSupported).isFalse()
    }

    @Test
    fun `a draft is a card only from an agent of this server`() {
        assertThat(create(message(aDraft()), agent))
            .isEqualTo(Result.Row(SpiralDraftContent(title = "Poll", version = 2, plainBody = "Draft body", displayAspect = 4.0 / 3)))
        assertThat(create(message(aDraft()), foreignAgent)).isEqualTo(Result.Upstream)
        assertThat(create(message(aDraft()), person)).isEqualTo(Result.Upstream)
    }

    @Test
    fun `a draft on the server carries what Send needs, its thread's root included`() {
        val inThread = message(aDraft()).copy(threadInfo = EventThreadInfo.ThreadResponse(ThreadId("\$root")))

        val row = factory.create(inThread, EventId("\$draft"), agent, "Name", 0, null) as Result.Row

        assertThat((row.content as SpiralDraftContent).draft).isEqualTo(
            SpiralDraft(
                eventId = EventId("\$draft"),
                threadRoot = EventId("\$root"),
                sender = agent,
                title = "Poll",
                aspect = "4:3",
                manifestJson = "{}",
                source = "code",
                sha256 = "abc",
                targetRoomId = "!group:server",
                version = 2,
            )
        )
    }

    @Test
    fun `a text message is upstream's`() {
        assertThat(create(message(TextMessageType("Hi", null)), agent)).isEqualTo(Result.Upstream)
    }

    @Test
    fun `a call is a tile with what came of it`() {
        val content = CallNotifyContent(
            callIntent = CallIntent.AUDIO,
            declinedBy = emptyList(),
            activeMembers = emptyList(),
            isJoined = false,
            callStartTsMillis = null,
            notificationType = "ring",
            outcome = SpiralCallOutcome(listOf(agent), 10, listOf(agent), 11, ownUserJoined = true, endedTimestamp = 20),
        )
        val facts = ((create(content, person) as Result.Row).content as SpiralCallTileContent).facts
        assertThat(facts.isVoice).isTrue()
        assertThat(facts.answeredBy).containsExactly(agent.value)
        assertThat(facts.answeredTs).isEqualTo(10)
        assertThat(facts.firstJoinedTs).isEqualTo(11)
        assertThat(facts.ownJoined).isTrue()
        assertThat(facts.endedTs).isEqualTo(20)
        assertThat(facts.sender).isEqualTo(person.value)
    }

    @Test
    fun `a tools state event is the SDK's row, foldable, with the sender's name for its lines`() {
        val json = toolsState(sender = agent.value, stateKey = agent.value, changes = """[{"action":"armed","tool":"call_recording","actor":"owner"}]""")
        val result = factory.create(StateContent(agent.value, OtherState.Custom("com.spiral.tools")), null, agent, "Bob", 0) { json }
        assertThat((result as Result.Row).content).isEqualTo(SpiralToolRowContent(aRow, agentName = "Bob", isState = true))
        assertThat(asked.single()).containsExactly("state", json, agent.value, agent.value, me.value).inOrder()
    }

    @Test
    fun `a tools state event the SDK gives no row has none`() {
        val empty = toolsState(sender = agent.value, stateKey = agent.value, changes = "[]")
        assertThat(factory.create(StateContent(agent.value, OtherState.Custom("com.spiral.tools")), null, agent, "Bob", 0) { empty }).isEqualTo(Result.Hidden)
        // Without the event's JSON the SDK still decides (one of this server's agents keyed by itself is "updated")
        factory.create(StateContent(agent.value, OtherState.Custom("com.spiral.tools")), null, agent, "Bob", 0, null)
        assertThat(asked.last()).containsExactly("state", null, agent.value, agent.value, me.value).inOrder()
    }

    @Test
    fun `another custom state event has no row, a known one is upstream's`() {
        assertThat(factory.create(StateContent("", OtherState.Custom("org.example.x")), null, person, "Mallory", 0) { null }).isEqualTo(Result.Hidden)
        assertThat(factory.create(StateContent("", OtherState.RoomTopic("t")), null, person, "Mallory", 0) { null }).isEqualTo(Result.Upstream)
    }

    @Test
    fun `the tools' stand-in message is a row that doesn't fold, every other unknown event none`() {
        val fallback = """{"type":"com.spiral.tools.changed","sender":"${agent.value}","content":{"by":"${me.value}","tools":[],
            |"changes":[{"action":"armed","tool":"call_recording","actor":"owner"}]}}""".trimMargin()
        val row = (factory.create(UnknownContent, null, agent, "Bob", 0) { fallback } as Result.Row).content as SpiralToolRowContent
        assertThat(row).isEqualTo(SpiralToolRowContent(aRow, agentName = "Bob", isState = false))
        assertThat(factory.create(UnknownContent, null, agent, "Bob", 0) { """{"type":"org.example.thing","content":{}}""" }).isEqualTo(Result.Hidden)
    }

    @Test
    fun `without the event's JSON, as in a thread's latest reply, an unknown event is upstream's`() {
        assertThat(factory.create(UnknownContent, null, agent, "Bob", 0, null)).isEqualTo(Result.Upstream)
    }

    private fun create(content: EventContent, sender: UserId) = factory.create(content, null, sender, "Name", 0, null)

    private fun notice(facts: String) = message(OtherMessageType(SpiralNotice.MSGTYPE, "fallback", """{"com.spiral.notice":$facts}"""))

    private fun message(type: MessageType) = MessageContent(body = "body", inReplyTo = null, isEdited = false, threadInfo = null, type = type)

    private fun toolsState(sender: String, stateKey: String, changes: String) =
        """{"type":"com.spiral.tools","sender":"$sender","state_key":"$stateKey","content":{"by":"${me.value}","tools":[],"changes":$changes}}"""

    private fun aPost() = InteractivePostMessageType(
        body = "Where to?",
        appId = "tpl-poll",
        runtime = "1.2",
        title = "Poll",
        aspect = "4:3",
        stateChannel = "matrix",
        sha256 = "abc",
        source = MediaSource("mxc://server/a"),
    )

    private fun aDraft() = InteractiveDraftMessageType(
        body = "Draft body",
        title = "Poll",
        aspect = "4:3",
        manifestJson = "{}",
        source = "code",
        sha256 = "abc",
        version = 2,
        generatedByAgentId = null,
        targetRoomId = "!group:server",
    )

    private companion object {
        const val SUMMARY = """{"kind":"call_summary","summary":"We agreed.","decisions":[],"action_items":[]}"""
    }
}
