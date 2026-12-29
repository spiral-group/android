/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import io.element.android.libraries.androidutils.text.linkHelpLinesInHtml
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.FormattedBody
import io.element.android.libraries.matrix.api.timeline.item.event.MessageFormat
import io.element.android.libraries.spiral.timeline.AgentMarkdown
import io.element.android.libraries.spiralrules.people.SpiralAgentId

/**
 * An agent writes Markdown in a plain body (W3 § 7): its HTML, for upstream's own path to draw. Null when the message has HTML of its
 * own, isn't an agent's, or has nothing to format. A help line's number is a link in it wherever it stands. The body itself stays as sent,
 * for copy, reply and edit.
 */
internal fun agentMarkdownBody(sender: UserId, body: String, formatted: FormattedBody?): FormattedBody? {
    if (formatted?.format == MessageFormat.HTML || SpiralAgentId.kind(sender.value) == null) return null
    return AgentMarkdown.html(body)?.let { FormattedBody(MessageFormat.HTML, linkHelpLinesInHtml(it, body)) }
}
