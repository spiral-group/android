/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralpush.api.ApprovalNotificationActions
import io.element.android.libraries.spiralpush.api.NotificationDecision
import io.element.android.libraries.spiralrules.push.SpiralPushContent
import io.element.android.services.toolbox.api.sdk.BuildVersionSdkIntProvider
import io.element.android.services.toolbox.api.strings.StringProvider

/**
 * Approve and Reject on an approval's notification (W1 § 8, W5 § 11.1). Each asks the system to unlock the phone first, and sends a
 * broadcast to our own receiver, which isn't exported; it starts no activity (Android 12 forbids it from a notification's action).
 */
@ContributesBinding(AppScope::class)
class DefaultApprovalNotificationActions(
    @ApplicationContext private val context: Context,
    private val stringProvider: StringProvider,
    private val buildVersionSdkIntProvider: BuildVersionSdkIntProvider,
) : ApprovalNotificationActions {
    override fun build(sessionId: SessionId, approvalId: String, reason: String?): List<NotificationCompat.Action> {
        // The show rule asks only then; this holds by itself too: a block request is decided on its card, whom it blocks in sight, and
        // below Android 12 a button can't ask for the unlock (AD24)
        if (reason == SpiralPushContent.BLOCK_SENDER_REASON || !buildVersionSdkIntProvider.isAtLeast(Build.VERSION_CODES.S)) return emptyList()
        return listOf(
            action(sessionId, approvalId, NotificationDecision.Approve, SpiralStrings.action_approval_approve, NotificationCompat.Action.SEMANTIC_ACTION_NONE),
            action(sessionId, approvalId, NotificationDecision.Reject, SpiralStrings.action_approval_reject, NotificationCompat.Action.SEMANTIC_ACTION_DELETE),
        )
    }

    private fun action(sessionId: SessionId, approvalId: String, decision: NotificationDecision, title: Int, semantic: Int) =
        NotificationCompat.Action.Builder(null as IconCompat?, stringProvider.getString(title), pendingIntent(sessionId, approvalId, decision))
            .setAuthenticationRequired(true)
            .setSemanticAction(semantic)
            .setShowsUserInterface(false)
            .build()

    /** Immutable: nothing fills it in. Its data names the session, the card and the decision, so no two of them are one PendingIntent. */
    private fun pendingIntent(sessionId: SessionId, approvalId: String, decision: NotificationDecision): PendingIntent {
        val intent = ApprovalActionIntents.intent(context, sessionId, approvalId, decision)
        return PendingIntent.getBroadcast(
            context,
            intent.data.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/** What a tap on a button sends, and how the receiver reads it. */
object ApprovalActionIntents {
    const val ACTION = "md.spiral.approval.DECIDE"
    const val EXTRA_SESSION = "spiral_session"
    const val EXTRA_APPROVAL = "spiral_approval"
    const val EXTRA_DECISION = "spiral_decision"

    fun intent(context: Context, sessionId: SessionId, approvalId: String, decision: NotificationDecision): Intent =
        Intent(context, ApprovalActionReceiver::class.java)
            .setAction(ACTION)
            .setData(
                Uri.Builder()
                    .scheme("spiral-approval")
                    .appendPath(sessionId.value)
                    .appendPath(approvalId.approvalKey())
                    .appendPath(decision.name)
                    .build()
            )
            .putExtra(EXTRA_SESSION, sessionId.value)
            .putExtra(EXTRA_APPROVAL, approvalId)
            .putExtra(EXTRA_DECISION, decision.name)

    /** A tap as the receiver got it; anything it can't read is `null`. */
    data class Tap(val sessionId: String?, val approvalId: String?, val decision: NotificationDecision?)

    fun read(intent: Intent): Tap = Tap(
        sessionId = intent.getStringExtra(EXTRA_SESSION),
        approvalId = intent.getStringExtra(EXTRA_APPROVAL),
        decision = intent.getStringExtra(EXTRA_DECISION)?.let { name -> NotificationDecision.entries.firstOrNull { it.name == name } },
    )
}
