/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import android.net.Uri
import androidx.core.text.HtmlCompat
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.messages.impl.link.SpiralLinkChecker
import io.element.android.features.messages.impl.spiral.ui.linksIn
import io.element.android.features.messages.impl.timeline.factories.event.TimelineItemContentMessageFactory
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextContent
import io.element.android.features.messages.test.timeline.FakeHtmlConverterProvider
import io.element.android.features.messages.test.timeline.FakeTextPillificator
import io.element.android.libraries.androidutils.filesize.FakeFileSizeFormatter
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.htmlrenderer.api.DocumentNode
import io.element.android.libraries.htmlrenderer.test.FakeHtmlMessageParser
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import io.element.android.libraries.matrix.api.timeline.item.event.FormattedBody
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageFormat
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.libraries.matrix.test.timeline.aProfileDetails
import io.element.android.libraries.mediaviewer.test.util.FileExtensionExtractorWithoutValidation
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** W3 § 7 through upstream's own path: the HTML reaches the bubble, the body stays as sent. */
class AgentMarkdownMessageTest : RobolectricTest() {
    private val agent = UserId("@assistant-bob:spiral.test")
    private val person = UserId("@bob:spiral.test")
    private val permalinkParser = FakePermalinkParser(result = { PermalinkData.FallbackLink(Uri.EMPTY) })

    @Test
    fun `an agent's plain body is drawn as Markdown, its body kept`() = runTest {
        val content = create(agent, TextMessageType("Hi **there**", null))
        assertThat(content.htmlDocument?.body()?.html()).isEqualTo("<p>Hi <strong>there</strong></p>")
        assertThat(content.body).isEqualTo("Hi **there**")
    }

    @Test
    fun `a person's stars are text`() = runTest {
        assertThat(create(person, TextMessageType("Hi **there**", null)).htmlDocument).isNull()
    }

    @Test
    fun `an agent's own HTML wins`() = runTest {
        val content = create(agent, TextMessageType("Hi **there**", FormattedBody(MessageFormat.HTML, "<em>Hi</em>")))
        assertThat(content.htmlDocument?.body()?.html()).isEqualTo("<em>Hi</em>")
    }

    @Test
    fun `nothing to format stays plain`() = runTest {
        assertThat(create(agent, TextMessageType("Just words", null)).htmlDocument).isNull()
    }

    // A15 L4's review: an agent's bare URL is a link to TalkBack as to a finger (W3 § 13a, § 15.5)
    @Test
    fun `an agent's bare URL is a link action, as a person's is`() = runTest {
        for (sender in listOf(agent, person)) {
            val content = create(sender, TextMessageType("**Tickets** at https://example.com/tickets today", null))
            assertThat(linksIn(content).map { it.url }).containsExactly("https://example.com/tickets")
        }
    }

    @Test
    fun `a help line in an assistant's list is a link that isn't questioned`() = runTest {
        val content = create(agent, TextMessageType("Free lines:\n- Ukraine: **0 800 21 01 60**\n- US: **988** 24/7\n- others: findahelpline.com", null))
        assertThat(content.htmlDocument?.body()?.html()).contains("""US: <strong><a href="tel:988">988</a></strong> 24/7""")
        val links = linksIn(content)
        assertThat(links.map { it.url }).containsExactly("tel:0800210160", "tel:988", "http://findahelpline.com").inOrder()
        val checker = SpiralLinkChecker(permalinkParser)
        links.forEach { link -> assertWithMessage(link.url).that(checker.isSafe(link)).isTrue() }
    }

    private suspend fun create(sender: UserId, type: TextMessageType) = TimelineItemContentMessageFactory(
        fileSizeFormatter = FakeFileSizeFormatter(),
        fileExtensionExtractor = FileExtensionExtractorWithoutValidation(),
        htmlConverterProvider = FakeHtmlConverterProvider(transformDom = { HtmlCompat.fromHtml(it.body().html(), HtmlCompat.FROM_HTML_MODE_LEGACY) }),
        permalinkParser = permalinkParser,
        textPillificator = FakeTextPillificator(),
        htmlMessageParser = FakeHtmlMessageParser(parseResult = { DocumentNode(persistentListOf()) }, formatPlainTextResult = { null }),
        featureFlagService = FakeFeatureFlagService(),
    ).create(
        content = MessageContent(body = type.body, inReplyTo = null, isEdited = false, threadInfo = null, type = type),
        senderId = sender,
        senderProfile = aProfileDetails(),
        eventId = AN_EVENT_ID,
    ) as TimelineItemTextContent
}
