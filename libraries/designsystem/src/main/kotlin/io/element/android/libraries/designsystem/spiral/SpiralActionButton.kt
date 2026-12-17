/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.Icon
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * One action of a [SpiralActionRow]: Element's [io.element.android.libraries.designsystem.components.button.MainActionButton]'s look,
 * with a title that wraps only between words. Its size is the row's [SpiralActionRowScope.titleSize], the same for every title; only a
 * word too wide for the action even at the row's smallest size breaks, with a hyphen.
 *
 * [otherTitles]: what the title can change to while the screen shows (Mute and Unmute, a placeholder's outcomes). The action keeps the
 * room of the tallest of them all, so that a change moves nothing below the row; the row keeps the room of the widest.
 */
@Composable
fun SpiralActionRowScope.SpiralActionButton(
    title: String,
    imageVector: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    otherTitles: ImmutableList<String> = persistentListOf(),
) {
    val interactionSource = remember { MutableInteractionSource() }
    val style = spiralActionTitleStyle()
    val size = titleSize
    val scale = if (size.isSpecified) size.value / style.fontSize.value else 1f
    val titleStyle = style.copy(
        // The lines of a two-word title stay as close as the size is small
        fontSize = style.fontSize * scale,
        lineHeight = style.lineHeight * scale,
        color = if (enabled) LocalContentColor.current else ElementTheme.colors.textDisabled,
        textAlign = TextAlign.Center,
    )
    Column(
        modifier
            .fillMaxWidth()
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                onClick = onClick,
                indication = ripple(bounded = false),
            )
            .padding(horizontal = SpiralActionTitleGap / 2),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            contentDescription = null,
            imageVector = imageVector,
            tint = if (enabled) LocalContentColor.current else ElementTheme.colors.iconDisabled,
        )
        Spacer(modifier = Modifier.height(14.dp))
        // As wide as the action, the title centred in it: a title narrower than its box reads as cut to accessibility checks
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            otherTitles.forEach { other ->
                BasicText(
                    text = shownLines(other, hyphenates(other)),
                    modifier = Modifier
                        .alpha(0f)
                        .clearAndSetSemantics {},
                    style = titleStyle.breakingWords(hyphenates(other)),
                )
            }
            Title(title = title, style = titleStyle, hyphenates = hyphenates(title))
        }
    }
}

/**
 * The shown title. One that breaks a word with a hyphen wraps between its words first, each on a line of its own, so that only the
 * word too wide is split; the line breaker alone would fill the first line with part of a word. It is read as written.
 */
@Composable
private fun Title(title: String, style: TextStyle, hyphenates: Boolean) {
    val shown = shownLines(title, hyphenates)
    if (shown == title) {
        BasicText(text = title, modifier = Modifier.fillMaxWidth(), style = style.breakingWords(hyphenates))
    } else {
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        BasicText(
            text = shown,
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {
                    text = AnnotatedString(title)
                    getTextLayoutResult { results -> layout?.let(results::add) != null }
                },
            style = style.breakingWords(hyphenates),
            onTextLayout = { layout = it },
        )
    }
}

/** A title that breaks a word, with its words on lines of their own; any other as it is. */
private fun shownLines(title: String, hyphenates: Boolean) = if (hyphenates) title.replace(' ', '\n') else title

/** A title with a word wider than its action, even at the smallest size, breaks it with a hyphen: the last resort. */
private fun TextStyle.breakingWords(hyphenates: Boolean) = if (hyphenates) copy(hyphens = Hyphens.Auto) else this

/** The titles' style at their largest: Compound's medium body, broken only between words. */
@Composable
internal fun spiralActionTitleStyle() = ElementTheme.typography.fontBodyMdMedium.copy(hyphens = Hyphens.None)

/** How far apart two titles of a [SpiralActionRow] are at least. */
internal val SpiralActionTitleGap = 12.dp
