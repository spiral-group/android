/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.Spark
import io.element.android.libraries.designsystem.spiral.SparkImage
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

internal const val INVITE_CHAIN_CARD_TAG = "spiral_invite-chain_card"
internal const val INVITE_SEATS_CARD_TAG = "spiral_invite-seats_card"
internal const val INVITE_SEATS_GRID_TAG = "spiral_invite-seats_grid"
internal const val INVITE_CONNECTOR_TAG = "spiral_invite-connector"
internal const val INVITE_CHAIN_AVATAR_TAG = "spiral_invite-chain_avatar"
internal const val INVITE_OWN_PICTURE_TAG = "spiral_invite-own_picture"
internal const val INVITE_SEAT_DISC_TAG = "spiral_invite-seat_disc"
internal const val INVITE_SEAT_LABEL_TAG = "spiral_invite-seat_label"
internal const val INVITE_FOOTER_TAG = "spiral_invite-footer"
internal const val INVITE_OUTDATED_TAG = "spiral_invite-outdated"
internal const val INVITE_SPARK_TAG = "spiral_invite-spark"
internal const val INVITE_EVERYONE_TAG = "spiral_invite-everyone"

private val OWN_AVATAR = 48.dp
private val SMALL_AVATAR = 32.dp

/** The seats' grid never grows wider than this; on a wide screen it sits in the middle of its card. */
private val SEATS_MAX_WIDTH = 360.dp

/** A seat's disc: the avatar step nearest iOS's 48 pt (the six sizes, W10 § 1 rule 6). */
private val SEAT = AvatarSize.SelectedUser.dp
private val SEAT_GAP = 6.dp

private val CARD_PADDING = 18.dp

/** From here on the accessibility sizes: three seats a row, and no Spark. */
private const val LARGE_FONT_SCALE = 1.5f

/**
 * Invite to Spiral (W5 § 14, iOS `InvitePeopleScreen`): a card with the chain of who invited the person and the person with how
 * many came; a card with the link's seats; the footer; then the link with Copy and Share at the foot. While the link is read every
 * part holds its place at its final size; a failed read says so, offers Retry, and shows no link.
 *
 * An unlimited link (1.0.1, look B of `unlimited-invites-2026-12-26`): the seats' card has the newest faces, and under them the way to
 * everybody who came ([onEveryoneClick]), with how many they are.
 */
@Composable
fun SpiralInviteView(
    state: SpiralInviteState,
    onShare: (String) -> Unit,
    onOpenUser: (UserId) -> Unit,
    onEveryoneClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarMessage: io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage? = null,
) {
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = snackbarMessage)
    val shareMessage = state.shareUrl?.let { url ->
        state.shareAppClipUrl?.let { stringResource(SpiralStrings.screen_invite_people_share_message_with_clip, url, it) }
            ?: stringResource(SpiralStrings.screen_invite_people_share_message, url)
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(SpiralStrings.screen_invite_people_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = { Dock(state, shareMessage, onShare) },
    ) { padding ->
        ContentOverSpark(hasSpark = state.link?.isUnlimited == true, modifier = Modifier.padding(padding)) {
            // Concept C «Окремо» (board `spiral-invite-tree.pen`, operator 2026-12-13): the line joins only who invited the person and
            // the person; the seats are a card of their own, without a line. One line into a grid of five (three at the accessibility
            // sizes) could never meet a seat's middle.
            Column(
                modifier = Modifier
                    .testTag(INVITE_CHAIN_CARD_TAG)
                    .inviteCard(),
            ) {
                state.invitedBy?.let { inviter ->
                    InviterNode(inviter, onClick = { onOpenUser(inviter.userId) })
                    Connector()
                }
                OwnNode(state)
            }
            if (state.seats.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                // The card's padding is its parts' own, so that a press on the row fills it from edge to edge
                Column(
                    modifier = Modifier
                        .testTag(INVITE_SEATS_CARD_TAG)
                        .inviteCard(padding = 0.dp)
                        .clip(RoundedCornerShape(SpiralRadius.listCard)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SeatsGrid(
                        seats = state.seats,
                        shareMessage = shareMessage,
                        onShare = onShare,
                        onOpenUser = onOpenUser,
                        modifier = Modifier
                            .padding(CARD_PADDING)
                            .widthIn(max = SEATS_MAX_WIDTH)
                            .fillMaxWidth()
                            .testTag(INVITE_SEATS_GRID_TAG),
                    )
                    val onRetry = { state.eventSink(SpiralInviteEvent.Retry) }
                    state.count?.let { EveryoneRow(count = it, onClick = onEveryoneClick, onRetry = onRetry) }
                    state.outdated?.let {
                        CardDivider()
                        RetryLine(isReading = it == Outdated.Reading, onRetry = onRetry, modifier = Modifier.testTag(INVITE_OUTDATED_TAG).cardRow())
                    }
                }
            }
            // Under the seats, or under the chain when there are none (the link's read failed)
            Footer(state)
        }
    }
    if (state.showsFailure) {
        ConfirmationDialog(
            content = stringResource(CommonStrings.error_unknown),
            submitText = stringResource(CommonStrings.action_retry),
            cancelText = stringResource(CommonStrings.action_cancel),
            onSubmitClick = { state.eventSink(SpiralInviteEvent.Retry) },
            onDismiss = { state.eventSink(SpiralInviteEvent.DismissFailure) },
        )
    }
}

/**
 * The screen's content, scrolled when it is taller than the room it has. An unlimited link's Spark stands at the foot of what room the
 * content leaves, over the link, and isn't there when that is too little: it takes no place, so nothing moves for it.
 */
@Composable
private fun ContentOverSpark(hasSpark: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Layout(
        contents = listOf(
            {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .spiralReadableWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    content = content,
                )
            },
            {
                if (hasSpark && LocalDensity.current.fontScale < LARGE_FONT_SCALE) {
                    // With the dock's own padding, as far over the link as in the dock
                    InvitingSpark(Modifier.spiralReadableWidth().padding(start = 16.dp, end = 16.dp, bottom = 2.dp))
                }
            },
        ),
        modifier = modifier,
    ) { (contents, sparks), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val scrolled = contents.single().measure(loose)
        val spark = sparks.firstOrNull()?.measure(loose)
        layout(constraints.maxWidth, constraints.maxHeight) {
            scrolled.placeRelative(0, 0)
            if (spark != null && scrolled.height + spark.height <= constraints.maxHeight) spark.placeRelative(0, constraints.maxHeight - spark.height)
        }
    }
}

@Composable
private fun InvitingSpark(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        SparkImage(spark = Spark.Invite, modifier = Modifier.size(84.dp).testTag(INVITE_SPARK_TAG))
    }
}

@Composable
private fun Modifier.inviteCard(padding: Dp = CARD_PADDING): Modifier = this
    .fillMaxWidth()
    .background(ElementTheme.colors.bgCanvasDefault, RoundedCornerShape(SpiralRadius.listCard))
    .border(1.dp, ElementTheme.colors.borderInteractiveSecondary.copy(alpha = 0.3f), RoundedCornerShape(SpiralRadius.listCard))
    .padding(padding)

/** The way to everybody who came by an unlimited link, once somebody did; a list that couldn't be read says so in its place. */
@Composable
private fun EveryoneRow(count: InvitedCount, onClick: () -> Unit, onRetry: () -> Unit) {
    val hasRow = when (count) {
        is InvitedCount.Reading -> count.hasPeople
        is InvitedCount.Known -> count.total > 0
        InvitedCount.Failed -> true
    }
    if (hasRow) {
        CardDivider()
        if (count is InvitedCount.Failed) {
            RetryLine(isReading = false, onRetry = onRetry, modifier = Modifier.testTag(INVITE_EVERYONE_TAG).cardRow())
        } else {
            EveryoneRowContent(count, onClick)
        }
    }
}

@Composable
private fun CardDivider() = HorizontalDivider(modifier = Modifier.padding(horizontal = CARD_PADDING))

private fun Modifier.cardRow() = heightIn(min = 56.dp).padding(start = CARD_PADDING, end = CARD_PADDING, top = 8.dp, bottom = 8.dp)

@Composable
private fun EveryoneRowContent(count: InvitedCount, onClick: () -> Unit) {
    val row = Modifier
        .testTag(INVITE_EVERYONE_TAG)
        .fillMaxWidth()
    Row(
        modifier = when (count) {
            is InvitedCount.Known -> row.clickable(role = Role.Button, onClick = onClick)
            is InvitedCount.Reading -> stringResource(CommonStrings.common_loading).let { loading -> row.clearAndSetSemantics { contentDescription = loading } }
            InvitedCount.Failed -> row
        }.cardRow(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(SpiralStrings.screen_invite_people_everyone),
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (count is InvitedCount.Known) {
            Text(
                // As the words under «You» write it
                text = String.format(LocalConfiguration.current.locales[0], "%d", count.total),
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textSecondary,
            )
        } else {
            PlaceholderAtom(width = 32.dp, height = 16.dp)
        }
        Icon(imageVector = CompoundIcons.ChevronRight(), contentDescription = null, tint = ElementTheme.colors.iconTertiary)
    }
}

@Composable
private fun Footer(state: SpiralInviteState) {
    val link = state.link
    val text = when {
        link != null && link.isExhausted -> stringResource(SpiralStrings.screen_invite_people_exhausted, link.maxUses)
        link != null && link.isUnlimited -> stringResource(SpiralStrings.screen_invite_people_unlimited_footer)
        link != null -> stringResource(SpiralStrings.screen_invite_people_chain_footer, link.maxUses)
        state.isLoading -> stringResource(SpiralStrings.screen_invite_people_chain_footer, InviteSeats.WHILE_LOADING)
        // The link's read failed: said here, above Retry
        else -> stringResource(CommonStrings.error_unknown)
    }
    val isWaiting = state.isLoading && link == null
    Text(
        text = text,
        style = ElementTheme.typography.fontBodySmRegular,
        // The words hold the place only: ten people aren't true of an unlimited link
        color = if (isWaiting) Color.Transparent else ElementTheme.colors.textSecondary,
        modifier = Modifier
            .testTag(INVITE_FOOTER_TAG)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .then(if (isWaiting) Modifier.loadingSlot() else Modifier),
    )
}

/** What waits keeps its size, unseen, and is read as loading. */
@Composable
private fun Modifier.loadingSlot(): Modifier {
    val loading = stringResource(CommonStrings.common_loading)
    return this
        .clearAndSetSemantics { contentDescription = loading }
        .background(ElementTheme.colors.placeholderBackground, RoundedCornerShape(SpiralRadius.thumbnail))
}

@Composable
private fun Connector() {
    Box(
        modifier = Modifier
            .padding(start = OWN_AVATAR / 2 - 1.dp)
            .width(2.dp)
            .height(20.dp)
            .background(ElementTheme.colors.borderDisabled)
            .semantics { invisibleToUser() }
            .testTag(INVITE_CONNECTOR_TAG),
    )
}

@Composable
private fun InviterNode(user: MatrixUser, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(TestTags.spiralInviteInvitedBy),
        // The avatar sits at the row's bottom, so the line under it touches it whenever the text is taller (1.0.4, as iOS); the text
        // keeps its middle on the avatar when it's shorter
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(modifier = Modifier.padding(start = (OWN_AVATAR - SMALL_AVATAR) / 2).testTag(INVITE_CHAIN_AVATAR_TAG)) {
            Avatar(avatarData = user.getAvatarData(AvatarSize.UserListItem), avatarType = AvatarType.User)
        }
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InviterText(user, Modifier.weight(1f).heightIn(min = SMALL_AVATAR))
            Icon(imageVector = CompoundIcons.ChevronRight(), contentDescription = null, tint = ElementTheme.colors.iconTertiary)
        }
    }
}

@Composable
private fun InviterText(user: MatrixUser, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.Center) {
        Text(
            text = user.displayName ?: localpart(user.userId),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = ElementTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(SpiralStrings.screen_invite_people_invited_you),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun OwnNode(state: SpiralInviteState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        // The avatar sits at the row's top, under the line (1.0.4, as iOS); the text keeps its middle on it when it's shorter
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .testTag(INVITE_CHAIN_AVATAR_TAG)
                .size(OWN_AVATAR)
                .border(3.dp, ElementTheme.colors.iconAccentPrimary, CircleShape)
                .padding(3.dp),
            // The avatar fills the ring, in its middle, as iOS draws it
            contentAlignment = Alignment.Center,
        ) {
            Avatar(
                avatarData = state.me.getAvatarData(AvatarSize.UserListItem),
                avatarType = AvatarType.User,
                modifier = Modifier.testTag(INVITE_OWN_PICTURE_TAG),
                forcedAvatarSize = OWN_AVATAR - 6.dp,
            )
        }
        Column(modifier = Modifier.heightIn(min = OWN_AVATAR), verticalArrangement = Arrangement.Center) {
            Text(
                text = stringResource(SpiralStrings.screen_invite_people_you),
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
            )
            val link = state.link
            when {
                state.count != null -> InvitedTotal(state.count)
                link != null -> Text(
                    text = stringResource(SpiralStrings.screen_invite_people_invited_count, link.used, link.maxUses),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.testTag(TestTags.spiralInviteSeats),
                )
                state.isLoading -> Text(
                    text = stringResource(SpiralStrings.screen_invite_people_invited_count, 0, InviteSeats.WHILE_LOADING),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.placeholderBackground,
                    modifier = Modifier.loadingSlot(),
                )
                else -> Unit
            }
        }
    }
}

/** How many came by an unlimited link, under «You». A list that couldn't be read says it in its own place, and nothing is claimed here. */
@Composable
private fun InvitedTotal(count: InvitedCount) {
    when (count) {
        is InvitedCount.Known -> Text(
            text = if (count.total == 0) {
                stringResource(SpiralStrings.screen_invite_people_nobody_yet)
            } else {
                pluralStringResource(SpiralPlurals.screen_invite_people_invited_total, count.total, count.total)
            },
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.testTag(TestTags.spiralInviteSeats),
        )
        is InvitedCount.Reading -> Text(
            text = stringResource(SpiralStrings.screen_invite_people_nobody_yet),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.placeholderBackground,
            modifier = Modifier.loadingSlot(),
        )
        InvitedCount.Failed -> Unit
    }
}

/**
 * The seats in columns of equal width: five, three at the accessibility sizes, fewer only when a narrow screen can't hold that many
 * discs (four at 320 dp). A short last row keeps to the columns, so every seat stands under the one above it.
 */
@Composable
private fun SeatsGrid(
    seats: ImmutableList<InviteSeat>,
    shareMessage: String?,
    onShare: (String) -> Unit,
    onOpenUser: (UserId) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val wanted = if (LocalDensity.current.fontScale >= LARGE_FONT_SCALE) 3 else 5
        val fits = ((maxWidth + SEAT_GAP) / (SEAT + SEAT_GAP)).toInt().coerceAtLeast(1)
        val columns = minOf(wanted, fits)
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            seats.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(SEAT_GAP)) {
                    row.forEach { seat -> SeatView(seat, shareMessage, onShare, onOpenUser, Modifier.weight(1f)) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun SeatView(seat: InviteSeat, shareMessage: String?, onShare: (String) -> Unit, onOpenUser: (UserId) -> Unit, modifier: Modifier = Modifier) {
    when (seat) {
        is InviteSeat.Joined -> SeatCell(
            name = seat.user.displayName?.substringBefore(' ') ?: localpart(seat.user.userId),
            modifier = modifier.clickable { onOpenUser(seat.user.userId) },
        ) {
            Avatar(avatarData = seat.user.getAvatarData(AvatarSize.SelectedUser), avatarType = AvatarType.User)
        }
        is InviteSeat.Loading -> {
            val loading = stringResource(CommonStrings.common_loading)
            SeatCell(name = "000000", modifier = modifier.clearAndSetSemantics { contentDescription = loading }, isPlaceholder = true) {
                Box(Modifier.size(SEAT).background(ElementTheme.colors.bgSubtleSecondary, CircleShape))
            }
        }
        is InviteSeat.Taken -> SeatCell(
            name = stringResource(SpiralStrings.screen_invite_people_seat_taken),
            nameColor = ElementTheme.colors.textSecondary,
            modifier = modifier.semantics(mergeDescendants = true) {},
        ) {
            Box(Modifier.size(SEAT).background(ElementTheme.colors.bgSubtleSecondary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(CompoundIcons.User(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(20.dp))
            }
        }
        InviteSeat.Invite -> SeatCell(
            name = stringResource(SpiralStrings.screen_invite_people_seat_invite),
            nameColor = ElementTheme.colors.textActionAccent,
            isBold = true,
            modifier = modifier.clickable(enabled = shareMessage != null) { shareMessage?.let(onShare) },
        ) {
            Box(Modifier.size(SEAT).background(ElementTheme.colors.bgBadgeAccent, CircleShape), contentAlignment = Alignment.Center) {
                Icon(CompoundIcons.Plus(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
            }
        }
        is InviteSeat.Free -> SeatCell(
            name = null,
            // One way to invite is enough for a screen reader: the first free seat
            modifier = modifier
                .clearAndSetSemantics {}
                .clickable(enabled = shareMessage != null) { shareMessage?.let(onShare) },
        ) {
            Box(Modifier.size(SEAT).border(1.5.dp, ElementTheme.colors.borderDisabled, CircleShape), contentAlignment = Alignment.Center) {
                Icon(CompoundIcons.Plus(), contentDescription = null, tint = ElementTheme.colors.iconTertiary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun SeatCell(
    name: String?,
    modifier: Modifier = Modifier,
    nameColor: androidx.compose.ui.graphics.Color = ElementTheme.colors.textPrimary,
    isBold: Boolean = false,
    isPlaceholder: Boolean = false,
    disc: @Composable () -> Unit,
) {
    Column(modifier = modifier.heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.testTag(INVITE_SEAT_DISC_TAG)) { disc() }
        Spacer(Modifier.height(6.dp))
        val label = if (isBold) Modifier.intoSeatGaps() else Modifier
        Box(contentAlignment = Alignment.Center, modifier = label.testTag(INVITE_SEAT_LABEL_TAG)) {
            Text(
                text = name ?: " ",
                style = if (isBold) ElementTheme.typography.fontBodyXsMedium else ElementTheme.typography.fontBodyXsRegular,
                color = if (isPlaceholder) androidx.compose.ui.graphics.Color.Transparent else nameColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isPlaceholder) PlaceholderAtom(width = 32.dp, height = 8.dp)
        }
    }
}

/** The way to invite must be read whole («Запросити»): it may be wider than its seat by the gaps on both sides, where no name comes. */
private fun Modifier.intoSeatGaps() = layout { measurable, constraints ->
    val label = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + 2 * SEAT_GAP.roundToPx()))
    val width = label.width.coerceAtMost(constraints.maxWidth)
    layout(width, label.height) { label.place((width - label.width) / 2, 0) }
}

/** Spark with an invitation, the link with Copy, and Share; Retry alone after a failed read. */
@Composable
private fun Dock(state: SpiralInviteState, shareMessage: String?, onShare: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ElementTheme.colors.bgCanvasDefault)
            .navigationBarsPadding()
            .spiralReadableWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val link = state.link
        if (link == null && !state.isLoading) {
            Button(
                text = stringResource(CommonStrings.action_retry),
                onClick = { state.eventSink(SpiralInviteEvent.Retry) },
                modifier = Modifier.fillMaxWidth(),
            )
            return@Column
        }
        // Over an unlimited link it stands in the content's room (ContentOverSpark)
        val hasFreeSeat = link != null && !link.isUnlimited && !link.isExhausted
        if (hasFreeSeat && LocalDensity.current.fontScale < LARGE_FONT_SCALE) InvitingSpark()
        LinkCapsule(state)
        when {
            link != null && link.isExhausted -> Button(
                text = stringResource(SpiralStrings.screen_invite_people_all_used),
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth(),
            )
            else -> Button(
                text = stringResource(CommonStrings.action_share_link),
                onClick = { shareMessage?.let(onShare) },
                enabled = shareMessage != null,
                leadingIcon = IconSource.Vector(CompoundIcons.ShareAndroid()),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TestTags.spiralInviteShare),
            )
        }
    }
}

@Composable
private fun LinkCapsule(state: SpiralInviteState) {
    val link = state.link
    val isUsable = link != null && !link.isExhausted
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(ElementTheme.colors.bgSubtleSecondary, CircleShape)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(CompoundIcons.Link(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(20.dp))
        if (link != null) {
            Text(
                text = link.url.removePrefix("https://"),
                style = ElementTheme.typography.fontBodyMdRegular.copy(fontFamily = FontFamily.Monospace),
                color = if (isUsable) ElementTheme.colors.textPrimary else ElementTheme.colors.textDisabled,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = link.url }
                    .testTag(TestTags.spiralInviteLink),
            )
        } else {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                PlaceholderAtom(width = 200.dp, height = 16.dp, modifier = Modifier.loadingSlot())
            }
        }
        IconButton(
            onClick = { state.eventSink(SpiralInviteEvent.CopyLink) },
            enabled = isUsable,
            modifier = Modifier.testTag(TestTags.spiralInviteCopy),
        ) {
            Icon(
                imageVector = CompoundIcons.Copy(),
                contentDescription = stringResource(CommonStrings.action_copy_link),
                tint = if (isUsable) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconDisabled,
            )
        }
    }
}

internal fun localpart(userId: UserId) = userId.value.removePrefix("@").substringBefore(':')

internal class SpiralInviteStatePreviewParam : PreviewParameterProvider<SpiralInviteState> {
    override val values: Sequence<SpiralInviteState>
        get() = sequenceOf(
            aSpiralInviteState(),
            aSpiralInviteState(link = null, isLoading = true, invitedBy = null),
            aSpiralInviteState(link = InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = 10, maxUses = 10)),
            aSpiralInviteState(link = null, isLoading = false, isFailed = true),
            aSpiralInviteState(link = InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = 0, maxUses = 10), joined = emptyList(), invitedBy = null),
            // Long names: the inviter's line ends in an ellipsis, a seat's first name too, each under its circle
            aSpiralInviteState(
                joined = listOf(
                    MatrixUser(UserId("@bartholomew:spiral.md"), "Bartholomew-Maximilian Castellanos"),
                    MatrixUser(UserId("@ines:spiral.md"), "Ines Varga"),
                ),
                invitedBy = MatrixUser(UserId("@valentina:spiral.md"), "Valentina Alexandrova-Whitfield de la Fuente"),
            ),
        )
}

internal fun aSpiralInviteState(
    link: InviteLink? = InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = 3, maxUses = 10),
    joined: List<MatrixUser> = listOf(MatrixUser(UserId("@amara:spiral.md"), "Amara Okafor"), MatrixUser(UserId("@tomas:spiral.md"), "Tomas Reyes")),
    invitedBy: MatrixUser? = MatrixUser(UserId("@helena:spiral.md"), "Helena Ortiz"),
    isLoading: Boolean = false,
    isFailed: Boolean = false,
    eventSink: (SpiralInviteEvent) -> Unit = {},
) = SpiralInviteState(
    me = MatrixUser(UserId("@noor:spiral.md"), "Noor Haddad"),
    invitedBy = invitedBy,
    link = link,
    isLoading = isLoading,
    isFailed = isFailed,
    showsFailure = false,
    count = null,
    outdated = null,
    seats = InviteSeats.seats(link, joined, isLoading, isJoinedLoading = false).toImmutableList(),
    shareUrl = link?.takeUnless { it.isExhausted }?.url,
    shareAppClipUrl = link?.takeUnless { it.isExhausted }?.appClipUrl,
    eventSink = eventSink,
)

/** What an account with an unlimited link sees; the pictures' names say which state each is. */
internal enum class UnlimitedInviteCase { Reading, NobodyYet, One, Four, Many, JoinedFailed, Outdated }

internal class UnlimitedInviteCasePreviewParam : PreviewParameterProvider<UnlimitedInviteCase> {
    override val values = UnlimitedInviteCase.entries.asSequence()
}

private val somePeople = (
    "Sofia Moroz,Denys Kravchuk,Yulia Savchuk,Artem Boiko,Iryna Bondar,Maksym Hnatiuk,Oleh Lysenko,Nastia Tkach,Roman Shevchuk," +
        "Vira Koval"
    ).split(',').mapIndexed { index, name -> MatrixUser(UserId("@person$index:spiral.md"), name) }

/** `total`: `null` while who came is read, or when that [isJoinedFailed]. */
internal fun anUnlimitedInviteState(
    total: Int?,
    used: Int = total ?: 0,
    isJoinedFailed: Boolean = false,
    outdated: Outdated? = null,
    eventSink: (SpiralInviteEvent) -> Unit = {},
) = aSpiralInviteState(
    // The seats the server puts there for the apps from before: nothing of the screen may say them
    link = InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = used, maxUses = used, isUnlimited = true),
    eventSink = eventSink,
).copy(
    outdated = outdated,
    count = when {
        total != null -> InvitedCount.Known(total)
        isJoinedFailed -> InvitedCount.Failed
        else -> InvitedCount.Reading(hasPeople = used > 0)
    },
    seats = InviteSeats.unlimited(used = if (isJoinedFailed) 0 else used, newest = total?.let { somePeople.take(it) }).toImmutableList(),
)

internal fun UnlimitedInviteCase.toState() = when (this) {
    UnlimitedInviteCase.Reading -> anUnlimitedInviteState(total = null, used = 131)
    UnlimitedInviteCase.NobodyYet -> anUnlimitedInviteState(total = 0)
    UnlimitedInviteCase.One -> anUnlimitedInviteState(total = 1)
    UnlimitedInviteCase.Four -> anUnlimitedInviteState(total = 4)
    UnlimitedInviteCase.Many -> anUnlimitedInviteState(total = 128, used = 131)
    UnlimitedInviteCase.JoinedFailed -> anUnlimitedInviteState(total = null, used = 131, isJoinedFailed = true)
    UnlimitedInviteCase.Outdated -> anUnlimitedInviteState(total = 128, used = 131, outdated = Outdated.Failed)
}

@PreviewsDayNight
@Composable
internal fun SpiralInviteViewPreview(@PreviewParameter(SpiralInviteStatePreviewParam::class) state: SpiralInviteState) = ElementPreview {
    SpiralInviteView(state = state, onShare = {}, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {})
}

@PreviewsDayNight
@Composable
internal fun SpiralInviteUnlimitedPreview(@PreviewParameter(UnlimitedInviteCasePreviewParam::class) case: UnlimitedInviteCase) = ElementPreview {
    SpiralInviteView(state = case.toState(), onShare = {}, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {})
}

/** The whole screen, as tall as most phones: the way to everybody is in sight without a scroll. */
@Preview(heightDp = 915)
@Composable
internal fun SpiralInviteUnlimitedTallPreview() = ElementPreview {
    SpiralInviteView(state = UnlimitedInviteCase.Many.toState(), onShare = {}, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {})
}

@Preview(heightDp = 915)
@Composable
internal fun SpiralInviteUnlimitedTallDarkPreview() = ElementPreview(theme = Theme.Dark) {
    SpiralInviteView(state = UnlimitedInviteCase.Many.toState(), onShare = {}, onOpenUser = {}, onEveryoneClick = {}, onBackClick = {})
}
