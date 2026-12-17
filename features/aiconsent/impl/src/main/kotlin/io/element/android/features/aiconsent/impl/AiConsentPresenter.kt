/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.aiconsent.impl

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.element.android.features.aiconsent.api.AiConsentService
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Asks before anything a person writes or says reaches third-party AI (iOS `AIConsentPromptScreenViewModel`). Only a tap on Allow
 * grants; a failed Allow says so and can be tapped again, a failed «Not now» goes on, as nothing reaches AI without a grant.
 *
 * With [toolAsk] it asks for one room tool's arm (operator, 2026-12-03): there «Not now» records nothing, so it never answers the first
 * run's question, and the answer goes back to the arm once.
 */
class AiConsentPresenter(
    private val service: AiConsentService,
    private val toolAsk: AiConsentToolAsk? = null,
) : Presenter<AiConsentState> {
    @Composable
    override fun present(): AiConsentState {
        val coroutineScope = rememberCoroutineScope()
        val submit: MutableState<AsyncAction<Unit>> = remember { mutableStateOf(AsyncAction.Uninitialized) }
        var isAnswered by rememberSaveable { mutableStateOf(false) }

        fun handleEvent(event: AiConsentEvent) {
            when (event) {
                AiConsentEvent.Allow -> {
                    // An answer already given isn't given twice: a second Allow would take the tool's form off with it
                    if (isAnswered) return
                    coroutineScope.record(granted = true, submit) {
                        isAnswered = true
                        toolAsk?.onAnswered?.invoke(true)
                    }
                }
                AiConsentEvent.NotNow -> when {
                    toolAsk == null -> coroutineScope.record(granted = false, submit) { isAnswered = true }
                    // An Allow on its way decides; an answer already given isn't given twice
                    submit.value.isLoading() || isAnswered -> Unit
                    else -> {
                        isAnswered = true
                        toolAsk.onAnswered(false)
                    }
                }
                AiConsentEvent.DismissError -> submit.value = AsyncAction.Uninitialized
            }
        }

        return AiConsentState(
            toolName = toolAsk?.toolName,
            submit = submit.value,
            isAnswered = isAnswered,
            eventSink = ::handleEvent,
        )
    }

    private fun CoroutineScope.record(granted: Boolean, submit: MutableState<AsyncAction<Unit>>, onAnswered: () -> Unit) {
        // Set before the call, so that a second tap meanwhile can't send twice
        if (submit.value.isLoading()) return
        submit.value = AsyncAction.Loading
        launch {
            val result = service.set(granted)
            if (result.isSuccess || !granted) {
                onAnswered()
                submit.value = AsyncAction.Uninitialized
            } else {
                submit.value = AsyncAction.Failure(result.exceptionOrNull() ?: IllegalStateException("The AI consent was not recorded"))
            }
        }
    }
}

/** One room tool's arm waits on the answer. */
class AiConsentToolAsk(
    /** The tool's name, as a string of the app. */
    @StringRes val toolName: Int,
    val onAnswered: (isAllowed: Boolean) -> Unit,
)
