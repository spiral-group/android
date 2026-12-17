/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.feed.api.FeedEntryPoint
import io.element.android.features.feed.api.FeedReportSubject
import io.element.android.features.feed.api.FeedTarget
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedContentKind
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.rules.FeedLinks
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTag
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import java.text.NumberFormat
import java.util.Locale
import kotlin.time.Instant

/** What a card asks of its screen. */
@Immutable
sealed interface FeedCardAction {
    data object OpenPost : FeedCardAction

    data object OpenAuthor : FeedCardAction

    data object Like : FeedCardAction

    data object OpenLikers : FeedCardAction

    data object Comment : FeedCardAction

    data object Share : FeedCardAction

    data object Hide : FeedCardAction

    data object Report : FeedCardAction

    /** "Show" on a sensitive post. */
    data object Reveal : FeedCardAction

    /** A link in the text, as written there: only http(s) is ever one (W12 § 11.2). */
    data class OpenLink(val url: String) : FeedCardAction
}

/** How a screen draws a post (A19-A21 § 7.4). */
enum class FeedPostCardStyle {
    List,

    /** Latest's pinned post: its own tinted card, "Pinned", the text cut to [PINNED_LINES] lines. */
    Pinned,

    /**
     * The post on its own page (W12 § 6.2): the full width, no "…" (the page's bar has it), no tap on itself, and the text one step
     * larger unless it is longer than [OPENED_LARGE_TEXT_LIMIT] characters.
     */
    Opened,
}

/** Longer than this, an opened post's text keeps the list's size. */
internal const val OPENED_LARGE_TEXT_LIMIT = 280

/** The pinned post's lines before "Read more". */
internal const val PINNED_LINES = 4

/** At this font scale and above the text takes the whole width and the time goes under the name (W12 § 6.2 [A]). */
private const val LARGE_FONT_SCALE = 1.5f

/** The column of the text: the avatar's width and the gap after it. */
private val TEXT_COLUMN_INSET = 32.dp + 12.dp

/** The height of the like, comment and share row, whatever the counts (W12 § 10.4). */
internal val ENGAGEMENT_BAR_HEIGHT = 48.dp

/**
 * Which pages this build has (A21: F2 the composer; F3 the post, the author, the likers, own posts; F4 the activity, the notices,
 * sharing, reports).
 * Nothing on screen promises one that isn't there: its control is left out, or keeps its slot without being a button.
 */
@Immutable
data class FeedPages(
    val post: Boolean,
    val author: Boolean,
    val likers: Boolean,
    val share: Boolean,
    val report: Boolean,
    val activity: Boolean,
    val ownPosts: Boolean,
    val notices: Boolean,
) {
    companion object {
        /** None of them. */
        val NONE = FeedPages(
            post = false,
            author = false,
            likers = false,
            share = false,
            report = false,
            activity = false,
            ownPosts = false,
            notices = false,
        )

        /** This build's: every page, for the previews. */
        val BUILT = FeedPages(post = true, author = true, likers = true, share = true, report = true, activity = true, ownPosts = true, notices = true)

        /** The pages [entryPoint] has. */
        fun of(entryPoint: FeedEntryPoint) = FeedPages(
            post = entryPoint.canOpen(FeedTarget.Post("")),
            author = entryPoint.canOpen(FeedTarget.Author("")),
            likers = entryPoint.canOpen(FeedTarget.Likers("")),
            share = entryPoint.canOpen(FeedTarget.Share("")),
            report = entryPoint.canOpen(FeedTarget.Report(FeedReportSubject.Post(""))),
            activity = entryPoint.canOpen(FeedTarget.Activity),
            ownPosts = entryPoint.canOpen(FeedTarget.OwnPosts),
            notices = entryPoint.canOpen(FeedTarget.Notices),
        )
    }
}

/**
 * A post in a list (W12 § 6.2): the avatar, the name, the seal and the time, "…" at the end; the text, a sensitive cover or the
 * unsupported box; the like, comment and share row. TalkBack reads it as one node with custom actions; a tap on the text outside a link
 * opens the post when this build has its page. [isRevealed]: the person showed this sensitive post on this screen.
 */
@Composable
fun SpiralFeedPostCard(
    post: FeedPost,
    now: Instant,
    pages: FeedPages,
    onAction: (FeedCardAction) -> Unit,
    modifier: Modifier = Modifier,
    style: FeedPostCardStyle = FeedPostCardStyle.List,
    isRevealed: Boolean = false,
) {
    SideEffect { FeedCardCompositions.listener?.invoke(post.id) }
    if (!post.isAvailable) {
        NoticeBox(
            text = stringResource(SpiralStrings.screen_feed_post_not_available_title),
            modifier = modifier
                .fillMaxWidth()
                .padding(16.dp)
                .testTag(TestTags.spiralFeedPost),
        )
        return
    }
    val isPinned = style == FeedPostCardStyle.Pinned
    val isOpened = style == FeedPostCardStyle.Opened
    val opensPost = pages.post && !isOpened
    val isLargeFont = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    val isIndented = !isOpened && !isLargeFont
    val resources = LocalResources.current
    val locale = currentLocale()
    val label = remember(post, now, isPinned, isRevealed, locale, resources) {
        cardLabel(resources, post = post, now = now, isPinned = isPinned, isRevealed = isRevealed, locale = locale)
    }
    val currentOnAction by rememberUpdatedState(onAction)
    val actions = remember(post, isRevealed, pages, isOpened, resources) {
        cardActions(resources, post = post, isRevealed = isRevealed, pages = pages, isOpened = isOpened) { currentOnAction(it) }
    }
    Column(
        modifier = modifier
            .testTag(TestTags.spiralFeedPost)
            .fillMaxWidth()
            .then(if (isPinned) Modifier.pinnedCard() else Modifier)
            .then(if (opensPost) Modifier.clickable(onClick = { onAction(FeedCardAction.OpenPost) }) else Modifier)
            // One node for a screen reader, its parts cleared; «Read more» stays a button of its own.
            .semantics(mergeDescendants = true) {
                contentDescription = label
                if (opensPost) {
                    role = Role.Button
                    onClick {
                        currentOnAction(FeedCardAction.OpenPost)
                        true
                    }
                }
                customActions = actions
            }
            .padding(horizontal = if (isPinned) 12.dp else 16.dp)
            .padding(top = 12.dp, bottom = if (post.hasEngagement) 0.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isPinned) {
            PinnedLabel(modifier = Modifier.padding(start = if (isIndented) TEXT_COLUMN_INSET else 0.dp))
        }
        // The page says why in its banner
        ownMarker(post)?.takeUnless { isOpened }?.let { marker ->
            OwnMarker(text = stringResource(marker), modifier = Modifier.padding(start = if (isIndented) TEXT_COLUMN_INSET else 0.dp))
        }
        if (isIndented) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AuthorAvatar(post = post, isTappable = pages.author, onClick = { onAction(FeedCardAction.OpenAuthor) })
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Header(post = post, now = now, isStacked = false, hasMenu = true, pages = pages, onAction = onAction)
                    Details(post = post, style = style, isRevealed = isRevealed, pages = pages, onAction = onAction)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AuthorAvatar(post = post, isTappable = pages.author, onClick = { onAction(FeedCardAction.OpenAuthor) })
                    Header(
                        post = post,
                        now = now,
                        isStacked = isLargeFont,
                        hasMenu = !isOpened,
                        pages = pages,
                        onAction = onAction,
                        modifier = Modifier.weight(1f),
                    )
                }
                Details(post = post, style = style, isRevealed = isRevealed, pages = pages, onAction = onAction)
            }
        }
    }
}

/** The person's own post that isn't simply visible says why (W12 § 6.2, own post states); only they see it. */
@StringRes
private fun ownMarker(post: FeedPost): Int? = when {
    !post.isAuthor -> null
    post.state == FeedPostState.Held -> SpiralStrings.screen_feed_post_held_label
    post.state == FeedPostState.Removed -> SpiralStrings.screen_feed_post_removed_label
    post.content.isSensitive -> SpiralStrings.screen_feed_post_sensitive_notice
    else -> null
}

@Composable
private fun OwnMarker(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(imageVector = CompoundIcons.Info(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(16.dp))
        Text(text = text, style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textSecondary)
    }
}

/** For the tests of § 10.7: which cards were composed. Off unless a test listens. */
@VisibleForTesting
internal object FeedCardCompositions {
    @Volatile
    var listener: ((String) -> Unit)? = null
}

/** A state newer than the build, a hidden author: "not available", no author, no tap. */
internal val FeedPost.isAvailable: Boolean
    get() = state == FeedPostState.Visible || state == FeedPostState.Held || state == FeedPostState.Removed

/** Held and removed posts have no engagement row. */
internal val FeedPost.hasEngagement: Boolean get() = state == FeedPostState.Visible

/** Until a sensitive post is shown, it can't be shared (decision 267). */
private fun FeedPost.canShare(isRevealed: Boolean) = hasEngagement && (!content.isSensitive || isRevealed)

/** A faint accent tint inside a thin accent outline, half of each token, as iOS's pinned card. */
@Composable
private fun Modifier.pinnedCard(): Modifier {
    val shape = RoundedCornerShape(SpiralRadius.listCard)
    return this
        .clip(shape)
        .background(ElementTheme.colors.bgAccentSelected.faded(), shape)
        .border(1.dp, ElementTheme.colors.borderAccentSubtle.faded(), shape)
}

private const val PINNED_TINT = 0.5f

private fun Color.faded() = copy(alpha = alpha * PINNED_TINT)

@Composable
private fun PinnedLabel(modifier: Modifier = Modifier) {
    Row(modifier = modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
            imageVector = CompoundIcons.PinSolid(),
            contentDescription = null,
            tint = ElementTheme.colors.textActionAccent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(SpiralStrings.screen_feed_pinned_label),
            style = ElementTheme.typography.fontBodySmMedium,
            color = ElementTheme.colors.textActionAccent,
        )
    }
}

@Composable
private fun AuthorAvatar(post: FeedPost, isTappable: Boolean, onClick: () -> Unit) {
    // A 48 dp target around the 32 dp avatar, reaching into the margin and the gap; the layout keeps the avatar's size.
    Box(modifier = Modifier.size(AVATAR_SIZE).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .requiredSize(48.dp)
                .then(if (isTappable) Modifier.clickable(onClick = onClick) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Avatar(
                avatarData = AvatarData(
                    id = post.author.userId,
                    name = post.author.displayName,
                    url = post.author.avatarUrl,
                    size = AvatarSize.TimelineSender,
                ),
                avatarType = AvatarType.User,
            )
        }
    }
}

private val AVATAR_SIZE = 32.dp

@Composable
private fun authorName(post: FeedPost): String =
    post.author.displayName ?: stringResource(SpiralStrings.screen_feed_author_withheld_name)

/** The name and the time, then "…" at the end. [isStacked]: the time under the name, at a large font. */
@Composable
private fun Header(
    post: FeedPost,
    now: Instant,
    isStacked: Boolean,
    hasMenu: Boolean,
    pages: FeedPages,
    onAction: (FeedCardAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = currentLocale()
    val resources = LocalResources.current
    // Hide and Report are the card's actions for a screen reader too.
    Row(modifier = modifier.fillMaxWidth().clearAndSetSemantics {}, verticalAlignment = Alignment.Top) {
        val nameAndSeal: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = authorName(post),
                    style = ElementTheme.typography.fontBodyLgMedium,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = if (isStacked) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (post.author.isOfficial) {
                    Icon(
                        imageVector = CompoundIcons.Verified(),
                        contentDescription = null,
                        tint = ElementTheme.colors.iconAccentPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        val time: @Composable () -> Unit = {
            Text(
                text = remember(post.createdAt, now, locale, resources) { FeedTimeWords.shown(resources, post.createdAt, now, locale) },
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (isStacked) {
            Column(modifier = Modifier.weight(1f)) {
                nameAndSeal()
                time()
            }
        } else {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(modifier = Modifier.weight(1f, fill = false)) { nameAndSeal() }
                time()
            }
        }
        if (post.hasEngagement && hasMenu) {
            PostMenu(post = post, canReport = pages.report, onAction = onAction)
        }
    }
}

/** "…": Hide, and Report once its page is built; never on the person's own post (W12 § 6.1). */
@Composable
private fun PostMenu(post: FeedPost, canReport: Boolean, onAction: (FeedCardAction) -> Unit) {
    if (post.isAuthor) return
    var isExpanded by remember { mutableStateOf(false) }
    // The glyph's size in the layout, so that the name keeps its line; the 48 dp target reaches into the margins.
    Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        IconButton(
            onClick = { isExpanded = true },
            modifier = Modifier
                .requiredSize(48.dp)
                .testTag(TestTags.spiralFeedPostMenu),
        ) {
            Icon(
                imageVector = CompoundIcons.OverflowHorizontal(),
                contentDescription = stringResource(SpiralStrings.a11y_feed_post_options),
                tint = ElementTheme.colors.iconSecondary,
            )
        }
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(SpiralStrings.screen_feed_hide_action)) },
                onClick = {
                    isExpanded = false
                    onAction(FeedCardAction.Hide)
                },
                leadingIcon = { Icon(imageVector = CompoundIcons.VisibilityOff(), contentDescription = null) },
            )
            if (canReport) {
                DropdownMenuItem(
                    text = { Text(stringResource(SpiralStrings.screen_feed_report_post_action)) },
                    onClick = {
                        isExpanded = false
                        onAction(FeedCardAction.Report)
                    },
                    leadingIcon = { Icon(imageVector = CompoundIcons.ChatProblem(), contentDescription = null) },
                )
            }
        }
    }
}

@Composable
private fun Details(
    post: FeedPost,
    style: FeedPostCardStyle,
    isRevealed: Boolean,
    pages: FeedPages,
    onAction: (FeedCardAction) -> Unit,
) {
    when {
        post.content.isSensitive && !isRevealed -> SensitiveCover(onShow = { onAction(FeedCardAction.Reveal) })
        post.content.kind is FeedContentKind.Other -> NoticeBox(text = stringResource(SpiralStrings.screen_feed_post_unsupported))
        // A post with media draws its text; images are not drawn in v1 (W12 § 15 question 6).
        post.content.text.isNotBlank() -> PostText(
            postId = post.id,
            text = post.content.text,
            style = style,
            opensPost = pages.post,
            onAction = onAction,
        )
    }
    if (post.hasEngagement) {
        EngagementBar(post = post, isRevealed = isRevealed, pages = pages, onAction = onAction)
    }
}

/** The text with its http(s) links; a tap outside a link reaches the card. */
@Composable
private fun PostText(postId: String, text: String, style: FeedPostCardStyle, opensPost: Boolean, onAction: (FeedCardAction) -> Unit) {
    val linkColor = ElementTheme.colors.textLinkExternal
    val annotated = remember(text, linkColor) {
        buildAnnotatedString {
            append(text)
            FeedLinks.find(text).forEach { link ->
                addLink(
                    LinkAnnotation.Url(
                        url = link.url,
                        styles = TextLinkStyles(style = SpanStyle(color = linkColor)),
                        linkInteractionListener = { onAction(FeedCardAction.OpenLink(link.url)) },
                    ),
                    start = link.start,
                    end = link.end,
                )
            }
        }
    }
    val isLarge = style == FeedPostCardStyle.Opened && text.length <= OPENED_LARGE_TEXT_LIMIT
    val textStyle = (if (isLarge) ElementTheme.typography.fontHeadingSmRegular else ElementTheme.typography.fontBodyLgRegular)
        .copy(color = ElementTheme.colors.textPrimary)
    if (style == FeedPostCardStyle.Pinned) {
        ClampedText(postId = postId, text = annotated, style = textStyle, opensPost = opensPost, onOpenPost = { onAction(FeedCardAction.OpenPost) })
    } else {
        Box(modifier = Modifier.clearAndSetSemantics {}) {
            Text(text = annotated, style = textStyle)
        }
    }
}

/**
 * The pinned text cut to [PINNED_LINES] lines, with "Read more" only when something was cut. Measured in the first frame, so the card
 * never grows a line later (W12 § 10.4). «Read more» opens the post when its page is built ([opensPost]); until then it shows the whole
 * text in place, for as long as the screen lives. A screen reader has the whole text in the card's label either way.
 */
@Composable
private fun ClampedText(postId: String, text: AnnotatedString, style: TextStyle, opensPost: Boolean, onOpenPost: () -> Unit) {
    var isExpanded by rememberSaveable(postId) { mutableStateOf(false) }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val isCut = remember(text, style, constraints.maxWidth) {
            measurer.measure(text, style, maxLines = PINNED_LINES, constraints = Constraints(maxWidth = constraints.maxWidth)).hasVisualOverflow
        }
        val isClamped = isCut && !isExpanded
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // The card's label has the text, for a screen reader
            Box(modifier = Modifier.clearAndSetSemantics {}) {
                Text(
                    text = text,
                    style = style,
                    maxLines = if (isClamped) PINNED_LINES else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isClamped) {
                Text(
                    text = stringResource(SpiralStrings.screen_feed_read_more),
                    style = ElementTheme.typography.fontBodyLgMedium,
                    color = ElementTheme.colors.textActionAccent,
                    modifier = Modifier
                        .testTag(TestTags.spiralFeedReadMore)
                        .clickable(role = Role.Button) { if (opensPost) onOpenPost() else isExpanded = true }
                        .minimumInteractiveComponentSize()
                        .wrapContentHeight(Alignment.CenterVertically),
                )
            }
        }
    }
}

@Composable
private fun SensitiveCover(onShow: () -> Unit) {
    // Its Show is the card's action for a screen reader.
    Column(
        modifier = Modifier
            .clearAndSetSemantics {}
            .fillMaxWidth()
            .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(SpiralRadius.block))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(imageVector = CompoundIcons.VisibilityOff(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
            Text(
                text = stringResource(SpiralStrings.screen_feed_sensitive_title),
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
            )
        }
        Text(
            text = stringResource(SpiralStrings.screen_feed_sensitive_message),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
        )
        OutlinedButton(
            text = stringResource(SpiralStrings.screen_feed_sensitive_show),
            onClick = onShow,
            size = ButtonSize.Small,
        )
    }
}

/** A grey box with one line: a post this build can't draw, or one that isn't available. */
@Composable
internal fun NoticeBox(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
        modifier = modifier
            .fillMaxWidth()
            .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(SpiralRadius.block))
            .padding(12.dp),
    )
}

/**
 * Like, comment and share at the text's start, each count beside its glyph and only above zero; 48 dp high whatever the counts. The
 * heart's target reaches into the margin, so its glyph stands on the text's edge.
 */
@Composable
private fun EngagementBar(post: FeedPost, isRevealed: Boolean, pages: FeedPages, onAction: (FeedCardAction) -> Unit) {
    // Its buttons are the card's actions for a screen reader.
    Row(
        modifier = Modifier
            .clearAndSetSemantics {}
            .height(ENGAGEMENT_BAR_HEIGHT)
            .offset(x = (-12).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val heartScale = remember { Animatable(1f) }
        var wasLiked by remember { mutableStateOf(post.isLiked) }
        LaunchedEffect(post.isLiked) {
            // A small bounce when the heart fills; the system's animation scale turns it off.
            if (post.isLiked && !wasLiked) {
                heartScale.animateTo(BOUNCE_SCALE, tween(BOUNCE_MILLIS))
                heartScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
            }
            wasLiked = post.isLiked
        }
        EngagementButton(
            icon = if (post.isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            iconTint = if (post.isLiked) ElementTheme.colors.iconCriticalPrimary else ElementTheme.colors.iconSecondary,
            count = post.counts.likes,
            onClick = { onAction(FeedCardAction.Like) },
            onCountClick = { onAction(FeedCardAction.OpenLikers) }.takeIf { pages.likers },
            iconModifier = Modifier.scale(heartScale.value),
            testTag = TestTags.spiralFeedLike,
        )
        if (post.commentsEnabled) {
            EngagementButton(
                icon = CompoundIcons.Chat(),
                iconTint = ElementTheme.colors.iconSecondary,
                count = post.counts.comments,
                // A glyph and its count until the post's page is built
                onClick = { onAction(FeedCardAction.Comment) }.takeIf { pages.post },
            )
        }
        EngagementButton(
            icon = CompoundIcons.ShareAndroid(),
            iconTint = ElementTheme.colors.iconSecondary,
            count = post.counts.shares,
            onClick = { onAction(FeedCardAction.Share) }.takeIf { pages.share },
            isEnabled = post.canShare(isRevealed),
        )
    }
}

@Composable
private fun EngagementButton(
    icon: ImageVector,
    iconTint: Color,
    count: Long,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    onCountClick: (() -> Unit)? = null,
    isEnabled: Boolean = true,
    testTag: TestTag? = null,
) {
    val locale = currentLocale()
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .then(if (onClick != null) Modifier.clickable(enabled = isEnabled, onClick = onClick) else Modifier)
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isEnabled) iconTint else ElementTheme.colors.iconDisabled,
                modifier = iconModifier.size(20.dp),
            )
        }
        if (count > 0) {
            Box(
                modifier = Modifier
                    .sizeIn(minHeight = 48.dp)
                    .then(if (onCountClick != null) Modifier.clickable(onClick = onCountClick) else Modifier)
                    .padding(end = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    // In full with the locale's grouping, never "1.2K"; figures of one width, so a new count moves nothing after it.
                    text = remember(count, locale) { NumberFormat.getIntegerInstance(locale).format(count) },
                    style = ElementTheme.typography.fontBodyMdRegular.copy(fontFeatureSettings = "tnum"),
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else {
            Spacer(modifier = Modifier.width(4.dp))
        }
    }
}

private const val BOUNCE_SCALE = 1.25f
private const val BOUNCE_MILLIS = 120

/** What TalkBack says of the card (W12 § 6.2): one node, in this order, joined by ", ". */
private fun cardLabel(resources: Resources, post: FeedPost, now: Instant, isPinned: Boolean, isRevealed: Boolean, locale: Locale): String {
    val parts = buildList {
        if (isPinned) add(resources.getString(SpiralStrings.screen_feed_pinned_label))
        add(post.author.displayName ?: resources.getString(SpiralStrings.screen_feed_author_withheld_name))
        if (post.author.isOfficial) add(resources.getString(SpiralStrings.screen_feed_official_label))
        add(FeedTimeWords.spoken(post.createdAt, now, locale))
        ownMarker(post)?.let { add(resources.getString(it)) }
        when {
            post.content.isSensitive && !isRevealed -> add(resources.getString(SpiralStrings.screen_feed_sensitive_title))
            post.content.kind is FeedContentKind.Other -> add(resources.getString(SpiralStrings.screen_feed_post_unsupported))
            post.content.text.isNotBlank() -> add(post.content.text)
        }
        if (post.hasEngagement) {
            if (post.isLiked) add(resources.getString(SpiralStrings.a11y_feed_liked_by_you))
            resources.countWords(post.counts.likes, SpiralPlurals.a11y_feed_likes)?.let(::add)
            resources.countWords(post.counts.comments, SpiralPlurals.a11y_feed_comments)?.let(::add)
            resources.countWords(post.counts.shares, SpiralPlurals.a11y_feed_shares)?.let(::add)
        }
    }
    return parts.joinToString(", ")
}

private fun Resources.countWords(count: Long, plural: Int): String? {
    val n = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return if (n > 0) getQuantityString(plural, n, n) else null
}

/** The card's buttons as TalkBack's custom actions (W12 § 6.2), only those whose page this build has. */
private fun cardActions(
    resources: Resources,
    post: FeedPost,
    isRevealed: Boolean,
    pages: FeedPages,
    isOpened: Boolean,
    onAction: (FeedCardAction) -> Unit,
): List<CustomAccessibilityAction> {
    fun action(label: String, action: FeedCardAction) = CustomAccessibilityAction(label) {
        onAction(action)
        true
    }
    val name = post.author.displayName ?: resources.getString(SpiralStrings.screen_feed_author_withheld_name)
    return buildList {
        if (pages.author) add(action(resources.getString(SpiralStrings.a11y_feed_open_author, name), FeedCardAction.OpenAuthor))
        if (post.content.isSensitive && !isRevealed) {
            add(action(resources.getString(SpiralStrings.screen_feed_sensitive_show), FeedCardAction.Reveal))
        } else if (post.content.kind !is FeedContentKind.Other) {
            FeedLinks.find(post.content.text).forEach {
                add(action(resources.getString(SpiralStrings.a11y_feed_open_link, it.url.hostOf()), FeedCardAction.OpenLink(it.url)))
            }
        }
        if (post.hasEngagement) {
            val like = if (post.isLiked) SpiralStrings.a11y_feed_unlike else SpiralStrings.a11y_feed_like
            add(action(resources.getString(like), FeedCardAction.Like))
            if (pages.likers && post.counts.likes > 0) add(action(resources.getString(SpiralStrings.a11y_feed_show_likers), FeedCardAction.OpenLikers))
            if (pages.post && post.commentsEnabled) add(action(resources.getString(SpiralStrings.a11y_feed_comment), FeedCardAction.Comment))
            if (pages.share && post.canShare(isRevealed)) add(action(resources.getString(SpiralStrings.screen_feed_share_action), FeedCardAction.Share))
            // The opened post's Hide and Report are its page's menu
            if (!post.isAuthor && !isOpened) {
                add(action(resources.getString(SpiralStrings.screen_feed_hide_action), FeedCardAction.Hide))
                if (pages.report) add(action(resources.getString(SpiralStrings.screen_feed_report_post_action), FeedCardAction.Report))
            }
        }
    }
}

private fun String.hostOf(): String = substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')

@PreviewsDayNight
@Composable
internal fun SpiralFeedPostCardPreview(@PreviewParameter(FeedPostCardSamplePreviewParam::class) sample: FeedPostCardSample) = ElementPreview {
    SpiralFeedPostCard(
        post = sample.post,
        now = PREVIEW_NOW,
        pages = FeedPages.NONE,
        onAction = {},
        style = sample.style,
        isRevealed = sample.isRevealed,
    )
}
