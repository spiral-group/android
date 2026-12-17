/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.TextStyle
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.matrix.api.core.MatrixPatterns

/** Whether a shown text is a user ID or a room alias, as a name falls back to when there is none. */
fun isShownMatrixId(text: String?): Boolean = MatrixPatterns.isUserId(text) || MatrixPatterns.isRoomAlias(text)

/**
 * For a text that is usually a name but may be an ID: an ID reads left to right ([forMatrixId]), anything else keeps the screen's
 * direction.
 */
@Composable
@ReadOnlyComposable
fun TextStyle.forMatrixIdIfOne(text: String?): TextStyle = if (isShownMatrixId(text)) forMatrixId() else this
