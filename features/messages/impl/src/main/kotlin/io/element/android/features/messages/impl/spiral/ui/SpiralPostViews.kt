/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.ProvideThemeColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.messages.impl.spiral.posts.SpiralPostCardState
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralDraftContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralGeneratingContent
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostFailure
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.libraries.androidutils.system.openGooglePlay
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.PostShape
import io.element.android.libraries.spiralrules.posts.SpiralPostFallback
import io.element.android.libraries.ui.common.layout.ContentAvoidingLayoutData
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

private const val POST_MAX_WIDTH_DP = 340
private const val LINE_MAX_LINES = 3

// Below this a card lays its words out in a row: a 4:1 post is 85 dp high in a full-width bubble, a 3:1 one 113 dp
private const val ROW_BELOW_HEIGHT_DP = 120
private const val BAND_PERIOD_MS = 1600
private const val GAP_DP = 6f
private const val MIN_TOUCH_DP = 48f
private const val LOADING_MARK_AFTER_MS = 300
private const val CARD_PADDING_DP = 8

/** How a post or a draft sits in what holds it (iOS `TimelineItemBubbledStylerView.bubbleInsets` and `contentCornerRadius`). */
internal enum class SpiralPostFit(val shape: Shape) {
    /** On its own, out of any bubble (a card's preview): its own round. Every timeline, the pinned list's included, draws a bubble. */
    Alone(RoundedCornerShape(SpiralRadius.block)),

    /** Edge to edge in its bubble, whose shape rounds its top corners; the strip with the time is under it. No frame of the bubble's colour. */
    FillsBubble(RectangleShape),

    /** Under a quote: 8 in from the bubble's sides, with a thumbnail's round. */
    UnderQuote(RoundedCornerShape(SpiralRadius.thumbnail)),
}

/** The fit of the post or draft drawn here; its bubble provides it. */
@Suppress("CompositionLocalAllowlist") // Upstream's content view sits between the bubble and the post and passes nothing of the bubble on
internal val LocalSpiralPostFit = staticCompositionLocalOf { SpiralPostFit.Alone }

/** How [content] sits in its bubble: a post or a draft fills it, under a quote it keeps the quote's inset; anything else isn't one. */
internal fun spiralPostFit(content: TimelineItemEventContent, hasQuote: Boolean): SpiralPostFit = when {
    content !is SpiralPostContent && content !is SpiralDraftContent -> SpiralPostFit.Alone
    hasQuote -> SpiralPostFit.UnderQuote
    else -> SpiralPostFit.FillsBubble
}

/**
 * An interactive post in its bubble (W3 § 12, W9 § 9, iOS `SpiralAppPostFrame`'s card): the card in the shape the post will run in, sized
 * from its aspect before anything loads, so nothing moves when its actions are read. Its line is the newest vouched summary's, else the
 * post's title (its `body` when it names none, as the SDK reads it; iOS's `post.title`); under it the countdown, and a subtitle that
 * names a line's writer who isn't the author, or says it is interactive while it has no line. Until the runtime comes (I4) it doesn't run.
 *
 * The fallback card (W9 § 9): on a phone that can't play posts, or for a runtime this build doesn't carry, the subtitle says why instead,
 * and TalkBack reads it with the line; an old WebView's comes with a button to its store page. It needs no WebView.
 *
 * A live post's card says why its start failed, laid out as a reason, with Retry (held while a try loads; iOS lane AY; none for a file
 * the server no longer has, D10), and «Tap to open» while every slot runs a post the reader sees as much: a tap on the card makes it the
 * next holder (W9 § 8.7).
 */
@Composable
internal fun SpiralPostView(
    content: SpiralPostContent,
    state: SpiralPostCardState,
    onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val timeline = LocalSpiralPostTimeline.current
    val ref = content.liveRef()
    // The post is drawn in the theme's colours on any bubble, as its page is (iOS `SpiralAppPostFrame`): its cover and its page share
    // one ground, so nothing changes colour as it starts
    ProvideThemeColors {
        BoxWithConstraints(modifier = modifier.widthIn(max = POST_MAX_WIDTH_DP.dp)) {
            val width = minOf(maxWidth.value.toInt(), POST_MAX_WIDTH_DP)
            val size = PostShape.size(content.displayAspect, maxWidth = width, maxTallHeight = PostShape.MAX_TALL_HEIGHT_DP)
            val isCard = state.fallback != null || state.waitsForRoom
            if (timeline == null || ref == null || isCard) {
                // A post waiting to know its room's encryption looks as one that loads: not run, not refused (§ B3)
                Box {
                    PostCard(content, state, size, cover = null, onContentLayoutChange)
                    if (state.waitsForRoom) LoadingMark(Modifier.align(Alignment.TopEnd))
                }
            } else {
                // The live post in the card's own box: the same size before, while and after it loads (W9 § 4.8), so nothing moves
                // A finger held still on the running app opens the message's actions too (iOS `SpiralAppSurface`)
                val shape = Modifier.size(size.width.dp, size.height.dp).clip(LocalSpiralPostFit.current.shape)
                timeline.Post(ref, shape, onLongClick) { cover ->
                    Box(Modifier.fillMaxSize()) {
                        PostCard(
                            content = content,
                            state = state,
                            size = size,
                            cover = cover,
                            onContentLayoutChange = onContentLayoutChange,
                            onRetry = { timeline.retry(ref) },
                            onTapToOpen = { timeline.tapToOpen(ref) },
                            onLongClick = onLongClick,
                        )
                        if (cover.isLoading) LoadingMark(Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        }
    }
}

/** The post a live row runs; none for a local echo (no event yet) or a post that names no code. */
internal fun SpiralPostContent.liveRef(): SpiralPostRef? {
    val eventId = eventId ?: return null
    val source = artifactSource ?: return null
    if (artifactSha256.isEmpty()) return null
    return SpiralPostRef(eventId, artifactSha256, SpiralPostCode.Remote(source), runtime, senderId, title, cameInClear = cameInClear)
}

/** A spinner, only once a start has taken 300 ms (W9 § 4.3): a quick start shows none. The card says it to a screen reader (its state). */
@Composable
private fun LoadingMark(modifier: Modifier = Modifier) {
    // A preview has no time passing: it shows the mark as it is once late
    val isPreview = LocalInspectionMode.current
    var isLate by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) {
        delay(LOADING_MARK_AFTER_MS.milliseconds)
        isLate = true
    }
    if (isLate) {
        CircularProgressIndicator(strokeWidth = 2.dp, modifier = modifier.padding(8.dp).size(16.dp).semantics { hideFromAccessibility() })
    }
}

/**
 * The card: a post's line, countdown and subtitle in its shape (iOS `SpiralAppPostFrame`'s card). [cover] is the live post's state, none
 * where the post can't run: a start that failed says why, with Retry ([onRetry]); a post waiting for a slot says «Tap to open», and the tap
 * is [onTapToOpen], while a long press stays the bubble's ([onLongClick]: reply, react, delete); a runtime this build doesn't carry asks
 * for the app's update.
 */
@Composable
private fun PostCard(
    content: SpiralPostContent,
    state: SpiralPostCardState,
    size: PostShape.Size,
    cover: SpiralPostCover?,
    onContentLayoutChange: (ContentAvoidingLayoutData) -> Unit,
    onRetry: () -> Unit = {},
    onTapToOpen: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
) {
    val line = state.line ?: content.title
    val countdownWords = state.countdownToMs?.let { rememberCountdownWords(it) }
    // A runtime this build doesn't carry is found at the mount too (the manifest's), not only from the event
    val fallback = state.fallback ?: SpiralPostFallback.NeedsNewerApp.takeIf { cover?.needsNewerApp == true }
    // A reason for the phone or the runtime wins over a failure: no Retry cures it
    val failure = cover?.failure?.takeIf { fallback == null }
    val reason = fallback?.let { fallbackWords(it) } ?: failure?.let { failureWords(it) }
    val tapWords = stringResource(SpiralStrings.screen_post_tap_to_open).takeIf { reason == null && cover?.waitsForTap == true }
    val label = stringResource(SpiralStrings.a11y_spiral_app_post, listOfNotNull(line, countdownWords, reason ?: tapWords).joinToString(", "))
    // What its corner's spinner shows, said: waiting to know the room's encryption, or its app starting; the spinner is no stop of its own
    val loadingWords = stringResource(CommonStrings.common_loading).takeIf { state.waitsForRoom || cover?.isLoading == true }
    val subtitle = when {
        reason != null -> reason
        tapWords != null -> tapWords
        state.line == null -> stringResource(SpiralStrings.spiral_app_not_running)
        state.writerName != null -> stringResource(SpiralStrings.spiral_app_card_line_by, state.writerName)
        else -> content.title
    }
    val update = (fallback as? SpiralPostFallback.NeedsWebViewUpdate)?.packageName
    // A file the server no longer has says so, and offers no Retry that could never work (D10)
    val hasRetry = failure?.offersRetry == true
    val hasButton = update != null || hasRetry
    // Retry stays in place, held, while a try loads: the card doesn't move under the finger
    val isRetryEnabled = cover?.isLoading != true
    val openLabel = stringResource(SpiralStrings.screen_media_viewer_open)
    // A screen reader has Retry as the card's own action (iOS lane AY): the visible button is no stop of its own
    val retryLabel = stringResource(CommonStrings.action_retry)
    val retryAction = CustomAccessibilityAction(retryLabel) {
        onRetry()
        true
    }.takeIf { hasRetry && isRetryEnabled }
    val cardModifier = Modifier
        .size(size.width.dp, size.height.dp)
        .clip(LocalSpiralPostFit.current.shape)
        .background(ElementTheme.colors.bgSubtleSecondary)
        // The tap is ours, not the post's: it asks for a slot (W9 § 8.7). The long press stays the bubble's, which this click would eat
        .then(
            if (tapWords != null) {
                Modifier.combinedClickable(onClickLabel = openLabel, onLongClick = onLongClick, onClick = onTapToOpen)
            } else {
                Modifier
            }
        )
        .semantics(mergeDescendants = true) {
            contentDescription = label
            loadingWords?.let { stateDescription = it }
            retryAction?.let { customActions = listOf(it) }
        }
    val reportSize = Modifier.onSizeChanged { onContentLayoutChange(ContentAvoidingLayoutData(contentWidth = it.width, contentHeight = it.height)) }
    if (size.height < ROW_BELOW_HEIGHT_DP) {
        // A wide post has no height for a column: the icon at the start, the words beside it, a line each
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = cardModifier.padding(horizontal = 16.dp, vertical = 6.dp).then(reportSize),
        ) {
            Icon(imageVector = CompoundIcons.Extensions(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(
                    text = line,
                    style = ElementTheme.typography.fontBodyLgMedium,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                countdownWords?.let { PostCountdown(it) }
                Text(
                    text = subtitle,
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    // A reason is the card's news: two lines of it rather than a cut one
                    maxLines = if (reason != null) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            CardButton(update, hasRetry, isRetryEnabled, onRetry)
        }
    } else {
        // A reason must stay whole on the card at any text size, its button too: the line takes what is left, and the icon goes
        // first when even that is short. Text cut by the card's height would be clipped mid-line, not ellipsised.
        val density = LocalDensity.current
        val typography = ElementTheme.typography
        val measurer = rememberTextMeasurer()
        val budget = reason?.let {
            with(density) {
                val countdownDp = if (countdownWords != null) typography.fontBodySmMedium.lineHeight.toDp().value + GAP_DP else 0f
                // The reason takes the lines it needs at the column's width, no more: the post's line keeps the rest
                val columnWidth = (size.width - 2 * CARD_PADDING_DP).dp.roundToPx().coerceAtLeast(1)
                val reasonNeeds = measurer.measure(it, typography.fontBodySmRegular, constraints = Constraints(maxWidth = columnWidth)).lineCount
                FallbackLines.of(
                    heightDp = size.height.toFloat(),
                    lineDp = typography.fontBodyLgMedium.lineHeight.toDp().value,
                    reasonLineDp = typography.fontBodySmRegular.lineHeight.toDp().value,
                    fixedDp = (if (hasButton) MIN_TOUCH_DP else 0f) + countdownDp,
                    reasonNeeds = reasonNeeds,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(GAP_DP.dp, Alignment.CenterVertically),
            modifier = cardModifier.padding(CARD_PADDING_DP.dp).then(reportSize),
        ) {
            if (budget?.hasIcon != false) {
                Icon(imageVector = CompoundIcons.Extensions(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
            }
            Text(
                text = line,
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = budget?.lines ?: LINE_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
            )
            countdownWords?.let { PostCountdown(it) }
            Text(
                text = subtitle,
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                // A reason is centred under the line; the other subtitles keep their approved look
                textAlign = if (reason != null) TextAlign.Center else TextAlign.Unspecified,
                maxLines = budget?.reasonLines ?: Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            CardButton(update, hasRetry, isRetryEnabled, onRetry)
        }
    }
}

/**
 * How many lines the fallback card's column gives its line and its reason, from the card's height and the lines' heights at the
 * phone's text size (all in dp): the reason up to 3 lines first, no more than it needs, then the line up to 3, at least one each; the
 * icon only when both fit beside it.
 */
internal data class FallbackLines(val lines: Int, val reasonLines: Int, val hasIcon: Boolean) {
    companion object {
        private const val PADDING_DP = 16f
        private const val ICON_DP = 24f
        private const val MAX_LINES = 3

        /** [fixedDp]: the button and the countdown, with the countdown's gap; [reasonNeeds]: the reason's lines at the card's width. */
        fun of(heightDp: Float, lineDp: Float, reasonLineDp: Float, fixedDp: Float, reasonNeeds: Int = MAX_LINES): FallbackLines {
            // Gaps: line → reason, reason → button (counted whether or not there is one: a little air)
            val withoutIcon = heightDp - PADDING_DP - fixedDp - 2 * GAP_DP
            val withIcon = withoutIcon - ICON_DP - GAP_DP
            val hasIcon = withIcon >= lineDp + reasonLineDp
            val room = if (hasIcon) withIcon else withoutIcon
            val reasonLines = ((room - lineDp) / reasonLineDp).toInt().coerceIn(1, reasonNeeds.coerceIn(1, MAX_LINES))
            val lines = ((room - reasonLines * reasonLineDp) / lineDp).toInt().coerceIn(1, MAX_LINES)
            return FallbackLines(lines, reasonLines, hasIcon)
        }
    }
}

@Composable
private fun fallbackWords(fallback: SpiralPostFallback): String = stringResource(
    when (fallback) {
        SpiralPostFallback.NeedsNewerApp -> SpiralStrings.spiral_app_needs_update
        SpiralPostFallback.PhoneCannotPlay -> SpiralStrings.spiral_app_phone_cannot_play
        is SpiralPostFallback.NeedsWebViewUpdate -> SpiralStrings.spiral_app_needs_newer_webview
        SpiralPostFallback.SentInClear -> SpiralStrings.screen_post_not_opened_unencrypted
    }
)

@Composable
private fun failureWords(failure: SpiralPostFailure): String = stringResource(
    when (failure) {
        SpiralPostFailure.FailedToStart -> SpiralStrings.screen_post_failed_to_start
        SpiralPostFailure.Temporary -> SpiralStrings.screen_post_try_again_later
        SpiralPostFailure.FileGone -> SpiralStrings.screen_room_interactive_post_file_gone
    }
)

/** The card's one button: an old WebView's update, else a failed start's Retry; none otherwise. */
@Composable
private fun CardButton(update: String?, hasRetry: Boolean, isRetryEnabled: Boolean, onRetry: () -> Unit) {
    when {
        update != null -> UpdateWebViewButton(update)
        hasRetry -> RetryButton(isEnabled = isRetryEnabled, onClick = onRetry)
    }
}

/** Starts a failed post, or a draft's preview, again now (iOS lane AY); held while a try loads. */
@Composable
internal fun RetryButton(isEnabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        text = stringResource(CommonStrings.action_retry),
        onClick = onClick,
        enabled = isEnabled,
        size = ButtonSize.MediumLowPadding,
        // 48 dp to touch, though it looks 40 dp high (a wide card has little height); the card's action for a screen reader
        modifier = modifier
            .minimumInteractiveComponentSize()
            .semantics { hideFromAccessibility() },
    )
}

/** The WebView's own store page (W9 § 9): `market://`, else the web page when no store app takes it. */
@Composable
private fun UpdateWebViewButton(packageName: String) {
    val context = LocalContext.current
    // «Update» says what it updates to TalkBack, which reads the button apart from the card
    val label = stringResource(SpiralStrings.a11y_spiral_app_update_webview)
    TextButton(
        text = stringResource(SpiralStrings.spiral_app_update_webview),
        onClick = { context.openGooglePlay(packageName) },
        size = ButtonSize.MediumLowPadding,
        // 48 dp to touch, though it looks 40 dp high (a wide card has little height)
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .semantics { contentDescription = label },
    )
}

@Composable
private fun PostCountdown(words: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = CompoundIcons.Time(),
            contentDescription = null,
            tint = ElementTheme.colors.iconPrimary,
            modifier = Modifier.size(16.dp),
        )
        Text(text = words, style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textPrimary)
    }
}

/**
 * «in 3 hours», ticking (iOS `SpiralAppCardCountdown`): every second in its last minute, else every minute; none once the moment has come,
 * since a post whose moment has passed says nothing about a countdown. A new moment is a new countdown.
 */
@Composable
private fun rememberCountdownWords(moment: Long): String? {
    var now by remember(moment) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(moment) {
        while (now < moment) {
            val left = moment - now
            val step = if (left <= DateUtils.MINUTE_IN_MILLIS) DateUtils.SECOND_IN_MILLIS else DateUtils.MINUTE_IN_MILLIS
            delay(minOf(left, step - (now % step).coerceAtLeast(0)).coerceAtLeast(1).milliseconds)
            now = System.currentTimeMillis()
        }
    }
    if (now >= moment) return null
    val resolution = if (moment - now <= DateUtils.MINUTE_IN_MILLIS) DateUtils.SECOND_IN_MILLIS else DateUtils.MINUTE_IN_MILLIS
    return DateUtils.getRelativeTimeSpanString(moment, now, resolution).toString()
}

/**
 * That an agent is making a post (W3 § 12.4): a compact card with its words and a faint band crossing it every 1.6 s, drawn behind the
 * text without recomposing it, and none when the system's animations are off. Five minutes after it was sent it turns red.
 */
@Composable
internal fun SpiralGeneratingRow(event: TimelineItem.Event, content: SpiralGeneratingContent) {
    var hasFailed by remember(content.sinceMillis) { mutableStateOf(System.currentTimeMillis() - content.sinceMillis >= GIVE_UP.inWholeMilliseconds) }
    LaunchedEffect(content.sinceMillis) {
        val left = content.sinceMillis + GIVE_UP.inWholeMilliseconds - System.currentTimeMillis()
        if (left > 0) delay(left.milliseconds)
        hasFailed = true
    }
    SpiralCard(
        icon = if (hasFailed) CompoundIcons.Error() else CompoundIcons.Extensions(),
        iconDescription = null,
        title = if (hasFailed) stringResource(SpiralStrings.screen_room_interactive_generating_failed) else content.body,
        time = event.sentTime,
        isCritical = hasFailed,
        onClick = null,
        onClickLabel = null,
        modifier = if (hasFailed) Modifier else Modifier.generatingBand(),
    ) {
        SpiralCardText(
            text = stringResource(
                if (hasFailed) SpiralStrings.screen_room_interactive_generating_failed_hint else SpiralStrings.screen_room_interactive_generating_hint
            ),
            color = ElementTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun Modifier.generatingBand(): Modifier {
    val context = LocalContext.current
    val isAnimated = remember(context) { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }
    if (!isAnimated) return this
    val transition = rememberInfiniteTransition(label = "generating")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(BAND_PERIOD_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "band",
    )
    val band = ElementTheme.colors.textPrimary.copy(alpha = 0.06f)
    return drawBehind {
        val x = size.width * (progress * 2 - 0.5f)
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, band, Color.Transparent), startX = x - size.width / 4, endX = x + size.width / 4))
    }
}

private val GIVE_UP = 5.minutes
