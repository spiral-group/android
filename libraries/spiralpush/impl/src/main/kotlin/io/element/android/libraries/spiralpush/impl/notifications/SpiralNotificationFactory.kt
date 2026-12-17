/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.app.Notification
import android.content.Context
import android.os.Bundle
import androidx.core.app.NotificationCompat
import dev.zacsweers.metro.Inject
import io.element.android.appconfig.NotificationConfig
import io.element.android.libraries.agents.api.rules.ApprovalEscalation
import io.element.android.libraries.agents.api.rules.ApprovalPushText
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralpush.api.ApprovalNotificationActions
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.spiralrules.push.FeedPushWords
import io.element.android.libraries.spiralrules.push.SpiralPushBody
import io.element.android.libraries.spiralrules.push.SpiralPushCategory
import io.element.android.libraries.spiralrules.push.SpiralPushChannel
import io.element.android.libraries.spiralrules.push.SpiralPushDecision
import io.element.android.libraries.spiralrules.push.SpiralPushRoute
import io.element.android.services.toolbox.api.strings.StringProvider
import io.element.android.libraries.spiral.strings.R.plurals as SpiralPlurals

/** The words of a direct notification, resolved in the app's language. */
data class SpiralNotificationWords(val text: String, val subText: String?)

/**
 * Builds the platform's direct notifications (W1 § 2, A13 § 7.1): the app's name as the title, the words in full, the channel and
 * category of the kind. A system template: no layout of our own.
 */
@Inject
class SpiralNotificationFactory(
    @ApplicationContext private val context: Context,
    private val stringProvider: StringProvider,
    private val buildMeta: BuildMeta,
    private val intentFactory: SpiralIntentFactory,
    private val approvalActions: ApprovalNotificationActions,
) {
    /** [named]: the feed words, when the push was named; else the kind's generic words. */
    fun create(sessionId: SessionId, decision: SpiralPushDecision.Show, tag: SpiralNotificationTag, named: FeedPushWords?): Notification {
        val content = decision.content
        val words = named?.let(::words) ?: SpiralNotificationWords(stringProvider.getString(content.body.stringRes()), subText = null)
        val isApprovals = content.channel == SpiralPushChannel.Approvals
        val target = content.route?.toTarget()
        return NotificationCompat.Builder(context, content.channel.id())
            .setSmallIcon(CommonDrawables.ic_notification)
            .setColor(NotificationConfig.NOTIFICATION_ACCENT_COLOR)
            .setContentTitle(buildMeta.applicationName)
            .setContentText(words.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(words.text))
            .setSubText(words.subText)
            .apply { content.category.system()?.let(::setCategory) }
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            // Below Android 8, where there are no channels
            .setPriority(if (isApprovals) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            // Approvals and verifications stay on the phone: a watch could send a decision the phone no longer shows (W1 § 8)
            .setLocalOnly(isApprovals)
            .setGroup(tag.group)
            .setContentIntent(intentFactory.create(sessionId, target, tag.tag))
            // A feed child swiped away no longer counts for the summary
            .apply { if (tag.group != null) setDeleteIntent(intentFactory.dismissed(sessionId, tag.tag)) }
            .apply { (target as? SpiralTarget.Post)?.let { addExtras(Bundle().apply { putString(SpiralNotificationTags.POST_EXTRA, it.id) }) } }
            .apply {
                val approval = content.route as? SpiralPushRoute.Approval
                if (decision.withActions && approval != null) {
                    approvalActions.build(sessionId, approval.id, decision.subject.reason).forEach(::addAction)
                }
            }
            .build()
    }

    /** The feed group's summary, from its second notification on: silent, its children alert (A13 § 7.3). */
    fun createFeedSummary(sessionId: SessionId): Notification {
        val tag = SpiralNotificationTags.feedSummary(sessionId)
        return NotificationCompat.Builder(context, SpiralChannels.FEED)
            .setSmallIcon(CommonDrawables.ic_notification)
            .setColor(NotificationConfig.NOTIFICATION_ACCENT_COLOR)
            .setContentTitle(buildMeta.applicationName)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setGroup(SpiralNotificationTags.feedGroup(sessionId))
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(intentFactory.create(sessionId, target = null, tag = tag))
            .build()
    }

    fun words(named: FeedPushWords): SpiralNotificationWords {
        val name = named.name ?: stringProvider.getString(SpiralStrings.screen_feed_author_withheld_name)
        return when (named) {
            is FeedPushWords.LikedOne -> SpiralNotificationWords(stringProvider.getString(SpiralStrings.screen_feed_activity_liked_one, name), null)
            is FeedPushWords.LikedMany -> SpiralNotificationWords(
                text = stringProvider.getString(
                    SpiralStrings.screen_feed_activity_liked_many,
                    name,
                    stringProvider.getQuantityString(SpiralPlurals.screen_feed_activity_others, named.others, named.others),
                ),
                subText = null,
            )
            is FeedPushWords.Quote -> SpiralNotificationWords(
                text = stringProvider.getString(SpiralStrings.screen_feed_activity_quote, name, named.preview),
                subText = stringProvider.getString(
                    when (named.context) {
                        FeedPushWords.Context.Comment -> SpiralStrings.screen_feed_activity_comment_context
                        FeedPushWords.Context.Reply -> SpiralStrings.screen_feed_activity_reply_context
                    }
                ),
            )
        }
    }
}

private fun SpiralPushBody.stringRes(): Int = when (this) {
    // The card's own reading of the reason; a push has no card context (W5 § 5.2)
    is SpiralPushBody.Approval -> when (ApprovalEscalation.of(reason, contextKind = null, hasVisitor = false).pushText) {
        ApprovalPushText.FirstContact -> SpiralStrings.notification_approval_body_first_contact
        ApprovalPushText.ColdOutreach -> SpiralStrings.notification_approval_body_cold_outreach
        ApprovalPushText.RuleMatch -> SpiralStrings.notification_approval_body_rule_match
        ApprovalPushText.BlockSender -> SpiralStrings.notification_approval_body_block_sender
        ApprovalPushText.Other -> SpiralStrings.notification_approval_body
    }
    SpiralPushBody.Fixed.Verification -> SpiralStrings.notification_verification_body
    SpiralPushBody.Fixed.FeedNotice -> SpiralStrings.notification_feed_notice_body
    SpiralPushBody.Fixed.FeedLike -> SpiralStrings.notification_feed_like_body
    SpiralPushBody.Fixed.FeedComment -> SpiralStrings.notification_feed_comment_body
    SpiralPushBody.Fixed.FeedReply -> SpiralStrings.notification_feed_reply_body
    SpiralPushBody.Fixed.NeedsUpdate -> SpiralStrings.notification_spiral_needs_update_body
}

private fun SpiralPushChannel.id(): String = when (this) {
    SpiralPushChannel.Approvals -> SpiralChannels.APPROVALS
    SpiralPushChannel.Feed -> SpiralChannels.FEED
}

private fun SpiralPushCategory.system(): String? = when (this) {
    SpiralPushCategory.Reminder -> NotificationCompat.CATEGORY_REMINDER
    SpiralPushCategory.Social -> NotificationCompat.CATEGORY_SOCIAL
    SpiralPushCategory.None -> null
}

/** What a route is about, as a screen and a tap name it. */
fun SpiralPushRoute.toTarget(): SpiralTarget = when (this) {
    is SpiralPushRoute.Approval -> SpiralTarget.Approval(id)
    is SpiralPushRoute.Verification -> SpiralTarget.Verification(id)
    SpiralPushRoute.Notices -> SpiralTarget.Notices
    is SpiralPushRoute.Post -> SpiralTarget.Post(id)
}
