/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.agecheck.impl.AgeRecordStore
import io.element.android.features.preferences.api.ExtraDeveloperOptionsRenderer
import io.element.android.features.preferences.impl.developer.NoopExtraDeveloperOptionsRenderer
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.components.preferences.PreferenceDropdown
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

/** The picker of [DebugAgeStore], in both developer options: an account's, and those of the start and of the closed screen. */
@ContributesBinding(AppScope::class, replaces = [NoopExtraDeveloperOptionsRenderer::class])
class SpiralDebugAgeStoreOptions(
    private val settings: DebugAgeStoreSettings,
    private val recordStore: AgeRecordStore,
) : ExtraDeveloperOptionsRenderer {
    @Composable
    override fun Render(modifier: Modifier) {
        val coroutineScope = rememberCoroutineScope()
        val answer by settings.answer.collectAsState(DebugAgeAnswer.RealStore)
        Column(modifier = modifier) {
            PreferenceCategory(title = "Store age check") {
                PreferenceDropdown(
                    title = "What the store answers",
                    supportingText = "Asked at the next return to the app, Create account, Sign in or Check again",
                    selectedOption = answer,
                    options = DebugAgeAnswer.entries.toImmutableList(),
                    onSelectOption = { coroutineScope.launch { settings.choose(it) } },
                )
                ListItem(
                    content = { Text("Forget what this phone keeps of it") },
                    onClick = { coroutineScope.launch { recordStore.keep(null) } },
                )
            }
        }
    }
}
