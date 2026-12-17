/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.spiral.content.SpiralWords
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralToolRowContent
import io.element.android.libraries.designsystem.theme.components.Text

/** What an agent's tools event changed (W3 § 11), centred and small, as the room's other state rows: one line per change. */
@Composable
internal fun SpiralToolRowView(content: SpiralToolRowContent, modifier: Modifier = Modifier) {
    val resources = LocalContext.current.resources
    val text = remember(content, resources) { SpiralWords(resources).plainText(content) }
    Text(
        modifier = modifier,
        color = ElementTheme.colors.textSecondary,
        style = ElementTheme.typography.fontBodyMdRegular,
        text = text,
        textAlign = TextAlign.Center,
    )
}

/** A fold of only tools state rows reads "Tools changed n times"; mixed with others, upstream's title. */
internal fun TimelineItem.GroupedEvents.isToolChangesGroup(): Boolean =
    events.isNotEmpty() && events.all { (it.content as? SpiralToolRowContent)?.isState == true }
