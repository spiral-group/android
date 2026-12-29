/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.search

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.FilledTextField
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonStrings

/** In the title's place, as the search of Chats has it. */
@Composable
internal fun CallsSearchField(search: CallsSearch, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val label = stringResource(CommonStrings.action_search)
    // As large as Chats' search is typed; the word before it too, so that nothing changes size at the first letter
    val style = ElementTheme.typography.fontHeadingMdRegular
    LaunchedEffect(search) { if (search.takeFocusRequest()) focusRequester.requestFocus() }
    FilledTextField(
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            // The page's title is gone, and a screen reader still finds the page by its heading. It is the field's own: a node under the field
            // is no element to one. No description, which would be read in place of the words that are typed
            .semantics { heading() },
        state = search.input,
        textStyle = style,
        placeholder = { Text(text = label, style = style) },
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // The answers are there already: the keyboard gives them its room
        keyboardActions = KeyboardActionHandler { focusManager.clearFocus() },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
        ),
        trailingIcon = if (search.input.text.isNotEmpty()) {
            {
                IconButton(onClick = onClear) {
                    Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.a11y_clear_search_field))
                }
            }
        } else {
            null
        },
    )
}
