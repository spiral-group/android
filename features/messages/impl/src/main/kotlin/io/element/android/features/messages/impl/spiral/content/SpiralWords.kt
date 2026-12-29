/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.content

import android.content.res.Resources
import androidx.annotation.StringRes
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralGeneratingContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.eventformatter.api.SpiralPlainText
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.SpiralNotice
import io.element.android.libraries.ui.strings.CommonStrings
import java.util.Locale
import io.element.android.libraries.agents.api.tools.ToolsRowLine as Line

/** Spiral's rows in words, the same for the timeline, a quote, the room list and the message sheet (W3 §§ 10.2, 11). */
class SpiralWords(private val resources: Resources) {
    private val locale: Locale get() = resources.configuration.locales[0]

    fun string(@StringRes id: Int, vararg args: Any): String = resources.getString(id, *args)

    /** One line: the title, but the referral's sentence and the relayed note (W3 § 10.2). */
    fun plainText(content: SpiralContent): String = when (content) {
        is SpiralNoticeContent -> plainText(content.notice)
        is SpiralWelcomeContent -> string(SpiralStrings.notice_welcome_title, content.ownerFirstName)
        is SpiralCallSummaryContent -> content.plainBody
        is SpiralPostContent -> content.title
        is SpiralDraftContent -> content.title
        is SpiralGeneratingContent -> content.body
        is SpiralCallTileContent -> string(if (content.notify.declinedBy.isEmpty()) CommonStrings.common_call_started else CommonStrings.common_call_declined)
        is SpiralToolRowContent -> content.change.lines.joinToString(separator = "\n") { toolLine(it, content.agentName) }
    }

    private val words = SpiralPlainText.Words { id, args -> string(id, *args) }

    fun plainText(notice: SpiralNotice): String = SpiralPlainText.notice(notice, words)

    /** The card's title. [isFromMe]: a relayed note the reader wrote. */
    fun title(notice: SpiralNotice, isFromMe: Boolean, relayedSenderName: String? = null): String =
        SpiralPlainText.title(notice, isFromMe, relayedSenderName, words)

    /** One line of a tools row (W3 § 11); [agentName] where it isn't the reader's own doing. */
    fun toolLine(line: Line, agentName: String): String = SpiralPlainText.toolLine(line, agentName, locale, words)

    /** Translate with its language, else the kind's name (W3 § 11). */
    fun toolName(tool: ToolLabel): String = SpiralPlainText.toolName(tool, locale, words)

    /** «Ukrainian», in the reader's language and capitalised; the code itself when the system has no name for it. */
    fun languageName(code: String): String = SpiralPlainText.languageName(code, locale)
}
