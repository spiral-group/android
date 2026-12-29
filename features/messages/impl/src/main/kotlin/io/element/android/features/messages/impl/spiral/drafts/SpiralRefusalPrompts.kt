/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureEvent
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureState
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.ResolveVerifiedUserSendFailureView
import io.element.android.features.spiralpost.api.SpiralElapsedClock
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * The resolve sheet for a raw send of ours (I6 § 2.2 step 3, § 2.6 step 6; iOS `sendRaw(_:into:over:)`): Element's sheet, with its three
 * answers mapped onto [SpiralRefusalAnswer]. One question at a time per room; the screens of the room show it while it is asked. Its askers
 * split a refusal into one per user (`askPerUser`), so the one user it names is the one an answer is about.
 *
 * Between two users of one refusal the sheet never closes (iOS keeps its screen and changes the name): «send anyway» keeps the question up,
 * busy, while that user is set aside, and the next user's question takes its place on the same sheet; the asker's [finished] closes it.
 *
 * A question no screen of the room puts up ([appeared]) within [APPEARANCE_DEADLINE_MILLIS] (another room in front, the app in the
 * background), or one the sheet can't name anyone in, or one whose screens all went before it was up ([screenGone]), is
 * [SpiralRefusalAnswer.NotShown]: the person decided nothing, so the send fails and they are told, never a send waiting for ever on a
 * question nobody sees (agreed with iOS 2026-12-10, its `appearanceDeadline`). A dismissal the person made is still «not now».
 *
 * One per room for as long as the room is open, its screens made again included ([SpiralRefusalPromptsByRoom]): the room's graph is made
 * again with them, and a question asked before must be the one the screens come back to.
 */
class SpiralRefusalPrompts(private val clock: SpiralElapsedClock) : SpiralSendRefusalSheet {
    /**
     * [isResolving]: agreed to, its user being set aside; [takesAnswersAt]: the first moment a «send anyway» or «try again» counts;
     * [shown]: a screen of the room put it up, or the person answered it; [sheet]: the sheet it is on, the same from one user of a refusal
     * to the next, a new one for a question asked after none was up.
     */
    class Prompt(
        val failure: VerifiedUserSendFailure,
        internal val answer: CompletableDeferred<SpiralRefusalAnswer>,
        internal val takesAnswersAt: Long = Long.MIN_VALUE,
        val isResolving: Boolean = false,
        internal val shown: CompletableDeferred<Unit> = CompletableDeferred(),
        internal val sheet: Long = 0,
    )

    private val prompts = MutableStateFlow<Prompt?>(null)
    val prompt: StateFlow<Prompt?> = prompts.asStateFlow()

    // The sheet was dismissed while a user agreed to was set aside: the asker's next question is «not now» unasked, until it is done
    @Volatile
    private var isDeclined = false

    // One asker at a time, from its first question to its `finished`: a draft's send, a thread's start and «Review» on the moves line share it
    private val turn = Mutex()

    // When a question last left the sheet, on [clock]; and the sheets made so far (one per run of questions without a gap)
    @Volatile
    private var leftAt: Long? = null
    private var sheets = 0L

    // The room's screens showing the sheet now (`onScreen`)
    private var screens = 0

    override val isDismissed: Boolean get() = isDeclined

    override suspend fun <T> alone(block: suspend () -> T): T = turn.withLock { block() }

    override suspend fun ask(refusal: SpiralRawSendException, room: BaseRoom): SpiralRefusalAnswer {
        if (isDeclined) return SpiralRefusalAnswer.NotNow
        val failure = failureOf(refusal, room) ?: return SpiralRefusalAnswer.NotShown
        val current = prompts.value
        // Taking the place of another question, or coming just after one left (another asker's, queued): a tap meant for that one may
        // still be on its way
        val now = clock.millis()
        val isSwap = current != null || leftAt?.let { now < it + SWAP_GUARD_MILLIS } == true
        val takesAnswersAt = if (isSwap) now + SWAP_GUARD_MILLIS else Long.MIN_VALUE
        val sheet = current?.sheet ?: synchronized(this) { ++sheets }
        val prompt = Prompt(failure, CompletableDeferred(), takesAnswersAt, sheet = sheet)
        current?.answer?.complete(SpiralRefusalAnswer.NotNow)
        prompts.value = prompt
        val answer = try {
            answerOnceShown(prompt)
        } catch (e: CancellationException) {
            leave(prompt)
            throw e
        }
        if (answer == SpiralRefusalAnswer.NotShown) {
            Timber.w("The resolve sheet was never shown; the send failed")
            leave(prompt)
            return answer
        }
        // Agreed: the sheet stays up, busy, until the next user is asked on it or the asker is done
        val kept = Prompt(failure, prompt.answer, takesAnswersAt, isResolving = true, shown = prompt.shown, sheet = sheet)
        if (answer == SpiralRefusalAnswer.SendAnyway) prompts.compareAndSet(prompt, kept) else leave(prompt)
        return answer
    }

    /** The answer to [prompt], once a screen put it up within the deadline; else [SpiralRefusalAnswer.NotShown]. */
    private suspend fun answerOnceShown(prompt: Prompt): SpiralRefusalAnswer {
        val isShown = withTimeoutOrNull(APPEARANCE_DEADLINE_MILLIS) {
            select {
                prompt.shown.onAwait { true }
                // Not shown yet, and the screens went: `screenGone`'s not shown
                prompt.answer.onAwait { prompt.shown.isCompleted }
            }
        }
        // Put up, or tapped, at the deadline itself still counts: the person may be reading it
        if (isShown != true && !prompt.shown.isCompleted && prompt.answer.complete(SpiralRefusalAnswer.NotShown)) return SpiralRefusalAnswer.NotShown
        return prompt.answer.await()
    }

    /** A screen of the room put [prompt] up on its sheet: it waits for the person from now on, however long they take. */
    fun appeared(prompt: Prompt) {
        prompt.shown.complete(Unit)
    }

    /** A screen of the room shows the sheet, until [screenWent]. */
    fun screenCame() {
        synchronized(this) { screens++ }
    }

    /**
     * A screen of the room that showed the sheet went. With the last one gone, not for a recreation ([isRecreated]: it comes straight back
     * and shows it again): a question up on it is «not now», as the person saw it and left; one never put up was never shown. Another
     * screen of the room still up (the room under a thread, a thread over the room) keeps it.
     */
    fun screenWent(isRecreated: Boolean) {
        val isLast = synchronized(this) { --screens <= 0 }
        if (!isLast || isRecreated) return
        val prompt = prompts.value ?: return
        if (prompt.isResolving || prompt.shown.isCompleted) return answer(SpiralRefusalAnswer.NotNow)
        prompt.answer.complete(SpiralRefusalAnswer.NotShown)
    }

    /** The asker is done: a question kept up while its user was set aside goes; one asked meanwhile by another stays. */
    override fun finished() {
        isDeclined = false
        prompts.value?.takeIf { it.isResolving }?.let(::leave)
    }

    // [prompt] leaves the sheet, unless another took its place
    private fun leave(prompt: Prompt) {
        if (prompts.compareAndSet(prompt, null)) leftAt = clock.millis()
    }

    /**
     * The person's [answer] to the question up. «Send anyway» and «try again» count only from [SWAP_GUARD_MILLIS] after the sheet named
     * another user, or after a question left just before this one came (a second tap of a double tap meant for the one before lands on the
     * same button, and must not set aside a user the person never read), and not while it is busy. «Not now» always counts, also while busy:
     * the sheet hides itself on a dismissal, so the asking ends there, and the users after the one being set aside are not asked.
     */
    fun answer(answer: SpiralRefusalAnswer) {
        val prompt = prompts.value ?: return
        if (prompt.isResolving) {
            if (answer == SpiralRefusalAnswer.NotNow) {
                isDeclined = true
                leave(prompt)
            }
            return
        }
        if (answer != SpiralRefusalAnswer.NotNow && clock.millis() < prompt.takesAnswersAt) return
        // An answer is the person's: the question was on their screen
        prompt.shown.complete(Unit)
        prompt.answer.complete(answer)
    }

    // The user is named as the room the send went into knows them, not as the screen's room does
    private suspend fun failureOf(refusal: SpiralRawSendException, room: BaseRoom): VerifiedUserSendFailure? = when (refusal) {
        is SpiralRawSendException.InsecureDevices -> refusal.devices.keys.firstOrNull()?.let { user ->
            if (user == room.sessionId) VerifiedUserSendFailure.UnsignedDevice.FromYou else VerifiedUserSendFailure.UnsignedDevice.FromOther(nameOf(user, room))
        }
        is SpiralRawSendException.IdentityViolations -> refusal.userIds.firstOrNull()?.let { VerifiedUserSendFailure.ChangedIdentity(nameOf(it, room)) }
        is SpiralRawSendException.CrossVerificationRequired, is SpiralRawSendException.MaybeSent, is SpiralRawSendException.Other -> null
    }

    private suspend fun nameOf(user: UserId, room: BaseRoom): String = room.userDisplayName(user).getOrNull() ?: user.value

    companion object {
        /**
     * About the time to read a new name on the sheet, and well over a double tap's 300 ms (Android's `getDoubleTapTimeout`). On the
     * elapsed clock: a wall clock set back would hold the sheet's answers, set forward would drop the guard.
     */
        const val SWAP_GUARD_MILLIS = 500L

        /** As iOS's `appearanceDeadline`: long enough for a screen made again (a new language or font size) to put the sheet back up. */
        const val APPEARANCE_DEADLINE_MILLIS = 5_000L
    }
}

/**
 * Element's resolve sheet over the screen, while [prompts] asks. Only a screen in front (started: Appyx keeps one under another at created)
 * puts a question up: a screen of the room still composed under another would otherwise take it where nobody sees it, and the send would
 * wait on it for ever (1.0.5, the polls list over Room info).
 */
@Composable
internal fun SpiralRefusalSheet(prompts: SpiralRefusalPrompts) {
    val prompt by prompts.prompt.collectAsState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isInFront = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    // A question after none gets a sheet of its own: Element's sheet, hiding as the one before went, never shows itself again for a new one
    // (its hide is cancelled and nothing calls show), and would stay half hidden. While questions follow on (one user to the next), it is
    // the same sheet; with none, the last one's, so it hides as before
    val last = remember { LastSheet() }
    // Drawn on a screen in front only; a sheet this screen drew stays while it goes behind for a moment (the app in the background), as
    // hiding it would leave it hidden for good when the screen comes back
    val drawn = prompt?.takeIf { isInFront || it.sheet == last.id }
    // Drawn on a screen of the room in front: the question is up, and waits for the person from now on
    drawn?.takeIf { isInFront }?.let { up -> LaunchedEffect(up) { prompts.appeared(up) } }
    val sheet = drawn?.sheet?.also { last.id = it } ?: last.id
    key(sheet) { SheetOf(prompts, drawn) }
}

private class LastSheet {
    var id = 0L
}

@Composable
private fun SheetOf(prompts: SpiralRefusalPrompts, prompt: SpiralRefusalPrompts.Prompt?) {
    ResolveVerifiedUserSendFailureView(
        state = ResolveVerifiedUserSendFailureState(
            verifiedUserSendFailure = prompt?.failure ?: VerifiedUserSendFailure.None,
            resolveAction = if (prompt?.isResolving == true) AsyncAction.Loading else AsyncAction.Uninitialized,
            retryAction = AsyncAction.Uninitialized,
            eventSink = { event ->
                when (event) {
                    ResolveVerifiedUserSendFailureEvent.ResolveAndResend -> prompts.answer(SpiralRefusalAnswer.SendAnyway)
                    ResolveVerifiedUserSendFailureEvent.Retry -> prompts.answer(SpiralRefusalAnswer.TryAgain)
                    ResolveVerifiedUserSendFailureEvent.Dismiss -> prompts.answer(SpiralRefusalAnswer.NotNow)
                    is ResolveVerifiedUserSendFailureEvent.ComputeForMessage,
                    // A raw send's question has no third way out, and its answers don't fail on the sheet
                    ResolveVerifiedUserSendFailureEvent.Discard,
                    ResolveVerifiedUserSendFailureEvent.ClearFailure -> Unit
                }
            },
            canDiscard = false,
            discardAction = AsyncAction.Uninitialized,
        ),
    )
}
