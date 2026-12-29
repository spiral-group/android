/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import android.telephony.TelephonyManager
import android.text.style.URLSpan
import androidx.core.text.getSpans
import androidx.core.text.toSpannable
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.spiral.content.SpiralContentFactory.Result
import io.element.android.libraries.agents.test.FakeRoomToolsRules
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow.newInstanceOf

/** A generation thread's live-post marker is Spiral's own text: a room name's digits in it are no phone number (hardening 11 E). */
@Config(sdk = [30])
class SpiralLivePostMarkerTextTest : RobolectricTest() {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val me = SessionId("@alice:spiral.test")
    private val agent = UserId("@assistant-alice:spiral.test")
    private val body = "📌 Published in «Team +34950123456» https://spiral.md/x"
    private val markerJson = """{"sender":"@alice:spiral.test","content":{"com.spiral.live_post":{"room_id":"!r","event_id":"${'$'}e"}}}"""
    private val factory = SpiralContentFactory(
        me,
        FakeRoomToolsRules(),
        // The SDK's reading: a marker only in an event of my own that carries one
        FakeSpiralPostArtifacts(
            livePostMarkerBodyPrefixResult = { "📌 " },
            livePostMarkerResult = { json, own -> SpiralLivePostMarker("!r", "\$e", "Team").takeIf { own == me && "com.spiral.live_post" in json } },
        ),
        SpiralTemplateTitles.None,
    )

    @Before
    fun setUp() {
        shadowOf(newInstanceOf(TelephonyManager::class.java)).setSimCountryIso("ES")
    }

    @Test
    fun `my own marker's digits are no phone link, its web address still is`() {
        val text = factory.create(text(body), null, me, "Alice", 0, rawJson = { markerJson }) as Result.Text
        assertThat(text.content.body).isEqualTo(body)
        val links = text.content.formattedBody.toSpannable().getSpans<URLSpan>().map { it.url }
        assertThat(links).containsExactly("https://spiral.md/x")
    }

    @Test
    fun `the same words from anyone else, or a text of mine that is no marker, are upstream's`() {
        assertThat(factory.create(text(body), null, agent, "Assistant", 0, rawJson = { markerJson })).isEqualTo(Result.Upstream)
        assertThat(factory.create(text(body), null, me, "Alice", 0, rawJson = { """{"content":{}}""" })).isEqualTo(Result.Upstream)
        assertThat(factory.create(text(body), null, me, "Alice", 0, null)).isEqualTo(Result.Upstream)
        assertThat(factory.create(text("Call me at +34950123456"), null, me, "Alice", 0, rawJson = { markerJson })).isEqualTo(Result.Upstream)
    }

    @Test
    fun `a failing read of the SDK is upstream's text, not a broken row`() {
        val failing =
            SpiralContentFactory(
                me,
                FakeRoomToolsRules(),
                FakeSpiralPostArtifacts(livePostMarkerBodyPrefixResult = { error("panicked") }),
                SpiralTemplateTitles.None
            )
        assertThat(failing.create(text(body), null, me, "Alice", 0, rawJson = { markerJson })).isEqualTo(Result.Upstream)
    }

    private fun text(body: String) = MessageContent(body = body, inReplyTo = null, isEdited = false, threadInfo = null, type = TextMessageType(body, null))
}
