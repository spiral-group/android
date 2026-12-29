/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.callstab.api.CallsContactLook
import io.element.android.features.callstab.api.CallsContactRow
import io.element.android.features.callstab.api.CallsContactRowLayout
import io.element.android.features.contactstab.impl.people.ContactPerson
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag

private val barHeight = 10.dp
internal const val LARGEST_FONT_SCALE = 2f

/** What a row's person can be asked for. */
@Stable
internal class ContactRowActions(
    val onSeen: (ContactPerson) -> Unit,
    val onOpen: (ContactPerson) -> Unit,
    val onCall: (person: ContactPerson, isAudio: Boolean) -> Unit,
    /** Chosen by its name by a screen reader. */
    val onNamedCall: (person: ContactPerson, isAudio: Boolean) -> Unit,
)

/** A person, their picture asked for while they are in sight. */
@Composable
internal fun ContactRowView(
    person: ContactPerson,
    actions: ContactRowActions,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
) {
    // A picture that isn't known is asked for only in sight; the letter keeps its place
    if (person.avatar.url == null) LaunchedEffect(person.userId) { actions.onSeen(person) }
    CallsContactRow(
        look = CallsContactLook(
            name = person.name ?: person.handle,
            isNameHandle = person.name == null,
            subtitle = when (person.kind) {
                ContactPerson.Kind.Assistant -> stringResource(SpiralStrings.screen_profile_agent_kind_assistant)
                ContactPerson.Kind.Agent -> stringResource(SpiralStrings.screen_profile_agent_kind_agent)
                ContactPerson.Kind.Person -> person.handle.takeIf { person.name != null }
            },
            isSubtitleHandle = person.kind == ContactPerson.Kind.Person,
            avatar = person.avatar,
        ),
        onOpen = { actions.onOpen(person) },
        onCall = { isAudio -> actions.onCall(person, isAudio) },
        onNamedCall = { isAudio -> actions.onNamedCall(person, isAudio) },
        modifier = modifier,
        isEnabled = isEnabled,
    )
}

/** A row on its way, with a row's height whatever the font. */
@Composable
internal fun ContactRowPlaceholder(modifier: Modifier = Modifier) {
    val color = ElementTheme.colors.placeholderBackground
    CallsContactRowLayout(
        modifier = modifier.testTag(TestTags.spiralContactsPlaceholder),
        avatar = { Box(modifier = Modifier.size(AvatarSize.RoomListItem.dp).background(color, CircleShape)) },
        end = { repeat(2) { Box(modifier = Modifier.padding(12.dp).size(24.dp).background(color, CircleShape)) } },
    ) {
        PlaceholderBar(style = ElementTheme.typography.fontBodyLgMedium, width = 128.dp)
        PlaceholderBar(style = ElementTheme.typography.fontBodyMdRegular, width = 88.dp)
    }
}

/** The line of [style], with a bar over its middle. */
@Composable
internal fun PlaceholderBar(style: TextStyle, width: Dp, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        Text(text = "", style = style)
        Box(
            modifier = Modifier
                .size(width, barHeight)
                .clip(RoundedCornerShape(barHeight / 2))
                .background(ElementTheme.colors.placeholderBackground),
        )
    }
}
