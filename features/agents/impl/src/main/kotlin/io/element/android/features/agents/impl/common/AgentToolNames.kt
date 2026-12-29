/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.collections.immutable.ImmutableList
import java.util.Locale

/** A tool's name on an agent's chat rows (W5 § 4.5). The server's English summaries are never shown. */
@Composable
@ReadOnlyComposable
internal fun agentToolName(tool: AgentRoomTool): String {
    val kind = tool.kind
    // Only a translation carries languages
    if (tool.targetLanguages.isNotEmpty() && (kind == RoomToolKind.Translate || kind == RoomToolKind.LiveTranslate)) {
        val locale = LocalConfiguration.current.locales[0]
        val names = tool.targetLanguages.joinToString(separator = ", ") { languageName(it, locale) }
        return stringResource(SpiralStrings.screen_agent_tools_list_title_translate, names)
    }
    return stringResource(
        when (kind) {
            RoomToolKind.Translate, RoomToolKind.LiveTranslate -> SpiralStrings.screen_arm_tool_kind_translate
            RoomToolKind.Simplify -> SpiralStrings.screen_arm_tool_kind_simplify
            RoomToolKind.Correct -> SpiralStrings.screen_arm_tool_kind_correct
            RoomToolKind.Rephrase -> SpiralStrings.screen_arm_tool_kind_rephrase
            RoomToolKind.Summarize -> SpiralStrings.screen_arm_tool_kind_summarize
            RoomToolKind.Custom -> SpiralStrings.screen_arm_tool_kind_custom
            RoomToolKind.CallSummary -> SpiralStrings.screen_agent_capabilities_call_summary_title
            RoomToolKind.CallRecording -> SpiralStrings.screen_agent_capabilities_call_recording_title
            null -> SpiralStrings.screen_agent_tools_list_title_unknown
        }
    )
}

/** «Ukrainian», in the app's language and capitalised; the code itself when the system has no name for it. */
internal fun languageName(code: String, locale: Locale): String {
    val name = Locale.forLanguageTag(code).getDisplayName(locale).takeIf { it.isNotBlank() } ?: code
    return name.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}

/** «Translate → Ukrainian, Simplify», or that it has none. */
@Composable
@ReadOnlyComposable
internal fun agentToolsLine(tools: ImmutableList<AgentRoomTool>): String = if (tools.isEmpty()) {
    stringResource(SpiralStrings.screen_agent_detail_no_tools)
} else {
    tools.map { agentToolName(it) }.joinToString(separator = ", ")
}

/**
 * «Every message · for everyone» (W5 § 4.5): when a tool works and for whom, each left out when this build doesn't know it; `null` when
 * neither is known. A list of people is said without their names: the names wait for the tools' words of A20.
 */
@Composable
@ReadOnlyComposable
internal fun agentToolLine(tool: AgentRoomTool): String? {
    val moment = when (tool.moment) {
        ToolMoment.Messages -> stringResource(SpiralStrings.screen_agent_room_tool_trigger_messages)
        ToolMoment.Calls -> stringResource(SpiralStrings.screen_agent_room_tool_trigger_calls)
        null -> null
    }
    val audience = when (tool.audience) {
        AudienceScope.Anyone -> stringResource(SpiralStrings.screen_agent_room_tool_audience_anyone)
        AudienceScope.NonSelfNonOwner -> stringResource(SpiralStrings.screen_agent_room_tool_audience_others)
        AudienceScope.OwnerOnly -> stringResource(SpiralStrings.screen_agent_room_tool_audience_owner)
        is AudienceScope.SpecificSenders -> stringResource(SpiralStrings.screen_agent_room_tool_audience_specific)
        is AudienceScope.EveryoneExcept -> stringResource(SpiralStrings.screen_agent_room_tool_audience_except)
        is AudienceScope.Unknown -> null
    }
    return listOfNotNull(moment, audience).takeIf { it.isNotEmpty() }?.joinToString(separator = stringResource(SpiralStrings.common_call_length_separator))
}
