/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.logout.impl.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.zacsweers.metro.Inject
import io.element.android.features.logout.impl.LogoutConfirmation
import io.element.android.features.logout.impl.LogoutEvent
import io.element.android.features.logout.impl.LogoutState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.encryption.EncryptionService
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Ours: how long the page waits, in all, to learn whether another device could confirm this one. */
internal val CONFIRMATION_TIMEOUT: Duration = 10.seconds

/** An answer slower than this is none, so that one that hangs doesn't hide what the next would say. */
private val ANSWER_BOUND = 5.seconds

/** Between two questions to the server: while the page waits, and while the person reads. */
private val ASK_AGAIN = 1.seconds
private val ASK_AGAIN_UNDER_THE_QUESTION = 3.seconds

/** As iPhone's: after a connection came back, how long the check, and then the recovery key's state, may take. */
private val CHECK_BOUND = 5.seconds

/** What the page says while the app doesn't know whether this is the account's only device. */
enum class SignOutWait {
    /** Element's own confirmation, or the placeholder while there is none. */
    Confirmation,

    /** The server doesn't answer: whether to sign out all the same, not knowing. */
    NoServer,

    /** They chose to, and the server was back by then: whether this is the only device is asked once more. */
    Checking,

    /** It is the only device, and nobody knows whether there is a recovery key: Element's warning for one without. */
    OnlyDevice,

    /** The server answers, and the app still can't tell. */
    Failed,
}

data class SignOutWaitState(
    val wait: SignOutWait,
    val onSignOutAnyway: () -> Unit,
    /** «Sign out» under [SignOutWait.OnlyDevice]. */
    val onSignOutWarned: () -> Unit,
)

/**
 * An app opened without a connection couldn't be signed out of (operator, 2026-12-23; iOS `RootFlowCoordinator.signOutWithNoServer`), as
 * Element's confirmation waits without an end for what only the server tells: on one's only device, the recovery key's state, which is
 * «waiting» without a sync; on a phone that never got the account's identity, one's own devices too. This runs beside Element's presenter,
 * holds the page's one wait, and at its end says what is known, or that the server doesn't answer.
 */
class SignOutWaitPresenter @Inject constructor(
    private val matrixClient: MatrixClient,
    private val encryptionService: EncryptionService,
    private val clock: SystemClock,
) {
    /** [logout] is the state of Element's presenter, on the same page. */
    @Composable
    fun present(logout: LogoutState): SignOutWaitState {
        // Kept through a recreation, so that it neither starts the wait anew nor takes the question away; a page left for longer waits anew
        var wait by rememberSaveable(stateSaver = waitSaver) { mutableStateOf(SignOutWait.Confirmation) }
        var startedAt by rememberSaveable { mutableStateOf<Long?>(null) }
        // The server's word counts only while the page is seen that heard it: null until then, and again behind a locked screen
        var isServerThere by remember { mutableStateOf<Boolean?>(null) }
        // Not kept: an app closed meanwhile asks again when it is opened, and never signs out by itself
        var isChecking by remember { mutableStateOf(false) }

        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val isAsked = logout.logoutAction.isUninitialized()
        val isUnknown = logout.confirmation == LogoutConfirmation.Loading
        val isUnknownNow by rememberUpdatedState(isUnknown)
        val isBackingUpNow by rememberUpdatedState(logout.confirmation == LogoutConfirmation.BackupOngoing)
        val eventSink by rememberUpdatedState(logout.eventSink)

        // Back online meanwhile, with the newest keys on their way to the backup: Element's page asks to wait for them. It has no way out, so
        // without the server, where that wait has no end, they leave as they chose
        fun leaveUnlessBackingUp(ignoreSdkError: Boolean) {
            isChecking = false
            if (isBackingUpNow && isServerThere == true) wait = SignOutWait.Confirmation else eventSink(LogoutEvent.Logout(ignoreSdkError))
        }

        // What is known of the devices and of the server, as either changes
        val knowledge = remember {
            combine(encryptionService.hasDevicesToVerifyAgainst, snapshotFlow { isServerThere }) { devices, isThere ->
                Knowledge(hasOtherDevice = devices.dataOrNull(), isServerThere = isThere)
            }
        }

        val isWaiting = isAsked && isUnknown && wait == SignOutWait.Confirmation
        LaunchedEffect(isWaiting, lifecycle) {
            if (!isWaiting) return@LaunchedEffect
            // Behind a locked screen nobody waits, and Android may hold the app's network back
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val now = clock.epochMillis()
                val elapsed = startedAt?.let { now - it }?.takeIf { it in 0 until CONFIRMATION_TIMEOUT.inWholeMilliseconds }
                if (elapsed == null) startedAt = now
                // The only device, and no server to tell of its recovery key: nothing to wait for. Without a sync the SDK says «waiting»
                val end = withTimeoutOrNull(CONFIRMATION_TIMEOUT - (elapsed ?: 0).milliseconds) {
                    knowledge.first { it.hasOtherDevice == false && it.isServerThere == false }
                } ?: knowledge.first { it.isServerThere != null }
                wait = when {
                    end.hasOtherDevice == false -> SignOutWait.OnlyDevice
                    end.isServerThere == false -> SignOutWait.NoServer
                    else -> SignOutWait.Failed
                }
            }
        }

        // Also under the question and the warning: whoever is back online by their answer isn't spared the only device's, nor the keys' backup
        val needsServer = isWaiting || isAsked && (wait == SignOutWait.NoServer || wait == SignOutWait.OnlyDevice)
        val askAgain by rememberUpdatedState(if (isWaiting) ASK_AGAIN else ASK_AGAIN_UNDER_THE_QUESTION)
        LaunchedEffect(needsServer, lifecycle) {
            if (!needsServer) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    while (true) {
                        val isAnswered = withTimeoutOrNull(ANSWER_BOUND) { doesServerAnswer() } ?: false
                        isServerThere = isAnswered
                        if (isAnswered && hasOtherDevice() == null) encryptionService.checkDevicesToVerifyAgainstNow()
                        delay(askAgain)
                    }
                } finally {
                    isServerThere = null
                }
            }
        }

        fun warnOfTheOnlyDevice() {
            wait = if (isUnknownNow) SignOutWait.OnlyDevice else SignOutWait.Confirmation
            isChecking = false
        }
        LaunchedEffect(isChecking) {
            if (!isChecking) return@LaunchedEffect
            // With no server that is over at once
            val end = withTimeoutOrNull(CHECK_BOUND) { knowledge.first { it.hasOtherDevice != null || it.isServerThere == false } }
            if (end?.hasOtherDevice != false) return@LaunchedEffect leaveUnlessBackingUp(ignoreSdkError = true)
            // The server may yet tell of the recovery key
            withTimeoutOrNull(CHECK_BOUND) { snapshotFlow { !isUnknownNow || isServerThere == false }.first { it } }
            warnOfTheOnlyDevice()
        }

        return SignOutWaitState(
            wait = if (isChecking) SignOutWait.Checking else wait,
            onSignOutAnyway = {
                // By what is known of the devices first, whatever the server said last: nobody loses their chats unwarned
                if (hasOtherDevice() == false && isServerThere != true) warnOfTheOnlyDevice() else isChecking = true
            },
            onSignOutWarned = { leaveUnlessBackingUp(ignoreSdkError = false) },
        )
    }

    private data class Knowledge(val hasOtherDevice: Boolean?, val isServerThere: Boolean?)

    /** With the time the page was left at. */
    private val waitSaver = listSaver<SignOutWait, Any>(
        save = { listOf(it.name, clock.epochMillis()) },
        restore = { (name, leftAt) ->
            val isJustLeft = clock.epochMillis() - leftAt as Long in 0 until CONFIRMATION_TIMEOUT.inWholeMilliseconds
            SignOutWait.entries.firstOrNull { isJustLeft && it.name == name } ?: SignOutWait.Confirmation
        },
    )

    private fun hasOtherDevice(): Boolean? = encryptionService.hasDevicesToVerifyAgainst.value.dataOrNull()

    /** A refusal is an answer. A session the server ended is told by its own notice. */
    private suspend fun doesServerAnswer(): Boolean {
        val failure = matrixClient.spiral.presence.getPresence(matrixClient.sessionId).exceptionOrNull()
        return failure == null || failure is ClientException.MatrixApi
    }
}
