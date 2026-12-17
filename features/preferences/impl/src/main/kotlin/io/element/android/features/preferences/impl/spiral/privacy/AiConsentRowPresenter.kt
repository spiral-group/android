/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.privacy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.api.AiConsentService
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.launch

/** The Third-party AI row of Privacy (W10 § 8.3, rules 4 and 5). */
@Immutable
sealed interface AiConsentRow {
    /** This account's server has no platform: no row. */
    data object NoPlatform : AiConsentRow

    /** Nothing known yet: the row with a placeholder switch. */
    data object Reading : AiConsentRow

    /** What the platform said earlier, drawn while this opening's read is away; it takes no taps. */
    data class Remembered(val granted: Boolean) : AiConsentRow

    data class Known(val granted: Boolean) : AiConsentRow

    data class Saving(val granted: Boolean) : AiConsentRow

    /** The read failed: the row says so and offers Retry; never hidden. */
    data object Failed : AiConsentRow
}

sealed interface AiConsentRowEvent {
    data class Set(val granted: Boolean) : AiConsentRowEvent
    data object Retry : AiConsentRowEvent
}

data class AiConsentRowState(
    val row: AiConsentRow,
    val eventSink: (AiConsentRowEvent) -> Unit,
)

@Inject
class AiConsentRowPresenter(
    private val service: AiConsentService,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Presenter<AiConsentRowState> {
    @Composable
    override fun present(): AiConsentRowState {
        val scope = rememberCoroutineScope()
        var row by remember { mutableStateOf(remembered()) }
        var reads by remember { mutableIntStateOf(0) }
        LaunchedEffect(reads) {
            row = when (val read = service.refresh()) {
                is AiConsentRead.Known -> AiConsentRow.Known(read.consent.granted)
                AiConsentRead.NoPlatform -> AiConsentRow.NoPlatform
                AiConsentRead.Failed -> AiConsentRow.Failed
            }
        }

        fun handle(event: AiConsentRowEvent) {
            when (event) {
                is AiConsentRowEvent.Set -> {
                    val known = row as? AiConsentRow.Known ?: return
                    if (known.granted == event.granted) return
                    row = AiConsentRow.Saving(event.granted)
                    scope.launch {
                        service.set(event.granted)
                            .onSuccess { row = AiConsentRow.Known(service.value.value?.granted ?: event.granted) }
                            .onFailure {
                                row = known
                                snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_ai_consent_prompt_failed))
                            }
                    }
                }
                AiConsentRowEvent.Retry -> {
                    if (row != AiConsentRow.Failed) return
                    row = remembered()
                    reads++
                }
            }
        }

        return AiConsentRowState(row = row, eventSink = ::handle)
    }

    private fun remembered(): AiConsentRow = service.value.value?.let { AiConsentRow.Remembered(it.granted) } ?: AiConsentRow.Reading
}
