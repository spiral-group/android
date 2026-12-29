/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.api.words

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import java.util.Locale

/** A tool's name in a row, the banner or a detail (W6 § 11.1). The server's English is never shown. */
@Composable
@ReadOnlyComposable
fun toolLabelText(label: ToolLabel): String {
    val locale = LocalConfiguration.current.locales[0]
    // The SDK's labels carry a language only for a kind that takes one
    label.language?.takeIf { it.isNotBlank() }?.let { code ->
        return stringResource(SpiralStrings.screen_agent_tools_list_title_translate, languageName(code, locale))
    }
    if (label.kind == RoomToolKind.Rephrase && !label.instruction.isNullOrBlank()) {
        return stringResource(SpiralStrings.screen_agent_tools_list_title_rephrase, label.instruction.orEmpty())
    }
    return stringResource(
        when (label.kind) {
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

/** The title of a kind's form and of its row among the kinds. */
@Composable
@ReadOnlyComposable
fun kindTitle(kind: RoomToolKind): String = stringResource(kindTitleRes(kind))

/** The string of [kindTitle], for a screen that names the tool without knowing its kinds: the AI consent sheet over an arm. */
@StringRes
fun kindTitleRes(kind: RoomToolKind): Int =
    when (kind) {
        RoomToolKind.Translate -> SpiralStrings.screen_arm_tool_kind_translate
        RoomToolKind.Simplify -> SpiralStrings.screen_arm_tool_kind_simplify
        RoomToolKind.Correct -> SpiralStrings.screen_arm_tool_kind_correct
        RoomToolKind.Rephrase -> SpiralStrings.screen_arm_tool_kind_rephrase
        RoomToolKind.Summarize -> SpiralStrings.screen_arm_tool_kind_summarize
        RoomToolKind.Custom -> SpiralStrings.screen_arm_tool_kind_custom
        RoomToolKind.LiveTranslate -> SpiralStrings.screen_arm_tool_live_call_title
        RoomToolKind.CallSummary -> SpiralStrings.screen_arm_tool_call_summary_title
        RoomToolKind.CallRecording -> SpiralStrings.screen_arm_tool_call_recording_title
    }

/** One line on what a kind does. */
@Composable
@ReadOnlyComposable
fun kindExplanation(kind: RoomToolKind): String = stringResource(
    when (kind) {
        RoomToolKind.Translate -> SpiralStrings.screen_add_tool_translate_subtitle
        RoomToolKind.Simplify -> SpiralStrings.screen_add_tool_simplify_subtitle
        RoomToolKind.Correct -> SpiralStrings.screen_add_tool_correct_subtitle
        RoomToolKind.Rephrase -> SpiralStrings.screen_add_tool_rephrase_subtitle
        RoomToolKind.Summarize -> SpiralStrings.screen_add_tool_summarize_subtitle
        RoomToolKind.Custom -> SpiralStrings.screen_add_tool_custom_subtitle
        RoomToolKind.LiveTranslate -> SpiralStrings.screen_agent_capabilities_live_call_subtitle
        RoomToolKind.CallSummary -> SpiralStrings.screen_agent_capabilities_call_summary_subtitle
        RoomToolKind.CallRecording -> SpiralStrings.screen_agent_capabilities_call_recording_subtitle
    }
)

/** W6 § 11.2. */
@Composable
fun kindIcon(kind: RoomToolKind?): ImageVector = when (kind) {
    RoomToolKind.Translate -> CompoundIcons.Translate()
    RoomToolKind.Simplify -> CompoundIcons.TextFormatting()
    RoomToolKind.Correct -> CompoundIcons.CheckCircle()
    RoomToolKind.Rephrase -> CompoundIcons.Edit()
    RoomToolKind.Summarize -> CompoundIcons.ListBulleted()
    RoomToolKind.Custom -> CompoundIcons.Compose()
    RoomToolKind.LiveTranslate -> CompoundIcons.VoiceCall()
    RoomToolKind.CallSummary -> CompoundIcons.Document()
    RoomToolKind.CallRecording -> CompoundIcons.MicOn()
    null -> CompoundIcons.Extensions()
}

/** "Every message · for everyone"; a half this build doesn't know, or may not say, is left out. */
@Composable
@ReadOnlyComposable
fun toolSubtitleText(subtitle: ToolRowSubtitle?): String? = when (subtitle) {
    null -> null
    ToolRowSubtitle.NeedsUpdate -> stringResource(SpiralStrings.screen_agent_tools_list_needs_update_title)
    ToolRowSubtitle.Unavailable -> stringResource(SpiralStrings.screen_agent_capabilities_unavailable_subtitle)
    is ToolRowSubtitle.Runs -> listOfNotNull(subtitle.moment?.let { momentText(it) }, subtitle.audience?.let { audienceText(it) })
        .joinToString(separator = stringResource(SpiralStrings.common_call_length_separator))
        .ifEmpty { null }
    // What it does, by its own trigger, and that a tap only offers to turn it off
    is ToolRowSubtitle.RunsNotEditable -> listOfNotNull(
        subtitle.moment?.let { momentText(it) },
        audienceText(subtitle.audience),
        stringResource(SpiralStrings.screen_agent_tools_list_not_editable_subtitle),
    ).joinToString(separator = stringResource(SpiralStrings.common_call_length_separator))
}

@Composable
@ReadOnlyComposable
fun momentText(moment: ToolMoment): String = stringResource(
    when (moment) {
        ToolMoment.Messages -> SpiralStrings.screen_agent_room_tool_trigger_messages
        ToolMoment.Calls -> SpiralStrings.screen_agent_room_tool_trigger_calls
    }
)

@Composable
@ReadOnlyComposable
private fun audienceText(scope: AudienceScope): String? = when (scope) {
    AudienceScope.Anyone -> stringResource(SpiralStrings.screen_agent_room_tool_audience_anyone)
    AudienceScope.NonSelfNonOwner -> stringResource(SpiralStrings.screen_agent_room_tool_audience_others)
    AudienceScope.OwnerOnly -> stringResource(SpiralStrings.screen_agent_room_tool_audience_owner)
    is AudienceScope.SpecificSenders -> stringResource(SpiralStrings.screen_agent_room_tool_audience_specific)
    is AudienceScope.EveryoneExcept -> stringResource(SpiralStrings.screen_agent_room_tool_audience_except)
    is AudienceScope.Unknown -> null
}

/** What a refused write says (W6 § 5): the true reason, never a generic one where the server gave a type. */
@Composable
@ReadOnlyComposable
fun writeErrorText(error: ToolWriteError): String = stringResource(
    when (error) {
        ToolWriteError.CapReached -> SpiralStrings.screen_arm_tool_error_cap_reached
        ToolWriteError.Duplicate -> SpiralStrings.screen_arm_tool_error_duplicate
        ToolWriteError.ReplacedGone -> SpiralStrings.screen_arm_tool_error_replaced_gone
        ToolWriteError.DoesNotFireHere -> SpiralStrings.screen_arm_tool_error_does_not_fire_here
        ToolWriteError.AgentDoesNotJoinCalls -> SpiralStrings.screen_arm_tool_error_agent_does_not_join_calls
        // Shown only when the server still refuses after the person allowed AI (iOS `ArmToolScreenViewModel`)
        ToolWriteError.AiConsentRequired -> CommonStrings.error_unknown
        ToolWriteError.Forbidden -> SpiralStrings.screen_arm_tool_error_forbidden
        ToolWriteError.Server -> SpiralStrings.screen_arm_tool_error_server
        ToolWriteError.Unknown -> CommonStrings.error_unknown
    }
)

/**
 * «Portuguese (Brazil)» and «Simplified Chinese»: the voice catalog's longest names, one or the other in every language they are said in. A
 * line that names a language not read yet holds the place of both.
 */
val LONG_LANGUAGE_CODES = listOf("pt-BR", "zh-Hans")

/**
 * «Ukrainian», in the app's language and capitalised. A code the phone has no name for takes the catalog's English, else is itself: it
 * is sent back byte for byte whatever it is called. [isInSentence] leaves it as the language writes it: «українська».
 */
fun languageName(code: String, locale: Locale, catalogName: String? = null, isInSentence: Boolean = false): String {
    val systemName = Locale.forLanguageTag(code).getDisplayName(locale).takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
    val name = systemName ?: catalogName?.takeIf { it.isNotBlank() } ?: code
    return if (isInSentence) name else name.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}
