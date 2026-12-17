/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiral.timeline.NotTranslated.Event.Message
import io.element.android.libraries.spiral.timeline.NotTranslated.Event.SkipMarker
import io.element.android.libraries.spiral.timeline.NotTranslated.Event.ToolOutput
import org.junit.Test

class NotTranslatedTest {
    @Test
    fun `a marker's JSON gives its parent and kinds`() {
        assertThat(NotTranslated.parseMarker(markerJson())).isEqualTo(NotTranslated.Marker(PARENT, listOf("translate")))
    }

    @Test
    fun `unknown kinds and fields are kept or ignored, never fatal`() {
        val json = """
            {"type":"com.spiral.tool.skipped","sender":"$AGENT","content":{
              "m.relates_to":{"rel_type":"m.reference","event_id":"$PARENT"},
              "com.spiral.tool.skipped":{"kinds":["translate","summarise_v9",7],"reason_v2":"x"},"extra":true}}
        """.trimIndent()
        assertThat(NotTranslated.parseMarker(json)).isEqualTo(NotTranslated.Marker(PARENT, listOf("translate", "summarise_v9")))
    }

    @Test
    fun `a marker without a parent, of another type, or not JSON is none`() {
        assertThat(NotTranslated.parseMarker(markerJson(type = "com.spiral.tool.skipped.v2"))).isNull()
        assertThat(NotTranslated.parseMarker(markerJson(parent = null))).isNull()
        assertThat(NotTranslated.parseMarker(markerJson(parent = "not-an-event-id"))).isNull()
        assertThat(NotTranslated.parseMarker("{")).isNull()
        assertThat(NotTranslated.parseMarker(null)).isNull()
    }

    @Test
    fun `a marker whose relation isn't a reference is none`() {
        val json = """{"type":"com.spiral.tool.skipped","sender":"$AGENT","content":{
            |"m.relates_to":{"rel_type":"m.thread","event_id":"$PARENT"},"com.spiral.tool.skipped":{"kinds":["translate"]}}}""".trimMargin()
        assertThat(NotTranslated.parseMarker(json)).isNull()
        assertThat(NotTranslated.parseMarker(json.replace(""""rel_type":"m.thread",""", ""))).isNull()
    }

    @Test
    fun `an encrypted reply this device can't read names the message it answers`() {
        val json = """{"type":"m.room.encrypted","sender":"$AGENT","content":{"algorithm":"m.megolm.v1.aes-sha2","ciphertext":"x",
            |"m.relates_to":{"m.in_reply_to":{"event_id":"$PARENT"}}}}""".trimMargin()
        assertThat(NotTranslated.undecryptableReplyParent(json)).isEqualTo(PARENT)
        assertThat(NotTranslated.undecryptableReplyParent("""{"type":"m.room.encrypted","content":{"ciphertext":"x"}}""")).isNull()
    }

    @Test
    fun `a redacted marker is none`() {
        val json = """{"type":"com.spiral.tool.skipped","sender":"$AGENT","content":{},"unsigned":{"redacted_because":{}}}"""
        assertThat(NotTranslated.parseMarker(json)).isNull()
    }

    @Test
    fun `a Tool's output names the message it answers`() {
        assertThat(NotTranslated.toolOutputParent(outputJson())).isEqualTo(PARENT)
        assertThat(NotTranslated.toolOutputParent(outputJson(marker = null))).isNull()
        assertThat(NotTranslated.toolOutputParent(outputJson(marker = "v=99"))).isNull()
        assertThat(NotTranslated.toolOutputParent("{")).isNull()
    }

    @Test
    fun `a joined agent's translate marker draws the line under the parent`() {
        assertThat(parents(listOf(parent(), marker()))).containsExactly(PARENT)
    }

    @Test
    fun `several markers and several agents give one line`() {
        val events = listOf(parent(), marker(), marker(), marker(sender = AGENT_2))
        assertThat(parents(events, joined = setOf(AGENT, AGENT_2))).containsExactly(PARENT)
    }

    @Test
    fun `a marker from a person, another server's agent or a member who isn't joined is ignored`() {
        assertThat(parents(listOf(parent(), marker(sender = PERSON)), joined = setOf(PERSON))).isEmpty()
        assertThat(parents(listOf(parent(), marker(sender = REMOTE_AGENT)), joined = setOf(REMOTE_AGENT))).isEmpty()
        assertThat(parents(listOf(parent(), marker()), joined = emptySet())).isEmpty()
        assertThat(parents(listOf(parent(), marker()), joined = null)).isEmpty()
    }

    @Test
    fun `a marker without translate in its kinds is ignored`() {
        assertThat(parents(listOf(parent(), marker(kinds = listOf("simplify", "unknown_v3"))))).isEmpty()
        assertThat(parents(listOf(parent(), marker(kinds = emptyList())))).isEmpty()
    }

    @Test
    fun `no line under one of our agents' own messages`() {
        assertThat(parents(listOf(parent(sender = AGENT_2), marker()), joined = setOf(AGENT, AGENT_2))).isEmpty()
    }

    @Test
    fun `no line when the parent is not in the room's timeline`() {
        assertThat(parents(listOf(marker()))).isEmpty()
    }

    @Test
    fun `no line where any agent's translation of the message exists`() {
        val translated = ToolOutput(sender = AGENT_2, parentEventId = PARENT)
        assertThat(parents(listOf(parent(), marker(), translated))).isEmpty()
        assertThat(parents(listOf(parent(), translated, marker()))).isEmpty()
    }

    @Test
    fun `a person's reply that looks like a Tool's output doesn't hide the line`() {
        assertThat(parents(listOf(parent(), marker(), ToolOutput(sender = PERSON, parentEventId = PARENT))))
            .containsExactly(PARENT)
    }

    @Test
    fun `only the marked message has the line`() {
        val events = listOf(parent(), Message("\$other", PERSON), marker())
        assertThat(parents(events)).containsExactly(PARENT)
    }

    private fun parents(events: List<NotTranslated.Event>, joined: Set<String>? = setOf(AGENT)) =
        NotTranslated.parents(events, joinedMembers = joined, ownUserId = ME)

    private fun parent(sender: String = PERSON) = Message(PARENT, sender)

    private fun marker(sender: String = AGENT, kinds: List<String> = listOf("translate")) =
        SkipMarker(sender = sender, marker = NotTranslated.Marker(PARENT, kinds))

    private fun markerJson(type: String = "com.spiral.tool.skipped", parent: String? = PARENT): String {
        val relation = parent?.let { """"m.relates_to":{"rel_type":"m.reference","event_id":"$it"},""" }.orEmpty()
        return """{"type":"$type","sender":"$AGENT","content":{$relation"com.spiral.tool.skipped":{"kinds":["translate"]}}}"""
    }

    private fun outputJson(marker: String? = "v=1"): String {
        val key = marker?.let { """"com.matrixagent.automation_output":"$it",""" }.orEmpty()
        return """{"type":"m.room.message","sender":"$AGENT","content":{"msgtype":"m.text","body":"Hello",$key""" +
            """"m.relates_to":{"m.in_reply_to":{"event_id":"$PARENT"}}}}"""
    }

    private companion object {
        const val ME = "@me:spiral.md"
        const val PERSON = "@olena:spiral.md"
        const val AGENT = "@agent-1a2b:spiral.md"
        const val AGENT_2 = "@assistant-3c4d:spiral.md"
        const val REMOTE_AGENT = "@agent-1a2b:elsewhere.org"
        const val PARENT = "\$parent"
    }
}
