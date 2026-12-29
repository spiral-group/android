/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.feed.api.PendingComment
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.model.FeedAuthor
import io.element.android.libraries.feed.api.model.FeedComment
import io.element.android.libraries.feed.api.model.FeedCommentState
import io.element.android.libraries.feed.api.rules.FeedLinks
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import java.util.Locale
import kotlin.time.Instant

/** How far a reply right under what it answers is set in (W12 § 6.3). */
private val NESTED_INSET = 32.dp

/**
 * A comment (W12 § 6.3): the avatar, the name, the seal, the time and "…"; whom it answers, unless it stands right under it ([isNested]);
 * the author's own held or removed label; the text, selectable, with its links; Reply. A state newer than the build is "not available".
 */
@Composable
internal fun SpiralFeedCommentRow(
    comment: FeedComment,
    now: Instant,
    isNested: Boolean,
    replyingTo: FeedAuthor?,
    canReply: Boolean,
    isRevealed: Boolean,
    onReveal: () -> Unit,
    onReply: () -> Unit,
    onDelete: () -> Unit,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** Someone else's visible comment, where the report's page is built (W12 § 6.9); `null` offers no Report. */
    onReport: (() -> Unit)? = null,
) {
    val resources = LocalResources.current
    val locale = currentLocale()
    val currentOnReveal by rememberUpdatedState(onReveal)
    val currentOnReply by rememberUpdatedState(onReply)
    val currentOnDelete by rememberUpdatedState(onDelete)
    val currentOnOpenLink by rememberUpdatedState(onOpenLink)
    val canReport = onReport != null
    val currentOnReport by rememberUpdatedState(onReport)
    val label = remember(comment, now, replyingTo, isRevealed, locale, resources) {
        commentLabel(resources, comment = comment, now = now, replyingTo = replyingTo, isRevealed = isRevealed, locale = locale)
    }
    val actions = remember(comment, canReply, isRevealed, canReport, resources) {
        commentActions(
            resources = resources,
            comment = comment,
            canReply = canReply,
            isRevealed = isRevealed,
            onReveal = { currentOnReveal() },
            onReply = { currentOnReply() },
            onDelete = { currentOnDelete() },
            onOpenLink = { currentOnOpenLink(it) },
            onReport = if (canReport) {
                {
                    val report = currentOnReport
                    if (report != null) report()
                }
            } else {
                null
            },
        )
    }
    // One node for a screen reader, as the card: its words, then its buttons as actions; each row's are its own.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = label
                customActions = actions
            }
            .padding(start = 16.dp + if (isNested) NESTED_INSET else 0.dp, end = 16.dp, top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CommentHeader(
            author = comment.author,
            createdAt = comment.createdAt,
            now = now,
            canDelete = comment.canDelete,
            onDelete = onDelete,
            onReport = onReport,
        )
        replyingTo?.let {
            Text(
                text = stringResource(
                    SpiralStrings.screen_feed_comment_replying_to,
                    it.displayName ?: stringResource(SpiralStrings.screen_feed_author_withheld_name)
                ),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
        if (comment.isAuthor) {
            when (comment.state) {
                FeedCommentState.Held -> OwnLabel(SpiralStrings.screen_feed_post_held_label)
                FeedCommentState.Removed -> OwnLabel(SpiralStrings.screen_feed_post_removed_label)
                is FeedCommentState.Other, FeedCommentState.Visible -> Unit
            }
        }
        when {
            comment.state is FeedCommentState.Other -> NoticeBox(text = stringResource(SpiralStrings.screen_feed_comment_not_available))
            comment.isSensitive && !isRevealed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text = stringResource(SpiralStrings.screen_feed_sensitive_title),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
                TextButton(text = stringResource(SpiralStrings.screen_feed_sensitive_show), onClick = onReveal, size = ButtonSize.Small)
            }
            else -> CommentText(text = comment.text, onOpenLink = onOpenLink)
        }
        if (canReply) {
            TextButton(
                text = stringResource(SpiralStrings.screen_feed_comment_reply),
                onClick = onReply,
                size = ButtonSize.Small,
                // The word stands on the text's edge; its target reaches into the margin.
                modifier = Modifier.offset(x = (-12).dp),
            )
        }
    }
}

/** A comment the person sent that the server hasn't answered, or refused: Retry and Discard (W12 § 4). */
@Composable
internal fun SpiralFeedPendingCommentRow(
    comment: PendingComment,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSending = comment.delivery == FeedDelivery.Sending
    val status = stringResource(if (isSending) CommonStrings.common_sending else SpiralStrings.screen_feed_comment_send_failed)
    val retry = stringResource(CommonStrings.action_retry)
    val discard = stringResource(CommonStrings.action_discard)
    val currentOnRetry by rememberUpdatedState(onRetry)
    val currentOnDiscard by rememberUpdatedState(onDiscard)
    Column(
        modifier = modifier
            .fillMaxWidth()
            // One node: the text and where it is; a refused one's Retry and Discard are its actions.
            .clearAndSetSemantics {
                contentDescription = "${comment.text}, $status"
                if (!isSending) {
                    customActions = listOf(
                        CustomAccessibilityAction(retry) { currentOnRetry().let { true } },
                        CustomAccessibilityAction(discard) { currentOnDiscard().let { true } },
                    )
                }
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = comment.text,
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.alpha(if (isSending) SENDING_ALPHA else 1f),
        )
        if (isSending) {
            Text(
                text = stringResource(CommonStrings.common_sending),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary
            )
        } else {
            Text(
                text = stringResource(SpiralStrings.screen_feed_comment_send_failed),
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textCriticalPrimary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(text = stringResource(CommonStrings.action_retry), onClick = onRetry, size = ButtonSize.Small)
                TextButton(text = stringResource(CommonStrings.action_discard), onClick = onDiscard, size = ButtonSize.Small)
            }
        }
    }
}

private const val SENDING_ALPHA = 0.6f

/** What TalkBack says of a comment, in the order it shows, joined by ", ". */
private fun commentLabel(
    resources: Resources,
    comment: FeedComment,
    now: Instant,
    replyingTo: FeedAuthor?,
    isRevealed: Boolean,
    locale: Locale,
): String = buildList {
    add(comment.author.displayName ?: resources.getString(SpiralStrings.screen_feed_author_withheld_name))
    if (comment.author.isOfficial) add(resources.getString(SpiralStrings.screen_feed_official_label))
    add(FeedTimeWords.spoken(comment.createdAt, now, locale))
    replyingTo?.let {
        add(resources.getString(SpiralStrings.a11y_feed_replying_to, it.displayName ?: resources.getString(SpiralStrings.screen_feed_author_withheld_name)))
    }
    if (comment.isAuthor && comment.state == FeedCommentState.Held) add(resources.getString(SpiralStrings.screen_feed_post_held_label))
    if (comment.isAuthor && comment.state == FeedCommentState.Removed) add(resources.getString(SpiralStrings.screen_feed_post_removed_label))
    when {
        comment.state is FeedCommentState.Other -> add(resources.getString(SpiralStrings.screen_feed_comment_not_available))
        comment.isSensitive && !isRevealed -> add(resources.getString(SpiralStrings.screen_feed_sensitive_title))
        else -> add(comment.text)
    }
}.joinToString(", ")

/** The row's buttons as TalkBack's custom actions: its links, Show, Reply, Delete. */
private fun commentActions(
    resources: Resources,
    comment: FeedComment,
    canReply: Boolean,
    isRevealed: Boolean,
    onReveal: () -> Unit,
    onReply: () -> Unit,
    onDelete: () -> Unit,
    onOpenLink: (String) -> Unit,
    onReport: (() -> Unit)?,
): List<CustomAccessibilityAction> {
    fun action(label: String, block: () -> Unit) = CustomAccessibilityAction(label) {
        block()
        true
    }
    return buildList {
        if (comment.state !is FeedCommentState.Other) {
            if (comment.isSensitive && !isRevealed) {
                add(action(resources.getString(SpiralStrings.screen_feed_sensitive_show), onReveal))
            } else {
                FeedLinks.find(comment.text).forEach { link ->
                    val host = link.url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
                    add(action(resources.getString(SpiralStrings.a11y_feed_open_link, host)) { onOpenLink(link.url) })
                }
            }
        }
        if (canReply) add(action(resources.getString(SpiralStrings.screen_feed_comment_reply), onReply))
        if (comment.canDelete) add(action(resources.getString(SpiralStrings.screen_feed_comment_delete), onDelete))
        onReport?.let { add(action(resources.getString(SpiralStrings.screen_feed_report_comment_title), it)) }
    }
}

@Composable
private fun CommentHeader(
    author: FeedAuthor,
    createdAt: Instant,
    now: Instant,
    canDelete: Boolean,
    onDelete: () -> Unit,
    onReport: (() -> Unit)?,
) {
    val resources = LocalResources.current
    val locale = currentLocale()
    val name = author.displayName ?: stringResource(SpiralStrings.screen_feed_author_withheld_name)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Avatar(
            avatarData = AvatarData(id = author.userId, name = author.displayName, url = author.avatarUrl, size = AvatarSize.UserListItem),
            avatarType = AvatarType.User,
            modifier = Modifier.size(24.dp),
        )
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = name,
                style = ElementTheme.typography.fontBodyMdMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (author.isOfficial) {
                Icon(
                    imageVector = CompoundIcons.Verified(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconAccentPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = remember(createdAt, now, locale, resources) { FeedTimeWords.shown(resources, createdAt, now, locale) },
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                softWrap = false,
            )
        }
        // Delete when the person wrote it or it is under their post; Report on someone else's.
        if (canDelete || onReport != null) {
            var isExpanded by remember { mutableStateOf(false) }
            Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                IconButton(onClick = { isExpanded = true }, modifier = Modifier.requiredSize(48.dp)) {
                    Icon(
                        imageVector = CompoundIcons.OverflowHorizontal(),
                        contentDescription = stringResource(SpiralStrings.a11y_feed_post_options),
                        tint = ElementTheme.colors.iconSecondary,
                    )
                }
                DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
                    if (canDelete) {
                        DropdownMenuItem(
                            text = { Text(stringResource(SpiralStrings.screen_feed_comment_delete)) },
                            onClick = {
                                isExpanded = false
                                onDelete()
                            },
                            leadingIcon = { Icon(imageVector = CompoundIcons.Delete(), contentDescription = null) },
                        )
                    }
                    onReport?.let { report ->
                        DropdownMenuItem(
                            text = { Text(stringResource(SpiralStrings.screen_feed_report_comment_title)) },
                            onClick = {
                                isExpanded = false
                                report()
                            },
                            leadingIcon = { Icon(imageVector = CompoundIcons.ChatProblem(), contentDescription = null) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OwnLabel(text: Int) {
    Text(text = stringResource(text), style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textSecondary)
}

@Composable
private fun CommentText(text: String, onOpenLink: (String) -> Unit) {
    val linkColor = ElementTheme.colors.textLinkExternal
    val annotated = remember(text, linkColor) {
        buildAnnotatedString {
            append(text)
            FeedLinks.find(text).forEach { link ->
                addLink(
                    LinkAnnotation.Url(
                        url = link.url,
                        styles = TextLinkStyles(style = SpanStyle(color = linkColor)),
                        linkInteractionListener = { onOpenLink(link.url) },
                    ),
                    start = link.start,
                    end = link.end,
                )
            }
        }
    }
    SelectionContainer {
        Text(text = annotated, style = ElementTheme.typography.fontBodyLgRegular, color = ElementTheme.colors.textPrimary)
    }
}
