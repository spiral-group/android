/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.VideoSource
import io.element.android.features.spiralcall.impl.language.LanguageOffer
import io.element.android.features.spiralcall.impl.registry.WaitingRing
import io.element.android.features.spiralcall.impl.ui.assistants.anAssistantsPillState
import io.element.android.features.spiralcall.impl.ui.assistants.withAssistants
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

internal val UKRAINIAN = LanguageLabel("uk", "UA", "Ukrainian")
private val ENGLISH = LanguageLabel("en", "EN", "English")
private val POLISH = LanguageLabel("pl", "PL", "Polish")
private val CHINESE = LanguageLabel("zh-Hant", "ZH", "Chinese (Traditional)")
private val BOHDANS = CapsuleAgent("@assistant-bohdan:spiral.md", "Bohdan's helper", null)
private val PREVIEW_REMOTE = VideoSource(identity = "@mira:spiral.md:PIXEL", trackId = "TR_remote", isLocal = false)
private val PREVIEW_LOCAL = VideoSource(identity = "@me:spiral.md:PHONE", trackId = "TR_local", isLocal = true)

fun aTranslateButtonState(
    listening: LanguageLabel? = null,
    hasNewLanguage: Boolean = false,
    menu: List<TranslateMenuRow> = listOf(
        TranslateMenuRow.Original(isSelected = listening == null),
        TranslateMenuRow.Track(UKRAINIAN, isSelected = listening == UKRAINIAN, maker = TrackMaker.Free("Bohdan", 1, 1, isPartial = false)),
        TranslateMenuRow.SpokenLanguage(UKRAINIAN, persistentListOf(UKRAINIAN, ENGLISH, POLISH, CHINESE)),
    ),
) = TranslateButtonState(listening, hasNewLanguage, menu.toImmutableList())

fun aCapsuleState(
    event: SpiralCapsuleEvent,
    action: CapsuleAction? = null,
    owner: String? = "Bohdan",
    agent: CapsuleAgent? = BOHDANS,
    speakers: List<String> = emptyList(),
    language: LanguageLabel = UKRAINIAN,
    isActionEnabled: Boolean = true,
    canOpen: Boolean = false,
) = CapsuleState(id = 1, event, language, agent, owner, speakers.toImmutableList(), action, isActionEnabled, canOpen)

internal val AVAILABLE = aCapsuleState(SpiralCapsuleEvent.Available("uk", BOHDANS.userId, "@bohdan:spiral.md"), CapsuleAction.Listen)

/** The call screen while its people speak different languages (W8 § 7): the button, the badges, the capsule's events. */
class CallScreenStateTranslatePreviewParam : PreviewParameterProvider<CallScreenState> {
    private val present = CallStatus.Present(people = 2, agents = 1)

    override val values = sequenceOf(
        // The original; then a language that came since the menu was open, and the capsule that says so
        aCallScreenState(status = present, translate = aTranslateButtonState()),
        aCallScreenState(status = present, isRecording = true, translate = aTranslateButtonState(hasNewLanguage = true), capsule = AVAILABLE),
        // Heard in Ukrainian
        aCallScreenState(status = present, isRecording = true, translate = aTranslateButtonState(UKRAINIAN), heardIn = UKRAINIAN),
        aCallScreenState(
            status = present,
            isRecording = true,
            isCameraOn = true,
            remoteVideo = PREVIEW_REMOTE,
            localVideo = PREVIEW_LOCAL,
            translate = aTranslateButtonState(UKRAINIAN, hasNewLanguage = true),
            heardIn = UKRAINIAN,
        ),
        aCallScreenState(
            status = present,
            isCameraOn = true,
            remoteVideo = PREVIEW_REMOTE,
            localVideo = PREVIEW_LOCAL,
            translate = aTranslateButtonState(),
            capsule = AVAILABLE,
        ),
        // It stopped: without one's own assistant there is nothing to continue with, and with one there is
        aCallScreenState(
            status = present,
            translate = aTranslateButtonState(),
            capsule = aCapsuleState(SpiralCapsuleEvent.Stopped("uk", BOHDANS.userId, null, SpiralCapsuleEvent.Stopped.Reason.OwnerLeft)),
        ),
        aCallScreenState(
            status = present,
            translate = aTranslateButtonState(),
            capsule = aCapsuleState(
                SpiralCapsuleEvent.Stopped("uk", BOHDANS.userId, null, SpiralCapsuleEvent.Stopped.Reason.Limit),
                CapsuleAction.Continue,
                owner = "Мирослава-Олександра",
                canOpen = true,
            ),
        ),
        aCallScreenState(
            status = present,
            translate = aTranslateButtonState(),
            capsule = aCapsuleState(SpiralCapsuleEvent.TranslatingYou("uk", BOHDANS.userId, null, isConfirmation = false), CapsuleAction.Change),
        ),
        aCallScreenState(
            status = present,
            translate = aTranslateButtonState(UKRAINIAN),
            capsule = aCapsuleState(
                SpiralCapsuleEvent.OwnTranslating("uk", emptyList()),
                agent = null,
                owner = null,
                speakers = listOf("Mira", "Taras", "Oksana"),
            ),
        ),
        // Held, and its link going: the choice stays
        aCallScreenState(status = CallStatus.OnHold, translate = aTranslateButtonState(UKRAINIAN), heardIn = UKRAINIAN),
        aCallScreenState(status = CallStatus.Reconnecting, signalBars = 0, translate = aTranslateButtonState(UKRAINIAN), heardIn = UKRAINIAN),
        // Under the held call's pill
        aCallScreenState(status = present, heldCall = HeldCall("Marta Illienko"), translate = aTranslateButtonState(), capsule = AVAILABLE),
    ).map { state ->
        // What tells of a translation comes where there are assistants, so where their pill is
        if (state.capsule == null) state else state.copy(assistants = withAssistants(anAssistantsPillState()))
    }
}

@PreviewsDayNight
@Composable
internal fun CallScreenTranslatePreview(@PreviewParameter(CallScreenStateTranslatePreviewParam::class) state: CallScreenState) = ElementPreview {
    TranslatedCall(state)
}

/** A group heard in Ukrainian: the badges on faces and on pictures; and with the capsule in the pill's place. */
class CallScreenStateTranslateGroupPreviewParam : PreviewParameterProvider<CallScreenState> {
    override val values = translated() + translated().first().copy(
        capsule = AVAILABLE,
        assistants = withAssistants(anAssistantsPillState()),
    )

    private fun translated() = CallScreenStateGroupPreviewParam().values.take(4).filterIndexed { i, _ -> i != 1 }.map { state ->
        val group = checkNotNull(state.group)
        state.copy(
            translate = aTranslateButtonState(UKRAINIAN),
            group = group.copy(
                stage = group.stage?.copy(heardIn = UKRAINIAN),
                strip = group.strip.map { if (it.isLocal) it else it.copy(heardIn = UKRAINIAN) }.toImmutableList(),
            ),
        )
    }
}

@PreviewsDayNight
@Composable
internal fun CallScreenTranslateGroupPreview(
    @PreviewParameter(CallScreenStateTranslateGroupPreviewParam::class) state: CallScreenState,
) = ElementPreview {
    TranslatedCall(state)
}

/** The call on its side, with the button, its pill and the capsule. */
@Preview(widthDp = 760, heightDp = 360, device = "spec:width=760dp,height=360dp,orientation=landscape")
@Composable
internal fun CallScreenTranslateLandscapePreview(@PreviewParameter(CallScreenStateLandscapePreviewParam::class) state: CallScreenState) = ElementPreview {
    TranslatedCall(state)
}

class CallScreenStateLandscapePreviewParam : PreviewParameterProvider<CallScreenState> {
    private val listening = aTranslateButtonState(UKRAINIAN, hasNewLanguage = true)
    override val values = sequenceOf(
        aCallScreenState(
            status = CallStatus.Present(people = 2, agents = 1),
            isRecording = true,
            translate = listening,
            heardIn = UKRAINIAN,
            capsule = AVAILABLE,
        ),
        aCallScreenState(
            status = CallStatus.Present(people = 2, agents = 1),
            isRecording = true,
            isCameraOn = true,
            remoteVideo = PREVIEW_REMOTE,
            localVideo = PREVIEW_LOCAL,
            translate = listening,
            heardIn = UKRAINIAN,
        ),
        // What the call says of itself under its line, in a place that is always there; and a name of many words, which gives way before the line
        aCallScreenState(status = CallStatus.Reconnecting, signalBars = 0),
        aCallScreenState(
            status = CallStatus.Ended(CallEnd.RemoteEnded, durationMs = 252_000),
            title = "Мирослава Володимирівна Довгопрізвищенко-Коваленко",
            signalBars = null,
        ),
        aCallScreenState(
            status = CallStatus.Present(people = 2, agents = 0),
            waitingRing = WaitingRing("ring", "Marta Illienko", null, isVideo = false),
        ),
    )
}

@Composable
private fun TranslatedCall(state: CallScreenState) {
    CallScreenView(
        state = state,
        onMinimise = {},
        onOpenSettings = {},
        video = { source, _, modifier -> Box(modifier.background(if (source.isLocal) Color(0xFF8C96A8) else Color(0xFFD8DCE4))) }, // raw: a bright stand-in
        elapsedRealtime = { 1_000_000L },
    )
}

/** The button's menu: as it is without one's own assistant, and with one and everything in it. */
class TranslateButtonStatePreviewParam : PreviewParameterProvider<TranslateButtonState> {
    override val values = sequenceOf(
        aTranslateButtonState(),
        aTranslateButtonState(
            listening = UKRAINIAN,
            menu = listOf(
                TranslateMenuRow.Original(isSelected = false),
                TranslateMenuRow.Track(UKRAINIAN, isSelected = true, maker = TrackMaker.Free("Мирослава-Олександра", 1, 2, isPartial = true)),
                TranslateMenuRow.Track(ENGLISH, isSelected = false, maker = TrackMaker.YourAssistant),
                TranslateMenuRow.Track(CHINESE, isSelected = false, maker = TrackMaker.Free(null, 2, 3, isPartial = true)),
                TranslateMenuRow.Stopped(POLISH, canContinue = true),
                TranslateMenuRow.Own(isRunning = false),
                TranslateMenuRow.SpokenLanguage(UKRAINIAN, persistentListOf(UKRAINIAN, ENGLISH)),
            ),
        ),
    )
}

@PreviewsDayNight
@Composable
internal fun TranslateMenuPreview(@PreviewParameter(TranslateButtonStatePreviewParam::class) state: TranslateButtonState) = ElementPreview {
    MenuFrame { TranslateMenu(state, eventSink = {}) }
}

/** «I speak» open in the menu. */
@PreviewsDayNight
@Composable
internal fun SpokenLanguageMenuPreview() = ElementPreview {
    MenuFrame {
        SpokenLanguageMenu(
            TranslateMenuRow.SpokenLanguage(UKRAINIAN, persistentListOf(UKRAINIAN, ENGLISH, POLISH, CHINESE)),
            onBack = {},
            eventSink = {},
        )
    }
}

/** Element's menu draws in a window of its own, which a picture leaves out: its width, colour and scrolling here. */
@Composable
private fun MenuFrame(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .padding(8.dp)
            .widthIn(min = 200.dp, max = 280.dp)
            .background(ElementTheme.colors.bgCanvasDefaultLevel1)
            .verticalScroll(rememberScrollState()),
        content = content,
    )
}

private val OFFER = LanguageOffer(
    languages = listOf(
        VoiceLanguage("ar", "Arabic"),
        VoiceLanguage("zh-Hans", "Chinese (Simplified)"),
        VoiceLanguage("zh-Hant", "Chinese (Traditional)"),
        VoiceLanguage("cs", "Czech"),
        VoiceLanguage("en", "English"),
        VoiceLanguage("fr", "French"),
        VoiceLanguage("de", "German"),
        VoiceLanguage("pl", "Polish"),
        VoiceLanguage("pt-BR", "Portuguese (Brazil)"),
        VoiceLanguage("es", "Spanish"),
        VoiceLanguage("uk", "Ukrainian"),
    ),
    suggested = listOf("uk", "en", "pl"),
    selected = "uk",
    phone = "uk",
)

/** The language page: its lists, the read and its failure. */
class SpokenLanguagePageStatePreviewParam : PreviewParameterProvider<SpokenLanguagePageState> {
    override val values = sequenceOf(
        SpokenLanguagePageState(OFFER, isFailed = false),
        SpokenLanguagePageState(offer = null, isFailed = false),
        SpokenLanguagePageState(offer = null, isFailed = true),
    )
}

@PreviewsDayNight
@Composable
internal fun SpokenLanguagePagePreview(
    @PreviewParameter(SpokenLanguagePageStatePreviewParam::class) state: SpokenLanguagePageState,
) = ElementPreview {
    SpokenLanguagePage(state, eventSink = {}, modifier = Modifier.padding(top = 16.dp))
}

/** A search by a language's own name, and one that finds nothing. */
class LanguageQueryStringPreviewParam : PreviewParameterProvider<String> {
    override val values = sequenceOf("deu", "Klingon")
}

@PreviewsDayNight
@Composable
internal fun SpokenLanguagePageSearchPreview(@PreviewParameter(LanguageQueryStringPreviewParam::class) query: String) = ElementPreview {
    SpokenLanguagePage(SpokenLanguagePageState(OFFER, isFailed = false), eventSink = {}, modifier = Modifier.padding(top = 16.dp), initialQuery = query)
}
