/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** What comes before the people of the phone book: one's own number, Spiral's words before the system's window, or the way to Settings. */
@Composable
internal fun ContactsCardView(card: ContactsCard, onClick: () -> Unit, modifier: Modifier = Modifier) {
    when (card) {
        ContactsCard.AddNumber -> SignRow(
            icon = CompoundIcons.VoiceCall(),
            title = stringResource(SpiralStrings.screen_contacts_add_number_title),
            texts = persistentListOf(stringResource(SpiralStrings.screen_contacts_add_number_message)),
            action = stringResource(SpiralStrings.screen_phone_number_add),
            onClick = onClick,
            isPrimary = true,
            modifier = modifier,
        )
        ContactsCard.FindPeople -> FindPeopleRow(onClick, modifier)
        ContactsCard.NoAccess -> SignRow(
            icon = contactBook,
            title = stringResource(SpiralStrings.screen_contacts_denied_title),
            texts = persistentListOf(stringResource(SpiralStrings.screen_contacts_denied_message)),
            action = stringResource(SpiralStrings.screen_native_call_camera_denied_settings),
            onClick = onClick,
            isPrimary = false,
            modifier = modifier,
        )
    }
}

/**
 * What the contacts are asked for, what of them is sent and what Spiral adds to the phone's Contacts, before the system asks (operator,
 * 2026-12-28); whoever wants to know more of what is sent has it behind the (i), in the app (operator, 2026-12-24).
 */
@Composable
private fun FindPeopleRow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    var isInfoOpen by rememberSaveable { mutableStateOf(false) }
    SignRow(
        icon = contactBook,
        title = stringResource(SpiralStrings.screen_contacts_find_title),
        texts = persistentListOf(
            stringResource(SpiralStrings.screen_contacts_find_message),
            stringResource(SpiralStrings.screen_contacts_find_buttons_android),
        ),
        action = stringResource(CommonStrings.action_continue),
        onClick = onClick,
        isPrimary = true,
        modifier = modifier,
        onInfoClick = { isInfoOpen = true },
    )
    if (isInfoOpen) FindPeopleInfoSheet(onDismiss = { isInfoOpen = false })
}

/** What is sent and not kept. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FindPeopleInfoSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, scrollable = true) {
        Column(
            modifier = Modifier.padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                modifier = Modifier.semantics { heading() },
                text = stringResource(SpiralStrings.screen_contacts_find_title),
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
            )
            Text(
                text = stringResource(SpiralStrings.screen_contacts_find_privacy),
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textPrimary,
            )
        }
    }
}

@Composable
internal fun NobodyFoundRow(onInvite: () -> Unit, modifier: Modifier = Modifier) = SignRow(
    icon = CompoundIcons.UserAdd(),
    title = stringResource(SpiralStrings.screen_contacts_nobody_found_title),
    texts = persistentListOf(stringResource(SpiralStrings.screen_contacts_nobody_found_message)),
    action = stringResource(SpiralStrings.screen_invite_people_title),
    onClick = onInvite,
    isPrimary = false,
    modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
)

/** Said quietly over the list after a day's limit, and no error. */
@Composable
internal fun LimitReachedLine(modifier: Modifier = Modifier) {
    Text(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        text = stringResource(SpiralStrings.screen_contacts_limit_reached),
        style = ElementTheme.typography.fontBodySmRegular,
        color = ElementTheme.colors.textSecondary,
    )
}

/** A round that failed, whatever the reason. */
@Composable
internal fun FailedRow(onRetry: () -> Unit, modifier: Modifier = Modifier) = SignRow(
    icon = contactBook,
    title = stringResource(SpiralStrings.screen_contacts_check_failed_title),
    texts = persistentListOf(stringResource(SpiralStrings.screen_contacts_check_failed_message)),
    action = stringResource(CommonStrings.action_retry),
    onClick = onRetry,
    isPrimary = false,
    modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
)

private val contactBook: ImageVector
    @Composable
    get() = ImageVector.vectorResource(R.drawable.ic_contact_book)

/**
 * What a list has to say in place of people: a round sign where their faces stand, words beside it, and what to do about it. One row, with
 * no box around it.
 *
 * @param icon in the sign.
 * @param title what it is about.
 * @param texts what it means, a paragraph each.
 * @param action the words of its button or link.
 * @param onClick told at a tap on them.
 * @param isPrimary for what Contacts can't do without; else the action is a link.
 * @param modifier the modifier of the row.
 * @param onInfoClick an (i) beside the title, for more about it; null for none.
 */
@Composable
private fun SignRow(
    icon: ImageVector,
    title: String,
    texts: ImmutableList<String>,
    action: String,
    onClick: () -> Unit,
    isPrimary: Boolean,
    modifier: Modifier = Modifier,
    onInfoClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            // A link's own height is space enough under it
            .padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = if (isPrimary) 10.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // At the largest fonts it gives its place to the words, as a face does in its row
        if (LocalDensity.current.fontScale < LARGEST_FONT_SCALE) {
            Box(
                modifier = Modifier
                    .size(AvatarSize.RoomListItem.dp)
                    .background(ElementTheme.colors.bgBadgeAccent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row {
                Text(
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                    text = title,
                    style = ElementTheme.typography.fontBodyLgMedium,
                    color = ElementTheme.colors.textPrimary,
                )
                if (onInfoClick != null) InfoButton(onInfoClick)
            }
            Column(modifier = Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                texts.forEach { text ->
                    Text(text = text, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary)
                }
            }
            if (isPrimary) {
                PillButton(text = action, onClick = onClick, modifier = Modifier.padding(top = 12.dp).widthIn(max = 424.dp).fillMaxWidth())
            } else {
                LinkButton(text = action, onClick = onClick)
            }
        }
    }
}

/** In the middle of the title's first line, as far from the edge as a call's; a finger's 48 dp lie around it and move nothing. */
@Composable
private fun InfoButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(start = 12.dp)
            .size(width = 24.dp, height = ElementTheme.typography.fontBodyLgMedium.lineHeight.toDp()),
        contentAlignment = Alignment.Center,
    ) {
        IconButton(onClick = onClick, modifier = Modifier.offset(x = 2.dp).requiredSize(48.dp)) {
            Icon(
                imageVector = CompoundIcons.Info(),
                contentDescription = stringResource(CommonStrings.action_learn_more),
                tint = ElementTheme.colors.iconSecondary,
            )
        }
    }
}

/** Under the words it belongs to and in line with them, with a finger's height; it wraps. */
@Composable
private fun LinkButton(text: String, onClick: () -> Unit) {
    Text(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .wrapContentHeight(Alignment.CenterVertically),
        text = text,
        style = ElementTheme.typography.fontBodyMdMedium,
        color = ElementTheme.colors.textActionAccent,
    )
}

/** «No contacts yet»; one's assistants may follow it. */
@Composable
internal fun ContactsEmptyView(reason: ContactsEmpty, onInvite: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            modifier = Modifier.size(48.dp),
            imageVector = CompoundIcons.Group(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
        )
        Spacer(modifier = Modifier.height(16.dp))
        if (reason == ContactsEmpty.Nobody) {
            Text(
                modifier = Modifier.semantics { heading() },
                text = stringResource(SpiralStrings.screen_contacts_empty_title),
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        Text(
            text = stringResource(SpiralStrings.screen_contacts_empty_message),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(24.dp))
        PillButton(text = stringResource(SpiralStrings.screen_invite_people_title), onClick = onInvite)
    }
}

/** Element's button has one line, and would cut its words at 200 % text. */
@Composable
private fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        modifier = modifier
            .widthIn(min = 120.dp)
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(ElementTheme.colors.bgActionPrimaryRest)
            .clickable(role = Role.Button, onClick = onClick)
            .wrapContentHeight(Alignment.CenterVertically)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        text = text,
        style = ElementTheme.typography.fontBodyLgMedium,
        color = ElementTheme.colors.textOnSolidPrimary,
        textAlign = TextAlign.Center,
    )
}
