/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.banner

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.roomtools.api.RoomToolsBannerEvent
import io.element.android.features.roomtools.api.RoomToolsBannerState
import io.element.android.features.roomtools.api.words.kindIcon
import io.element.android.features.roomtools.api.words.toolLabelText
import io.element.android.libraries.agents.api.tools.PublicTool
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsBannerItem
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Tools only (W6 § 6.4): the selected tool, its place among them, and the gear. With one tool the text isn't tappable. */
@Composable
fun RoomToolsBannerView(state: RoomToolsBannerState, onManage: () -> Unit, modifier: Modifier = Modifier) {
    val selected = state.selected ?: return
    val index = state.items.indexOf(selected)
    val canRotate = state.items.size > 1
    Column(modifier = modifier.background(ElementTheme.colors.bgCanvasDefault).testTag(TestTags.spiralRoomToolsBanner)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .then(if (canRotate) Modifier.clickable { state.eventSink(RoomToolsBannerEvent.Rotate) } else Modifier)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (canRotate) Marks(count = state.items.size, selected = index)
                Icon(imageVector = kindIcon(selected.tool.label.kind), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = toolLabelText(selected.tool.label),
                        style = ElementTheme.typography.fontBodyMdMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (canRotate) {
                        Text(
                            text = stringResource(SpiralStrings.screen_room_tools_banner_indicator, index + 1, state.items.size),
                            style = ElementTheme.typography.fontBodySmRegular,
                            color = ElementTheme.colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
            IconButton(onClick = onManage) {
                Icon(imageVector = CompoundIcons.Settings(), contentDescription = stringResource(SpiralStrings.action_manage))
            }
        }
        HorizontalDivider()
    }
}

/** The pinned message's place marks, for the tools. */
@Composable
private fun Marks(count: Int, selected: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(count.coerceAtMost(MAX_MARKS)) { mark ->
            Spacer(
                modifier = Modifier
                    .width(2.dp)
                    .size(width = 2.dp, height = 8.dp)
                    .background(
                        color = if (mark ==
                            selected.coerceAtMost(MAX_MARKS - 1)) {
                                ElementTheme.colors.iconAccentPrimary
                            } else {
                                ElementTheme.colors.borderInteractiveSecondary
                            },
                        shape = CircleShape,
                    )
            )
        }
    }
}

private const val MAX_MARKS = 3

class RoomToolsBannerStatePreviewParam : PreviewParameterProvider<RoomToolsBannerState> {
    private fun item(index: Int, kind: RoomToolKind, wire: String, language: String? = null) = ToolsBannerItem(
        "@assistant-nova:s#$index",
        "@assistant-nova:s",
        "@me:s",
        PublicTool("t$index", wire, "on_message", language, ToolLabel(kind, language)),
    )

    override val values = sequenceOf(
        RoomToolsBannerState(persistentListOf(item(0, RoomToolKind.Translate, "translate", "uk")), "@assistant-nova:s#0") {},
        listOf(
            item(0, RoomToolKind.Translate, "translate", "uk"),
            item(1, RoomToolKind.Simplify, "simplify"),
            item(2, RoomToolKind.CallSummary, "call_summary"),
        ).let { RoomToolsBannerState(it.toImmutableList(), it[1].id) {} },
    )
}

@PreviewsDayNight
@Composable
internal fun RoomToolsBannerViewPreview(@PreviewParameter(RoomToolsBannerStatePreviewParam::class) state: RoomToolsBannerState) = ElementPreview {
    Column {
        RoomToolsBannerView(state = state, onManage = {})
        Row(modifier = Modifier.padding(16.dp)) { RoomToolsChipView(state = state, onManage = {}) }
    }
}
