/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 * Modified 2026 by the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.preferences.DropdownOption
import io.element.android.libraries.designsystem.components.preferences.components.preferenceIcon
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.toIconSecondaryEnabledColor
import io.element.android.libraries.designsystem.toSecondaryEnabledColor
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * A settings row that picks one of a few options from a menu, as upstream's `PreferenceDropdown`, except that the chosen value is
 * never cut: it sits at the end of the title's line while both fit, and under the title, whole, when they don't (a large font, a
 * long value), as iOS lays out a picker's value at large type. TalkBack reads it as one row: the title, then the value.
 */
@Composable
fun <T : DropdownOption> SpiralPreferenceDropdown(
    title: String,
    selectedOption: T?,
    options: ImmutableList<T>,
    onSelectOption: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    dropDownIcon: ImageVector = CompoundIcons.ChevronDown(),
) {
    var isExpanded by remember { mutableStateOf(false) }
    ListItem(
        modifier = modifier,
        leadingContent = preferenceIcon(icon = icon),
        enabled = enabled,
        onClick = { isExpanded = true }.takeIf { !isExpanded },
    ) {
        TitleAndValue(
            title = { Text(text = title, style = ElementTheme.typography.fontBodyLgRegular) },
            value = {
                Text(
                    text = selectedOption?.getText().orEmpty(),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = enabled.toSecondaryEnabledColor(),
                )
            },
            chevron = {
                Icon(
                    imageVector = dropDownIcon,
                    contentDescription = null,
                    tint = enabled.toIconSecondaryEnabledColor(),
                )
            },
            menu = {
                Box {
                    OptionsMenu(
                        expanded = isExpanded,
                        selectedOption = selectedOption,
                        options = options,
                        enabled = enabled,
                        onSelectOption = onSelectOption,
                        onDismiss = { isExpanded = false },
                    )
                }
            },
        )
    }
}

/**
 * The title and the value on one line while both fit whole, the value under the title otherwise; the chevron at the end. The [menu]
 * opens from the value's line, as upstream's opens from its trailing value: from the value to the end on one line, under the value
 * when it is stacked.
 */
@Composable
private fun TitleAndValue(
    title: @Composable () -> Unit,
    value: @Composable () -> Unit,
    chevron: @Composable () -> Unit,
    menu: @Composable () -> Unit,
) {
    Layout(contents = listOf(title, value, chevron, menu)) { (titles, values, chevrons, menus), constraints ->
        val chevronPlaceable = chevrons.first().measure(Constraints())
        val gap = TITLE_VALUE_GAP.roundToPx()
        val titleWidth = titles.first().maxIntrinsicWidth(Constraints.Infinity)
        val valueWidth = values.first().maxIntrinsicWidth(Constraints.Infinity)
        val width = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            titleWidth + gap + valueWidth + chevronPlaceable.width
        }
        // No value yet (still being read) is never a line of its own
        if (valueWidth == 0 || titleWidth + gap + valueWidth + chevronPlaceable.width <= width) {
            val valuePlaceable = values.first().measure(Constraints(maxWidth = valueWidth))
            val titleRoom = width - chevronPlaceable.width - if (valueWidth == 0) 0 else gap + valueWidth
            val titlePlaceable = titles.first().measure(Constraints(maxWidth = titleRoom.coerceAtLeast(0)))
            val height = maxOf(titlePlaceable.height, valuePlaceable.height, chevronPlaceable.height).coerceAtLeast(constraints.minHeight)
            val valueStart = width - chevronPlaceable.width - valuePlaceable.width
            val menuPlaceable = menus.first().measure(Constraints.fixed(width - valueStart, valuePlaceable.height))
            layout(width, height) {
                titlePlaceable.placeRelative(0, centred(titlePlaceable, height))
                valuePlaceable.placeRelative(valueStart, centred(valuePlaceable, height))
                chevronPlaceable.placeRelative(width - chevronPlaceable.width, centred(chevronPlaceable, height))
                menuPlaceable.placeRelative(valueStart, centred(valuePlaceable, height))
            }
        } else {
            val textWidth = (width - chevronPlaceable.width - STACKED_CHEVRON_GAP.roundToPx()).coerceAtLeast(0)
            val titlePlaceable = titles.first().measure(Constraints(maxWidth = textWidth))
            val valuePlaceable = values.first().measure(Constraints(maxWidth = textWidth))
            val textHeight = titlePlaceable.height + valuePlaceable.height
            val height = maxOf(textHeight, chevronPlaceable.height).coerceAtLeast(constraints.minHeight)
            val top = (height - textHeight) / 2
            val menuPlaceable = menus.first().measure(Constraints.fixed(width, valuePlaceable.height))
            layout(width, height) {
                titlePlaceable.placeRelative(0, top)
                valuePlaceable.placeRelative(0, top + titlePlaceable.height)
                chevronPlaceable.placeRelative(width - chevronPlaceable.width, centred(chevronPlaceable, height))
                menuPlaceable.placeRelative(0, top + titlePlaceable.height)
            }
        }
    }
}

private fun centred(placeable: Placeable, height: Int) = (height - placeable.height) / 2

private val TITLE_VALUE_GAP = 16.dp
private val STACKED_CHEVRON_GAP = 8.dp

@Composable
private fun <T : DropdownOption> OptionsMenu(
    expanded: Boolean,
    selectedOption: T?,
    options: ImmutableList<T>,
    enabled: Boolean,
    onSelectOption: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        minWidth = 0.dp,
        onDismissRequest = onDismiss,
    ) {
        options.forEach { option ->
            DropdownMenuItem(
                enabled = enabled,
                text = { Text(text = option.getText(), style = ElementTheme.typography.fontBodyMdRegular) },
                trailingIcon = {
                    if (option == selectedOption) {
                        Icon(
                            imageVector = CompoundIcons.Check(),
                            contentDescription = null,
                            tint = ElementTheme.colors.iconAccentPrimary,
                        )
                    }
                },
                onClick = {
                    onSelectOption(option)
                    onDismiss()
                },
            )
        }
    }
}

private data class PreviewOption(val text: String) : DropdownOption {
    @Composable
    override fun getText(): String = text
}

@PreviewsDayNight
@Composable
internal fun SpiralPreferenceDropdownPreview() = ElementPreview {
    val languages = listOf("English", "Ukrainian").map(::PreviewOption).toImmutableList()
    val tones = listOf("Friendly", "Formal", "Your own").map(::PreviewOption).toImmutableList()
    Column {
        SpiralPreferenceDropdown(
            title = "Voice language",
            selectedOption = languages[1],
            options = languages,
            onSelectOption = {},
            icon = CompoundIcons.VoiceCall(),
        )
        SpiralPreferenceDropdown(title = "Tone", selectedOption = tones[2], options = tones, onSelectOption = {})
        SpiralPreferenceDropdown(
            title = "Tone, read only",
            selectedOption = tones[0],
            options = tones,
            onSelectOption = {},
            enabled = false,
        )
    }
}
