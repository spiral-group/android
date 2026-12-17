/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList

/** The person's agents, to make the post with (iOS `AgentPickerScreen`, RFC `chooseAgent`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CatalogAgentPicker(agents: ImmutableList<AgentCard>, onPick: (AgentCard) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, scrollable = true) {
        Column {
            Text(
                text = stringResource(SpiralStrings.screen_agent_picker_title),
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            agents.forEach { agent ->
                ListItem(
                    modifier = Modifier.heightIn(min = 48.dp).clickable { onPick(agent) },
                    content = { Text(agent.displayName) },
                )
            }
        }
    }
}
