/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.phone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.zacsweers.metro.Inject
import io.element.android.features.spiralaccount.impl.security.isOpenablePage
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.spiralcontacts.api.OwnNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.api.PhoneLinkEnd
import io.element.android.libraries.spiralcontacts.api.PhoneLinkState
import io.element.android.libraries.spiralcontacts.api.PhoneLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

@Immutable
data class PhoneNumberState(
    val content: PhoneNumberContent,
    /** The switch as the person left it, also while the server is told. */
    val isFindable: Boolean,
    /** The removal is on its way. The switch says nothing while it is saved: it has moved already. */
    val isRemoving: Boolean,
    val isConfirmingRemoval: Boolean,
    /** The page that confirms a number is asked for. */
    val isOpeningPage: Boolean,
    /** That page is open in the browser: the way there leads back to it. */
    val isPageOpen: Boolean,
    /** The page confirmed a number, which is on its way to the account. */
    val isFinishing: Boolean,
    val problem: PhoneNumberProblem?,
    val eventSink: (PhoneNumberEvent) -> Unit,
)

@Immutable
sealed interface PhoneNumberContent {
    data object Loading : PhoneNumberContent

    /** The number couldn't be read, which isn't «no number». */
    data object Failed : PhoneNumberContent

    data class Number(val number: OwnNumber) : PhoneNumberContent

    /** The account has none: not yet, or no more, as another account has it. */
    data object NoNumber : PhoneNumberContent

    /** The server has no phone numbers now. The page has nothing to show, and closes. */
    data object Gone : PhoneNumberContent
}

/** What the person is told; [PhoneNumberWords][phoneNumberProblemText] has the words. */
enum class PhoneNumberProblem {
    /** The last change wasn't made, or can't be told to be. */
    NotSaved,
    PageNotOpened,

    /** The number is confirmed, and couldn't be put on the account: that alone can be tried again, without the page. */
    NotFinished,
    OtherAccount,
    LinkExpired,
    Taken,
    TooManyTries,
    Failed,
}

sealed interface PhoneNumberEvent {
    data object Retry : PhoneNumberEvent
    data class SetFindable(val isFindable: Boolean) : PhoneNumberEvent
    data object Remove : PhoneNumberEvent
    data object ConfirmRemoval : PhoneNumberEvent
    data object DismissRemoval : PhoneNumberEvent
    data object DismissProblem : PhoneNumberEvent

    /** Add a number, or change the one there is: the same page confirms both. */
    data object OpenPage : PhoneNumberEvent
    data object FinishAgain : PhoneNumberEvent
}

/**
 * Settings → Phone number: adding a number, the number that is there, whether people find the person by it, its change and its removal.
 * The page that confirms a number opens in the browser, and its way back brings the person here ([PhoneLinks]).
 */
@Inject
class PhoneNumberPresenter(
    private val ownPhoneNumber: OwnPhoneNumber,
    private val phoneLinks: PhoneLinks,
    private val pages: PhonePages,
    private val matrixClient: MatrixClient,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) : Presenter<PhoneNumberState> {
    @Composable
    override fun present(): PhoneNumberState {
        val scope = rememberCoroutineScope()
        val own by ownPhoneNumber.state.collectAsState()
        val link by phoneLinks.state.collectAsState()
        var hasReadFailed by remember { mutableStateOf(false) }
        var asked by remember { mutableStateOf<Boolean?>(null) }
        var isBusy by remember { mutableStateOf(false) }
        var isRemoving by remember { mutableStateOf(false) }
        var isConfirmingRemoval by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf<PhoneNumberProblem?>(null) }
        var opening by remember { mutableStateOf<Job?>(null) }
        var isPageOpen by remember { mutableStateOf(false) }

        fun read() = scope.launch {
            hasReadFailed = false
            hasReadFailed = !ownPhoneNumber.refresh()
        }

        // In the session's scope: a page that closes doesn't leave the change half way
        fun change(block: suspend () -> Boolean) {
            if (isBusy) return
            isBusy = true
            val change = sessionCoroutineScope.async { block() }
            scope.launch {
                val isDone = change.await()
                // What the server has now, when it can't be told whether it took the change
                if (!isDone) ownPhoneNumber.refresh()
                if (!isDone) problem = PhoneNumberProblem.NotSaved
                asked = null
                isBusy = false
                isRemoving = false
            }
        }

        fun openPage() {
            // The person left it for the code and came back here: the same page, as its link is spent and a new one would end it. A page whose
            // tab is a card can't be brought back from here: a new one takes its place
            if (pages.resume(matrixClient.sessionId)) return
            opening = scope.launch {
                val url = phoneLinks.start()
                val isOpen = url != null && url.isOpenablePage() && pages.open(matrixClient.sessionId, url)
                if (!isOpen) problem = PhoneNumberProblem.PageNotOpened
                opening = null
            }
        }

        // Each time it comes into view: another account or another device may have taken the number
        LifecycleStartEffect(ownPhoneNumber) {
            val reading = read()
            onStopOrDispose {
                reading.cancel()
                // The person has left: the page doesn't open over what they do now
                opening?.cancel()
                opening = null
            }
        }

        // The page's own activity is a window without a picture: it stops nothing under it, so coming back from it is only a resume
        LifecycleResumeEffect(pages) {
            isPageOpen = pages.isOpen(matrixClient.sessionId)
            onPauseOrDispose {}
        }

        // Asked at each event, which may come before the next composition
        fun isOccupied() = isBusy || opening != null || link == PhoneLinkState.Finishing

        fun handleEvent(event: PhoneNumberEvent) {
            when (event) {
                PhoneNumberEvent.Retry -> read()
                is PhoneNumberEvent.SetFindable -> if (!isOccupied()) {
                    asked = event.isFindable
                    change { ownPhoneNumber.setFindable(event.isFindable) }
                }
                PhoneNumberEvent.Remove -> if (!isOccupied()) isConfirmingRemoval = true
                PhoneNumberEvent.ConfirmRemoval -> {
                    isConfirmingRemoval = false
                    isRemoving = !isBusy
                    change { ownPhoneNumber.remove() }
                }
                PhoneNumberEvent.DismissRemoval -> isConfirmingRemoval = false
                PhoneNumberEvent.DismissProblem -> if (problem != null) problem = null else phoneLinks.dismiss()
                PhoneNumberEvent.OpenPage -> if (!isOccupied()) openPage()
                PhoneNumberEvent.FinishAgain -> phoneLinks.sendAgain()
            }
        }

        val number = (own as? OwnPhoneNumberState.Known)?.number
        return PhoneNumberState(
            content = when {
                number != null -> PhoneNumberContent.Number(number)
                own == OwnPhoneNumberState.Unavailable -> PhoneNumberContent.Gone
                (own as? OwnPhoneNumberState.Known)?.hasNumber == false -> PhoneNumberContent.NoNumber
                hasReadFailed -> PhoneNumberContent.Failed
                else -> PhoneNumberContent.Loading
            },
            isFindable = asked ?: (number?.isFindable == true),
            isRemoving = isRemoving,
            isConfirmingRemoval = isConfirmingRemoval,
            isOpeningPage = opening != null,
            isPageOpen = isPageOpen,
            isFinishing = link == PhoneLinkState.Finishing,
            problem = problem ?: (link as? PhoneLinkState.Ended)?.end?.toProblem(),
            eventSink = ::handleEvent,
        )
    }

    private fun PhoneLinkEnd.toProblem(): PhoneNumberProblem = when (this) {
        PhoneLinkEnd.OtherAccount -> PhoneNumberProblem.OtherAccount
        PhoneLinkEnd.Expired -> PhoneNumberProblem.LinkExpired
        PhoneLinkEnd.Taken -> PhoneNumberProblem.Taken
        PhoneLinkEnd.TooManyTries -> PhoneNumberProblem.TooManyTries
        PhoneLinkEnd.NotSent -> PhoneNumberProblem.NotFinished
        PhoneLinkEnd.Failed -> PhoneNumberProblem.Failed
    }
}
