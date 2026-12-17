/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.utils.snackbar

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

/** What a [SnackbarMessage] says when it names someone or counts something. */
@Immutable
sealed interface SpiralSnackbarText {
    data class Text(@StringRes val resId: Int, val arguments: List<String> = emptyList()) : SpiralSnackbarText

    /** Without arguments the count is the only one. */
    data class Plural(@PluralsRes val resId: Int, val count: Int, val arguments: List<String> = emptyList()) : SpiralSnackbarText

    /** Two texts, a space between them. */
    data class Joined(val first: SpiralSnackbarText, val second: SpiralSnackbarText) : SpiralSnackbarText

    /** Texts put into [resId]'s places, in order: two counts in one sentence, each its own plural. */
    data class Formatted(@StringRes val resId: Int, val parts: List<SpiralSnackbarText>) : SpiralSnackbarText

    @Composable
    fun string(): String = when (this) {
        is Joined -> "${first.string()} ${second.string()}"
        is Plural -> when {
            arguments.isEmpty() -> pluralStringResource(resId, count, count)
            else -> pluralStringResource(resId, count, *arguments.toTypedArray())
        }
        is Text -> stringResource(resId, *arguments.toTypedArray())
        is Formatted -> stringResource(resId, *parts.map { it.string() }.toTypedArray())
    }
}

/** The text is never read by its id here, so there is none. */
fun SpiralSnackbarText.toSnackbarMessage(duration: SnackbarDuration = SnackbarDuration.Short) =
    SnackbarMessage(messageResId = 0, duration = duration, spiralText = this)
