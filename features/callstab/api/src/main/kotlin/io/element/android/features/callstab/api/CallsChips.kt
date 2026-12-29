/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.api

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings

/** What a chip adds above and below itself for a finger, to 48 dp. */
private val touchReach = 6.dp

/** What the Calls tab shows. */
enum class CallsChip(internal val label: Int) {
    All(SpiralStrings.screen_calls_filter_all),
    Missed(SpiralStrings.screen_calls_filter_missed),
    Contacts(SpiralStrings.screen_contacts_title),
}

/**
 * The chips under the tab's title: one choice, and to a screen reader one of three. They scroll where they don't fit, and the chosen one
 * is brought into sight. Here for both sides of the tab, so that each one's previews have the whole page.
 *
 * @param chosen the one in use.
 * @param onChoose another, or the same one again.
 * @param modifier the modifier of the row.
 * @param hasContacts whether there is a Contacts side.
 * @param isShown false keeps their room and nothing else, so that no row moves.
 */
@Composable
fun CallsChips(
    chosen: CallsChip,
    onChoose: (CallsChip) -> Unit,
    modifier: Modifier = Modifier,
    hasContacts: Boolean = true,
    isShown: Boolean = true,
) {
    // Its end is in sight from the first frame when the last one is chosen; the scroll itself stops at the end
    val scrollState = rememberScrollState(initial = if (chosen == CallsChip.Contacts) Int.MAX_VALUE else 0)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (isShown) Modifier else Modifier.alpha(0f).clearAndSetSemantics {})
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .horizontalScroll(scrollState, enabled = isShown)
            .padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CallsChip.entries.forEach { chip ->
            if (chip != CallsChip.Contacts || hasContacts) {
                Chip(title = stringResource(chip.label), isChosen = chip == chosen, isEnabled = isShown, onClick = { onChoose(chip) })
            }
        }
    }
}

@Composable
private fun Chip(title: String, isChosen: Boolean, isEnabled: Boolean, onClick: () -> Unit) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(isChosen) { if (isChosen) requester.bringIntoView() }
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .bringIntoViewRequester(requester)
            .selectable(
                selected = isChosen,
                interactionSource = interactionSource,
                indication = null,
                enabled = isEnabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = touchReach),
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(CircleShape)
                .then(
                    if (isChosen) {
                        Modifier.background(ElementTheme.colors.bgActionPrimaryRest)
                    } else {
                        Modifier.border(1.dp, ElementTheme.colors.borderInteractiveSecondary, CircleShape)
                    }
                )
                .indication(interactionSource, ripple(focusRingShape = CircleShape))
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = title,
                style = ElementTheme.typography.fontBodyMdMedium,
                color = if (isChosen) ElementTheme.colors.textOnSolidPrimary else ElementTheme.colors.textPrimary,
                maxLines = 1,
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun CallsChipsPreview() = ElementPreview {
    Column {
        CallsChips(chosen = CallsChip.All, onChoose = {})
        CallsChips(chosen = CallsChip.Contacts, onChoose = {})
    }
}
