/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.api.words

import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.Text

/** A row's trailing words as Element draws them, but wrapping at a large font instead of being cut (A5). */
fun trailingText(text: String): ListItemContent = ListItemContent.Custom {
    Text(modifier = Modifier.widthIn(max = 128.dp), text = text)
}
