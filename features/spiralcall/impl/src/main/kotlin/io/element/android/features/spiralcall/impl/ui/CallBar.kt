/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralcall.api.CallBarHost
import io.element.android.features.spiralcall.core.CallEnd
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.impl.audio.CallAudio
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallSnapshot
import io.element.android.features.spiralcall.impl.ui.voice.CallRibbon
import io.element.android.features.spiralcall.impl.ui.voice.ProvideCallVoices
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.spiral.strings.SpiralStrings

/** What the call bar shows (W7 § 9, iOS `NativeCallBar`). */
data class CallBarState(
    val title: String,
    /** `elapsedRealtime` of the first `connected`; the bar's timer counts from it, never after the end. */
    val connectedAtMs: Long?,
    /** Set once the call stopped: the bar says how, and stops ticking. */
    val end: CallEnd?,
    val isMuted: Boolean,
    /** Android records silence for us while the microphone is wanted (W7 § 10.2): the call screen's rule, said on the bar too. */
    val isMicrophoneBlocked: Boolean,
    val isRecording: Boolean,
) {
    /** The person talks into nothing; said and marked only while the call is on (iOS `isMutedInALiveCall`). */
    val isMicrophoneOffInLiveCall: Boolean get() = end == null && (isMuted || isMicrophoneBlocked)
}

/** The bar over the logged-in screens, where upstream's native call host was (K1–K3 § 6.7). */
@ContributesBinding(AppScope::class)
class DefaultCallBarHost(
    @ApplicationContext private val context: Context,
    private val registry: CallRegistry,
    private val audio: CallAudio,
) : CallBarHost {
    @Composable
    override fun Render(modifier: Modifier, content: @Composable () -> Unit) {
        val calls by registry.calls.collectAsState()
        val slots by registry.slots.collectAsState()
        val isSilenced by audio.isMicrophoneSilenced.collectAsState()
        val isInWindow by registry.isCallScreenInWindow.collectAsState()
        val call = barCall(calls, slots, isCallScreenInWindow = isInWindow)
        Column(modifier) {
            if (call != null) {
                ProvideCallVoices(remember(call.id) { registry.voiceLevelsOf(call.id) }) {
                    CallBar(
                        state = call.barState(isMicrophoneSilenced = isSilenced),
                        onClick = { context.startActivity(SpiralCallActivity.openIntent(context, call.id, followsCall = true)) },
                    )
                }
            }
            // The bar takes the status bar's inset; the screens under it don't take it again
            Box(Modifier.weight(1f).let { if (call != null) it.consumeWindowInsets(WindowInsets.statusBars) else it }) { content() }
        }
    }
}

/**
 * The call the bar leads back to: the active one, else any; none while the call screen shows as the floating window, which is
 * the way back then (the bar would sit under it).
 */
internal fun barCall(calls: Map<String, CallSnapshot>, slots: Slots, isCallScreenInWindow: Boolean): CallSnapshot? =
    if (isCallScreenInWindow) null else slots.active?.id?.let(calls::get) ?: calls.values.firstOrNull()

/** What the bar says of [this] call; Android silencing the microphone blocks it only while the person wants it on. */
internal fun CallSnapshot.barState(isMicrophoneSilenced: Boolean) = CallBarState(
    title = title,
    connectedAtMs = state.connectedAtMs,
    end = state.end,
    isMuted = !state.isMicrophoneWanted,
    isMicrophoneBlocked = isMicrophoneSilenced && state.isMicrophoneWanted,
    isRecording = state.derived?.isRecording == true,
)

private val CallBarInk = Color.White // raw: white on the bar's green, which no token has

@Composable
fun CallBar(state: CallBarState, onClick: () -> Unit, modifier: Modifier = Modifier, elapsedRealtime: () -> Long = android.os.SystemClock::elapsedRealtime) {
    val description = stringResource(SpiralStrings.a11y_native_call_bar, state.title)
    // The bar keeps its label and says the microphone's state as its value (iOS `NativeCallBar`, question 383)
    val microphone = when {
        !state.isMicrophoneOffInLiveCall -> null
        state.isMuted -> stringResource(SpiralStrings.a11y_native_call_participant_muted)
        else -> stringResource(SpiralStrings.spiral_call_microphone_blocked)
    }
    // How wide the words are, read as the Ribbon is drawn alone
    var wordsWidth by remember { mutableIntStateOf(0) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(ElementTheme.spiralColors.successFill) // as iOS's bar: white reads on it in both themes
            .statusBarsPadding()
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .clearAndSetSemantics {
                contentDescription = description
                microphone?.let { stateDescription = it }
                role = Role.Button
                onClick {
                    onClick()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        CallRibbon(wordsWidth = { wordsWidth }, color = CallBarInk, modifier = Modifier.matchParentSize())
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).onSizeChanged { wordsWidth = it.width },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.isMicrophoneOffInLiveCall) {
                Icon(
                    imageVector = CompoundIcons.MicOffSolid(),
                    contentDescription = null,
                    tint = CallBarInk,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = state.title,
                style = ElementTheme.typography.fontBodyMdMedium,
                color = CallBarInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(text = barStatus(state, elapsedRealtime), style = ElementTheme.typography.fontBodyMdRegular, color = CallBarInk, maxLines = 1)
            if (state.isRecording) {
                Text(
                    text = stringResource(SpiralStrings.screen_native_call_recording_badge),
                    style = ElementTheme.typography.fontBodySmMedium,
                    color = CallBarInk,
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.2f), RoundedCornerShape(4.dp)) // raw: on the bar's green
                        .padding(horizontal = 4.dp),
                )
            }
        }
    }
}

/** The timer while it runs; once ended, how it ended, standing still (iOS: it must not tick once ended). */
@Composable
private fun barStatus(state: CallBarState, elapsedRealtime: () -> Long): String {
    val end = state.end
    if (end != null) {
        val text = if (end == CallEnd.Declined) SpiralStrings.screen_native_call_status_declined else SpiralStrings.screen_native_call_status_ended
        return stringResource(text)
    }
    val start = state.connectedAtMs ?: return stringResource(SpiralStrings.screen_native_call_status_connecting)
    return formatCallDuration(tickingNow(start, elapsedRealtime) - start)
}
