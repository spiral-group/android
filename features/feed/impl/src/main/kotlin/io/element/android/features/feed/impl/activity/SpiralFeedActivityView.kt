/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.activity

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedBottomRow
import io.element.android.features.feed.impl.components.FeedEmptyState
import io.element.android.features.feed.impl.components.FeedSyncCapsule
import io.element.android.features.feed.impl.components.FeedTimeWords
import io.element.android.features.feed.impl.components.PREVIEW_NOW
import io.element.android.features.feed.impl.components.currentLocale
import io.element.android.features.feed.impl.components.rememberFeedNow
import io.element.android.libraries.designsystem.atomic.atoms.UnreadIndicatorAtom
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.feed.api.model.FeedActivityEntry
import io.element.android.libraries.feed.api.model.FeedActivityKind
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.api.rules.FeedActivityWords
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import java.util.Locale
import kotlin.time.Instant

/** The rows before the end at which the next page is asked for. */
private const val PREFETCH_ROWS = 5

/**
 * The bell's page (W12 § 6.7): «From Spiral» on top when the person has notices, then likes, comments and replies, newest first. A row
 * opens its post; an unread one has a dot and its words in semibold until the next first page. A sensitive entry hides its previews
 * behind Show.
 */
@Composable
fun SpiralFeedActivityView(
    state: FeedActivityState,
    onBack: () -> Unit,
    onOpen: (FeedTarget) -> Unit,
    modifier: Modifier = Modifier,
    fixedNow: Instant? = null,
    /** The session's snackbars, placed by the page (FeedPageSnackbars). */
    snackbarHost: @Composable () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = snackbarHost,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_feed_activity_title),
                navigationIcon = { BackButton(onClick = onBack) },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val notices: @Composable () -> Unit = {
                state.notices?.let { row ->
                    NoticesRow(unread = row.unread, onClick = { onOpen(FeedTarget.Notices) })
                    HorizontalDivider(modifier = Modifier.padding(start = ROW_TEXT_START))
                }
            }
            when (val content = state.content) {
                is FeedActivityContent.Shown -> if (content.isEmpty) {
                    // «From Spiral» stays whatever the activity: notices are not activity
                    WithNotices(notices) { ActivityEmpty() }
                } else {
                    ActivityList(state = state, now = rememberFeedNow(fixedNow), onOpen = onOpen)
                }
                // Rows of the final size while the first page is read
                FeedActivityContent.Loading -> WithNotices(notices) { ActivityPlaceholders() }
                FeedActivityContent.Unavailable -> WithNotices(notices) {
                    FeedEmptyState(
                        icon = CompoundIcons.Offline(),
                        title = stringResource(SpiralStrings.screen_feed_unavailable_title),
                        message = stringResource(SpiralStrings.screen_feed_unavailable_message),
                        contentPadding = PaddingValues(),
                        onRetry = { state.eventSink(FeedActivityEvent.Retry) },
                    )
                }
                FeedActivityContent.Failed -> WithNotices(notices) {
                    FeedEmptyState(
                        icon = CompoundIcons.Error(),
                        title = stringResource(SpiralStrings.screen_feed_activity_load_failed_title),
                        message = stringResource(SpiralStrings.screen_feed_load_failed_message),
                        contentPadding = PaddingValues(),
                        onRetry = { state.eventSink(FeedActivityEvent.Retry) },
                    )
                }
            }
            Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)) { FeedSyncCapsule(line = state.line) }
        }
    }
}

/** «From Spiral» over a state that isn't a list. Not an item of a lazy list: these states scroll by themselves at a large font. */
@Composable
private fun WithNotices(notices: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        notices()
        Box(modifier = Modifier.weight(1f)) { content() }
    }
}

/** As iOS: a smile near the top, the title and the words under it. */
@Composable
private fun ActivityEmpty() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, top = 64.dp, bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(imageVector = CompoundIcons.Reaction(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(48.dp))
        Text(
            text = stringResource(SpiralStrings.screen_feed_activity_empty_title),
            style = ElementTheme.typography.fontHeadingMdBold,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(top = 16.dp)
                .semantics { heading() },
        )
        Text(
            text = stringResource(SpiralStrings.screen_feed_activity_empty_message),
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

/** Five rows of the size of an entry: an avatar, a line of title and a line of preview. */
@Composable
private fun ActivityPlaceholders() {
    Column(modifier = Modifier.fillMaxSize().testTag(TestTags.spiralFeedActivityPlaceholders)) {
        repeat(PLACEHOLDER_ROWS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = UNREAD_COLUMN, top = 12.dp, bottom = 12.dp, end = 16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(modifier = Modifier.size(AVATAR_SIZE).background(ElementTheme.colors.bgSubtleSecondary, CircleShape))
                Spacer(modifier = Modifier.size(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(modifier = Modifier.fillMaxWidth(0.7f).height(16.dp).background(ElementTheme.colors.bgSubtleSecondary, CircleShape))
                    Box(modifier = Modifier.fillMaxWidth(0.9f).height(12.dp).background(ElementTheme.colors.bgSubtleSecondary, CircleShape))
                }
            }
        }
    }
}

@Composable
private fun ActivityList(state: FeedActivityState, now: Instant, onOpen: (FeedTarget) -> Unit) {
    val listState = rememberLazyListState()
    val latestState by rememberUpdatedState(state)
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - PREFETCH_ROWS && latestState.more == FeedMoreRow.Idle
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { latestState.eventSink(FeedActivityEvent.LoadMore(asked = false)) }
    }
    // The list keeps its first visible row where it is: «From Spiral» read after the rows would land above the screen's top. When the
    // person is at the top, it shows there.
    val hasNotices = state.notices != null
    LaunchedEffect(hasNotices) {
        if (hasNotices && listState.firstVisibleItemIndex <= 1 && listState.firstVisibleItemScrollOffset == 0) listState.requestScrollToItem(0)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag(TestTags.spiralFeedActivityList),
    ) {
        // Always the first item, empty until the notices were read
        item(key = KEY_NOTICES) {
            state.notices?.let { notices ->
                NoticesRow(unread = notices.unread, onClick = { onOpen(FeedTarget.Notices) })
                HorizontalDivider(modifier = Modifier.padding(start = ROW_TEXT_START))
            }
        }
        itemsIndexed(state.entries, key = { _, entry -> entry.id }, contentType = { _, _ -> "entry" }) { index, entry ->
            ActivityRow(
                entry = entry,
                isRevealed = entry.id in state.revealed,
                now = now,
                // At the comment, when the entry is one (W12 § 6.7)
                onClick = { onOpen(FeedTarget.Post(entry.postId, entry.commentId)) }.takeIf { state.pages.post },
                onReveal = { state.eventSink(FeedActivityEvent.Reveal(entry.id)) },
            )
            // Between rows only
            if (index < state.entries.lastIndex) HorizontalDivider(modifier = Modifier.padding(start = ROW_TEXT_START))
        }
        if (state.more != FeedMoreRow.Exhausted) {
            item(key = KEY_MORE) {
                FeedBottomRow(more = state.more, onClick = { state.eventSink(FeedActivityEvent.LoadMore(asked = true)) })
            }
        }
    }
}

/** «From Spiral»: the way to the notices, with their unread count. */
@Composable
private fun NoticesRow(unread: Int, onClick: () -> Unit) {
    val unreadWords = if (unread > 0) pluralStringResource(SpiralPlurals.a11y_feed_notices_unread, unread, unread) else null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(TestTags.spiralFeedActivityNotices),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(start = 4.dp)
                .size(AVATAR_SIZE)
                .background(ElementTheme.colors.bgSubtleSecondary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = CompoundIcons.Notifications(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(SpiralStrings.screen_feed_from_spiral_title),
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
            )
            Text(
                text = stringResource(SpiralStrings.screen_feed_from_spiral_subtitle),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
        if (unread > 0) {
            // Chats' tinted badge, as iOS (decision 333): never a solid one
            Text(
                text = if (unread > MAX_BADGE) "$MAX_BADGE+" else "$unread",
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textBadgeAccent,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .background(ElementTheme.colors.bgBadgeAccent, CircleShape)
                    .widthIn(min = 24.dp)
                    .heightIn(min = 24.dp)
                    .wrapContentHeight()
                    .padding(horizontal = 8.dp)
                    .semantics { unreadWords?.let { contentDescription = it } },
            )
        }
        Icon(imageVector = CompoundIcons.ChevronRight(), contentDescription = null, tint = ElementTheme.colors.iconTertiary)
    }
}

@Composable
private fun ActivityRow(entry: FeedActivityEntry, isRevealed: Boolean, now: Instant, onClick: (() -> Unit)?, onReveal: () -> Unit) {
    val resources = LocalResources.current
    val locale = currentLocale()
    val showsPreviews = !entry.isSensitive || isRevealed
    val title = remember(entry, showsPreviews, resources) { entryTitle(resources, entry, showsPreviews) }
    val context = entryContext(entry)
    val time = remember(entry.at, now, locale, resources) { FeedTimeWords.shown(resources, entry.at, now, locale) }
    val spoken = rowWords(resources, entry, title, context, showsPreviews, now, locale)
    val showWords = stringResource(SpiralStrings.screen_feed_sensitive_show)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(top = 12.dp, bottom = 12.dp, end = 16.dp)
            .testTag(TestTags.spiralFeedActivityEntry)
            .clearAndSetSemantics {
                contentDescription = spoken
                if (onClick != null) {
                    onClick {
                        onClick()
                        true
                    }
                }
                if (!showsPreviews) {
                    val reveal = CustomAccessibilityAction(showWords) {
                        onReveal()
                        true
                    }
                    customActions = listOf(reveal)
                }
            },
        verticalAlignment = Alignment.Top,
    ) {
        // The unread dot leads, in Chats' marker column, beside the avatar
        Box(modifier = Modifier.size(width = UNREAD_COLUMN, height = AVATAR_SIZE), contentAlignment = Alignment.Center) {
            if (entry.isUnread) UnreadIndicatorAtom(count = 0L, dotIndicatorSize = 8.dp)
        }
        ActorAvatar(entry)
        Spacer(modifier = Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val titleText: @Composable (Modifier) -> Unit = { titleModifier ->
                Text(
                    text = title,
                    style = ElementTheme.typography.fontBodyLgRegular.let { if (entry.isUnread) it.copy(fontWeight = FontWeight.SemiBold) else it },
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = titleModifier,
                )
            }
            val timeText: @Composable () -> Unit = {
                Text(
                    text = time,
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            // At a large font the time goes under the words, as in Chats, so that they aren't crushed to a letter a line (iOS)
            if (LocalDensity.current.fontScale >= LARGE_FONT_SCALE) {
                titleText(Modifier)
                timeText()
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    titleText(Modifier.weight(1f))
                    timeText()
                }
            }
            context?.let {
                Text(text = it, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
            }
            if (showsPreviews) {
                Text(
                    text = entry.postPreview,
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(SpiralStrings.screen_feed_sensitive_title),
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                    TextButton(text = showWords, onClick = onReveal, size = ButtonSize.Small)
                }
            }
        }
    }
}

@Composable
private fun ActorAvatar(entry: FeedActivityEntry) {
    val actor = entry.actors.firstOrNull()
    val name = actor?.displayName ?: stringResource(SpiralStrings.screen_feed_author_withheld_name)
    Box {
        Avatar(
            avatarData = AvatarData(id = actor?.userId ?: entry.id, name = name, url = actor?.avatarUrl, size = AvatarSize.UserListItem),
            avatarType = AvatarType.User,
        )
        val isLike = entry.kind == FeedActivityKind.Like
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 6.dp, y = 6.dp)
                // A ring of the page's colour, so the badge stands clear of the avatar (iOS)
                .size(22.dp)
                .background(ElementTheme.colors.bgCanvasDefault, CircleShape)
                .padding(2.dp)
                // The like's disc is the solid red: white reads 4.52:1 on it, 2.82:1 on dark's icon red (operator, 2026-11-29)
                .background(if (isLike) ElementTheme.colors.bgCriticalPrimary else ElementTheme.colors.iconAccentPrimary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                // The like is a heart, as on the card
                imageVector = if (isLike) Icons.Filled.Favorite else CompoundIcons.ChatSolid(),
                contentDescription = null,
                tint = ElementTheme.colors.iconOnSolidPrimary,
                modifier = Modifier.size(11.dp),
            )
        }
    }
}

/** The newest actor's name as the lists show it: a withheld one in neutral words. */
private fun actorName(resources: Resources, entry: FeedActivityEntry): String =
    entry.actors.firstOrNull()?.displayName ?: resources.getString(SpiralStrings.screen_feed_author_withheld_name)

/** "Taras and 3 others liked your post", "Taras: so true"; hidden, a comment says the name alone and a like the whole line. */
internal fun entryTitle(resources: Resources, entry: FeedActivityEntry, showsPreviews: Boolean): String {
    val name = actorName(resources, entry)
    val words = FeedActivityWords.of(entry.kind, name, entry.total, entry.preview?.takeIf { showsPreviews })
    return when (val title = words.title) {
        is FeedActivityWords.Title.LikedOne -> resources.getString(SpiralStrings.screen_feed_activity_liked_one, title.name)
        is FeedActivityWords.Title.LikedMany -> resources.getString(
            SpiralStrings.screen_feed_activity_liked_many,
            title.name,
            resources.getQuantityString(SpiralPlurals.screen_feed_activity_others, title.others, title.others),
        )
        is FeedActivityWords.Title.Quote -> resources.getString(SpiralStrings.screen_feed_activity_quote, title.name, title.text)
        is FeedActivityWords.Title.Name -> title.name
    }
}

@Composable
private fun entryContext(entry: FeedActivityEntry): String? = when (entry.kind) {
    FeedActivityKind.Like -> null
    FeedActivityKind.Comment -> stringResource(SpiralStrings.screen_feed_activity_comment_context)
    FeedActivityKind.Reply -> stringResource(SpiralStrings.screen_feed_activity_reply_context)
}

/** The row as one TalkBack node, never a hidden preview. */
private fun rowWords(
    resources: Resources,
    entry: FeedActivityEntry,
    title: String,
    context: String?,
    showsPreviews: Boolean,
    now: Instant,
    locale: Locale,
): String = listOfNotNull(
    title,
    context,
    if (showsPreviews) entry.postPreview else resources.getString(SpiralStrings.screen_feed_sensitive_title),
    FeedTimeWords.spoken(entry.at, now, locale),
    resources.getString(SpiralStrings.a11y_feed_notice_unread).takeIf { entry.isUnread },
).joinToString(", ")

private val AVATAR_SIZE = 40.dp

/** The unread dot's column before the avatar. */
private val UNREAD_COLUMN = 16.dp

/** Where a row's words start: the dot's column, the avatar and the gap after it. */
private val ROW_TEXT_START = UNREAD_COLUMN + AVATAR_SIZE + 12.dp

/** From here on the time goes under the words. */
private const val LARGE_FONT_SCALE = 1.5f
private const val PLACEHOLDER_ROWS = 5
private const val MAX_BADGE = 99
private const val KEY_NOTICES = "notices"
private const val KEY_MORE = "more"

@PreviewsDayNight
@Composable
internal fun SpiralFeedActivityViewPreview(@PreviewParameter(FeedActivityStatePreviewParam::class) state: FeedActivityState) = ElementPreview {
    SpiralFeedActivityView(state = state, onBack = {}, onOpen = {}, fixedNow = PREVIEW_NOW)
}
