/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import android.app.KeyguardManager
import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.flow.first
import timber.log.Timber
import java.util.UUID

/** Whether the phone is locked now. The system unlocks it for a button that asks, but only when the system sends the tap. */
fun interface DeviceLock {
    fun isLocked(): Boolean
}

@ContributesBinding(AppScope::class)
class AndroidDeviceLock(
    @ApplicationContext private val context: Context,
) : DeviceLock {
    override fun isLocked(): Boolean = isLocked(context.getSystemService(KeyguardManager::class.java))
}

/** Unreadable: taken as locked, so that nothing is decided on a guess. */
internal fun isLocked(keyguard: KeyguardManager?): Boolean = keyguard?.isDeviceLocked ?: true

/** A new tap's id. */
fun interface TapIds {
    fun next(): String
}

@ContributesBinding(AppScope::class)
class DefaultTapIds : TapIds {
    override fun next(): String = UUID.randomUUID().toString()
}

/**
 * What a tap on Approve or Reject does, in this order (W5 § 11.1); any refusal decides nothing:
 * 1. the extras name a signed-in session and a decision;
 * 2. the phone isn't locked: a watch, a car or a listener may send the tap of a phone that is;
 * 3. the app has no PIN;
 * 4. no decision of this card is on its way;
 * 5. the tap is written, then the notification goes, then the run is asked for. Written first, a killed process loses nothing.
 */
@Inject
class ApprovalActionTap(
    private val sessionStore: SessionStore,
    private val deviceLock: DeviceLock,
    private val lockScreenService: LockScreenService,
    private val store: ApprovalActionStore,
    private val shade: ApprovalActionShade,
    private val work: ApprovalActionWork,
    private val systemClock: SystemClock,
    private val tapIds: TapIds,
) {
    enum class Outcome { Unreadable, SignedOut, Locked, PinOn, AlreadySending, Queued }

    suspend fun onTap(tap: ApprovalActionIntents.Tap): Outcome {
        val session = tap.sessionId?.takeIf { sessionStore.getSession(it) != null }?.let(::SessionId)
        if (session == null) {
            // A watch can send the tap of a notification gone with its account: nothing to say to an account that isn't here
            val approvalId = tap.approvalId?.takeIf { it.isNotBlank() }
            if (tap.sessionId != null && approvalId != null) shade.cancelApproval(SessionId(tap.sessionId), approvalId)
            Timber.tag(TAG).i("A tap on approval $approvalId is for an account not signed in")
            return Outcome.SignedOut
        }
        val approvalId = tap.approvalId?.takeIf { it.isNotBlank() } ?: return Outcome.Unreadable.also { Timber.tag(TAG).w("A tap names no approval") }
        val decision = tap.decision ?: return Outcome.Unreadable.also { Timber.tag(TAG).w("A tap on approval $approvalId names no decision") }
        if (deviceLock.isLocked()) {
            shade.removeButtons(session, approvalId)
            Timber.tag(TAG).i("A tap on approval $approvalId came while the phone is locked")
            return Outcome.Locked
        }
        if (lockScreenService.isPinSetup().first()) {
            shade.removeButtons(session, approvalId)
            Timber.tag(TAG).i("A tap on approval $approvalId came while the app has a PIN")
            return Outcome.PinOn
        }
        val entry = ApprovalActionEntry(
            sessionId = session,
            approvalId = approvalId.approvalKey(),
            decision = decision,
            tapId = tapIds.next(),
            tappedAt = systemClock.epochMillis(),
            state = ApprovalActionEntry.State.Waiting,
        )
        if (!store.putUnlessSending(entry)) {
            // The first decision is on the wire: it says what came of it
            Timber.tag(TAG).i("A tap on approval $approvalId came while one of it is on its way")
            return Outcome.AlreadySending
        }
        shade.cancelApproval(session, approvalId)
        work.enqueue(session, entry.approvalId)
        Timber.tag(TAG).i("A tap on approval $approvalId is queued: $decision")
        return Outcome.Queued
    }
}

internal const val TAG = "ApprovalAction"
