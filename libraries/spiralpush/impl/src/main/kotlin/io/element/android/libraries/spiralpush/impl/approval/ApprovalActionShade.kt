/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.appconfig.NotificationConfig
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.impl.notifications.NotificationDisplayer
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.spiralpush.impl.notifications.SpiralActiveNotifications
import io.element.android.libraries.spiralpush.impl.notifications.SpiralIntentFactory
import io.element.android.libraries.spiralpush.impl.notifications.SpiralNotificationTags
import timber.log.Timber

/** What the person is told of a tap on a notification's button, when there is something to tell (W1 § 8, W5 § 11.4). */
enum class ApprovalNotice {
    /** Recorded, and the message didn't go; nothing resends it (AD48). */
    SendFailed,

    /** Decided otherwise, by someone else, or expired: this tap decided nothing. */
    Closed,
    TargetBlocked,
    NotFound,
    AgentPaused,
    AuthRequired,

    /** Certainly not decided: the card is still to decide. */
    Failed,

    /** Whether it was decided isn't known: the card says. */
    Unconfirmed,
}

/** The shade, as a tap on Approve or Reject uses it. Each answer replaces the card's last one, on one tag. */
interface ApprovalActionShade {
    /** The approval's own notification goes: the tap is kept. */
    fun cancelApproval(sessionId: SessionId, approvalId: String)

    /** The approval's notification stays, without its buttons: this tap can't decide (the phone is locked, the app has a PIN). */
    fun removeButtons(sessionId: SessionId, approvalId: String)

    fun post(sessionId: SessionId, approvalId: String, notice: ApprovalNotice)

    /** Decided as tapped: an earlier answer of the card would say something no longer true. */
    fun clearNotice(sessionId: SessionId, approvalId: String)
}

@ContributesBinding(AppScope::class)
class DefaultApprovalActionShade(
    @ApplicationContext private val context: Context,
    private val displayer: NotificationDisplayer,
    private val activeNotifications: SpiralActiveNotifications,
    private val intentFactory: SpiralIntentFactory,
) : ApprovalActionShade {
    override fun cancelApproval(sessionId: SessionId, approvalId: String) {
        displayer.cancelNotification(SpiralNotificationTags.approval(sessionId, approvalId), SpiralNotificationTags.NOTIFICATION_ID)
    }

    override fun removeButtons(sessionId: SessionId, approvalId: String) {
        val tag = SpiralNotificationTags.approval(sessionId, approvalId)
        // Gone already, or the shade can't say: nothing is put back
        val shown = activeNotifications.read()?.firstOrNull { it.id == SpiralNotificationTags.NOTIFICATION_ID && it.tag == tag } ?: return
        // An empty setActions() leaves the recovered actions in place (build() copies them only when there are some): they go here
        val withoutButtons = Notification.Builder.recoverBuilder(context, shown.notification)
            .setOnlyAlertOnce(true)
            .build()
            .apply { actions = null }
        if (!displayer.showNotification(tag, SpiralNotificationTags.NOTIFICATION_ID, withoutButtons)) Timber.w("An approval's buttons could not be taken away")
    }

    override fun post(sessionId: SessionId, approvalId: String, notice: ApprovalNotice) {
        val tag = SpiralNotificationTags.approvalResult(sessionId, approvalId)
        val words = notice.words()
        val notification = NotificationCompat.Builder(context, SpiralChannels.APPROVALS)
            .setSmallIcon(CommonDrawables.ic_notification)
            .setColor(NotificationConfig.NOTIFICATION_ACCENT_COLOR)
            .setContentTitle(context.getString(words.title))
            .apply {
                words.body?.let { body ->
                    val text = context.getString(body)
                    setContentText(text)
                    setStyle(NotificationCompat.BigTextStyle().bigText(text))
                }
            }
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            // As the approval's own: a watch must not act on it (W1 § 8). It has no buttons: deciding again is a tap on the card
            .setLocalOnly(true)
            .setContentIntent(intentFactory.create(sessionId, SpiralTarget.Approval(approvalId).takeIf { words.opensCard }, tag))
            .build()
        if (!displayer.showNotification(tag, SpiralNotificationTags.NOTIFICATION_ID, notification)) Timber.w("An approval's answer $notice could not be posted")
    }

    override fun clearNotice(sessionId: SessionId, approvalId: String) {
        displayer.cancelNotification(SpiralNotificationTags.approvalResult(sessionId, approvalId), SpiralNotificationTags.NOTIFICATION_ID)
    }
}

private data class NoticeWords(val title: Int, val body: Int?, val opensCard: Boolean)

/** W1 § 8's table, with iOS's later words (`ApprovalActionRunnerStrings`). A notice that opens the card does so where it can be decided. */
private fun ApprovalNotice.words(): NoticeWords = when (this) {
    ApprovalNotice.SendFailed -> NoticeWords(SpiralStrings.notification_approval_action_send_failed_title, null, opensCard = true)
    ApprovalNotice.Closed -> NoticeWords(
        SpiralStrings.screen_approval_detail_already_closed_title,
        SpiralStrings.screen_approval_detail_already_closed_message,
        opensCard = false,
    )
    ApprovalNotice.TargetBlocked -> NoticeWords(
        SpiralStrings.notification_approval_action_target_blocked_title,
        SpiralStrings.notification_approval_action_target_blocked_body,
        opensCard = false,
    )
    ApprovalNotice.NotFound -> NoticeWords(
        SpiralStrings.notification_approval_action_not_found_title,
        SpiralStrings.notification_approval_action_not_found_body,
        opensCard = false,
    )
    ApprovalNotice.AgentPaused -> NoticeWords(
        SpiralStrings.notification_approval_action_agent_paused_title,
        SpiralStrings.notification_approval_action_agent_paused_body,
        opensCard = false,
    )
    ApprovalNotice.AuthRequired -> NoticeWords(
        SpiralStrings.notification_approval_action_auth_required_title,
        SpiralStrings.notification_approval_action_auth_required_body,
        opensCard = true,
    )
    ApprovalNotice.Failed -> NoticeWords(
        SpiralStrings.notification_approval_action_failed_title,
        SpiralStrings.notification_approval_action_failed_body,
        opensCard = true,
    )
    ApprovalNotice.Unconfirmed -> NoticeWords(
        SpiralStrings.notification_approval_action_unconfirmed_title,
        SpiralStrings.notification_approval_action_unconfirmed_body,
        opensCard = true,
    )
}
