/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomdetails.impl.spiral

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.ui.strings.CommonStrings

/** How many rows the members' first read draws while it waits (A16-2 § 4.2). */
const val MEMBER_PLACEHOLDER_ROWS = 8

/** A member row's shape (Element's `UserRow`: 16 × 12 padding, the list's avatar, a name and an id line), quiet; one «Loading…» for all. */
@Composable
fun MemberRowPlaceholders(modifier: Modifier = Modifier) {
    val loading = stringResource(CommonStrings.common_loading)
    Column(modifier = modifier.clearAndSetSemantics { contentDescription = loading }) {
        repeat(MEMBER_PLACEHOLDER_ROWS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaceholderAtom(width = AvatarSize.UserListItem.dp, height = AvatarSize.UserListItem.dp, modifier = Modifier.clip(CircleShape))
                Spacer(Modifier.width(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlaceholderAtom(width = 140.dp, height = 14.dp)
                    PlaceholderAtom(width = 200.dp, height = 12.dp)
                }
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun MemberRowPlaceholdersPreview() = ElementPreview {
    MemberRowPlaceholders()
}
