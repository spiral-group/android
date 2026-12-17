/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.feed.api.rules.FeedNoticeContent
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * The lines of a moderation statement (W12 § 6.8), each in its own words, in the order given: the legal statement (DSA Art. 17), so
 * none is dropped or merged. The moderator's comment is shown verbatim under its heading; an appeal address is an email link.
 */
@Composable
internal fun SpiralFeedNoticeLines(lines: ImmutableList<FeedNoticeContent.Line>, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val locale = currentLocale()
    val appealHint = resources.getString(SpiralStrings.a11y_feed_notice_appeal_hint)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEach { line ->
            when (line) {
                is FeedNoticeContent.Line.ModeratorComment -> {
                    LineText(resources.getString(SpiralStrings.screen_feed_notice_moderator_comment), isHeading = true)
                    LineText(line.text)
                }
                is FeedNoticeContent.Line.Rule -> {
                    LineText(resources.getString(SpiralStrings.screen_feed_notice_rule, line.title))
                    line.explanation?.let { LineText(it) }
                }
                is FeedNoticeContent.Line.Appeal -> AppealLine(
                    contact = line.contact,
                    words = resources.getString(SpiralStrings.screen_feed_notice_appeal, line.contact),
                    hint = appealHint
                )
                else -> LineText(remember(line, locale) { noticeLineWords(resources, line, locale) })
            }
        }
    }
}

@Composable
private fun LineText(text: String, isHeading: Boolean = false) {
    Text(
        text = text,
        style = if (isHeading) ElementTheme.typography.fontBodyMdMedium else ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
    )
}

/** A mailto link only for an address with "@" and no space; anything else is its words alone. */
@Composable
private fun AppealLine(contact: String, words: String, hint: String) {
    val isEmail = '@' in contact && contact.none { it.isWhitespace() }
    val linkColor = ElementTheme.colors.textLinkExternal
    val text = remember(words, contact, isEmail, linkColor) {
        buildAnnotatedString {
            append(words)
            val start = words.indexOf(contact)
            if (isEmail && start >= 0) {
                addLink(
                    LinkAnnotation.Url("mailto:$contact", TextLinkStyles(SpanStyle(color = linkColor, fontWeight = FontWeight.Medium))),
                    start = start,
                    end = start + contact.length,
                )
            }
        }
    }
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
        modifier = if (isEmail) Modifier.semantics { onClick(label = hint) { false } } else Modifier,
    )
}

/** One line's words; the ones with a text of the server's of their own are drawn by [SpiralFeedNoticeLines]. */
internal fun noticeLineWords(resources: Resources, line: FeedNoticeContent.Line, locale: Locale): String = when (line) {
    is FeedNoticeContent.Line.Until -> resources.getString(SpiralStrings.screen_feed_notice_until, line.at.formatted(locale))
    FeedNoticeContent.Line.TierNew -> resources.getString(SpiralStrings.screen_feed_notice_tier_new)
    FeedNoticeContent.Line.TierStandard -> resources.getString(SpiralStrings.screen_feed_notice_tier_standard)
    FeedNoticeContent.Line.TriggerReport -> resources.getString(SpiralStrings.screen_feed_notice_trigger_report)
    FeedNoticeContent.Line.TriggerReports -> resources.getString(SpiralStrings.screen_feed_notice_trigger_reports)
    FeedNoticeContent.Line.TriggerFilter -> resources.getString(SpiralStrings.screen_feed_notice_trigger_filter)
    FeedNoticeContent.Line.TriggerModerator -> resources.getString(SpiralStrings.screen_feed_notice_trigger_moderator)
    FeedNoticeContent.Line.TriggerSla -> resources.getString(SpiralStrings.screen_feed_notice_trigger_sla)
    FeedNoticeContent.Line.ByModerator -> resources.getString(SpiralStrings.screen_feed_notice_by_moderator)
    FeedNoticeContent.Line.AutomatedDetected -> resources.getString(SpiralStrings.screen_feed_notice_automated_detected)
    FeedNoticeContent.Line.DecidedAutomatically -> resources.getString(SpiralStrings.screen_feed_notice_decided_automatically)
    FeedNoticeContent.Line.ModeratorDecided -> resources.getString(SpiralStrings.screen_feed_notice_moderator_decided)
    FeedNoticeContent.Line.Automated -> resources.getString(SpiralStrings.screen_feed_notice_automated)
    is FeedNoticeContent.Line.Rule -> resources.getString(SpiralStrings.screen_feed_notice_rule, line.title)
    is FeedNoticeContent.Line.ModeratorComment -> line.text
    is FeedNoticeContent.Line.LegalGround -> resources.getString(SpiralStrings.screen_feed_notice_legal_ground, line.text)
    is FeedNoticeContent.Line.Appeal -> resources.getString(SpiralStrings.screen_feed_notice_appeal, line.contact)
    FeedNoticeContent.Line.ReportedPost -> resources.getString(SpiralStrings.screen_feed_notice_reported_post)
    FeedNoticeContent.Line.ReportedComment -> resources.getString(SpiralStrings.screen_feed_notice_reported_comment)
    FeedNoticeContent.Line.ReportedAuthor -> resources.getString(SpiralStrings.screen_feed_notice_reported_author)
    is FeedNoticeContent.Line.Deadline -> resources.getString(SpiralStrings.screen_feed_notice_deadline, line.at.formatted(locale))
    FeedNoticeContent.Line.OutcomeActionTaken -> resources.getString(SpiralStrings.screen_feed_notice_outcome_action_taken)
    FeedNoticeContent.Line.OutcomeNoAction -> resources.getString(SpiralStrings.screen_feed_notice_outcome_no_action)
    FeedNoticeContent.Line.OutcomeTargetDeleted -> resources.getString(SpiralStrings.screen_feed_notice_outcome_target_deleted)
}

/** A date, medium, and a short time (W12 § 6.8). */
private fun Instant.formatted(locale: Locale): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    .withLocale(locale)
    .withZone(ZoneId.systemDefault())
    .format(toJavaInstant())
