/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.app.Notification
import android.service.notification.StatusBarNotification
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.impl.notifications.NotificationDisplayer
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import io.element.android.libraries.spiralpush.api.SpiralNotificationCleaner
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.spiralrules.push.FeedPushWords
import io.element.android.libraries.spiralrules.push.SpiralPushDecision
import io.element.android.services.toolbox.api.systemclock.SystemClock
import java.util.TreeSet

/**
 * Posts and clears the platform's direct notifications (W1 § 6, A13 § 7): one per tag, the feed's in one group with a summary from
 * its second child, each account's taken away when it signs out.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<SpiralNotificationCleaner>())
class SpiralNotificationPresenter(
    private val factory: SpiralNotificationFactory,
    private val displayer: NotificationDisplayer,
    private val activeNotifications: SpiralActiveNotifications,
    sessionObserver: SessionObserver,
    private val clock: SystemClock,
) : SpiralNotificationCleaner, SessionListener {
    /** Per tag, the turns of the pushes still in flight: only the newest of them may post. */
    private val turns = HashMap<String, TreeSet<Long>>()
    private var lastTurn = 0L

    /** Per feed group, the children posted lately, by tag, with when: the shade may not list a burst's first ones yet. */
    private val recentChildren = HashMap<String, HashMap<String, Long>>()

    init {
        sessionObserver.addListener(this)
    }

    /** A push's place in its tag's order, taken when it comes, before anything slow. */
    data class Turn(val tag: String, val number: Long)

    enum class Outcome { Posted, NotPosted, Superseded }

    /** Takes [decision]'s turn: from now on an older push of the same tag posts nothing. */
    @Synchronized
    fun take(decision: SpiralPushDecision.Show): Turn {
        val tag = SpiralNotificationTags.of(SessionId(decision.sessionId), decision.subject, decision.content).tag
        return Turn(tag, ++lastTurn).also { turns.getOrPut(tag) { TreeSet() }.add(it.number) }
    }

    /** The turn ends, posted or not: the newest turn still in flight is the one allowed now. Called on every way out. */
    @Synchronized
    fun release(turn: Turn) {
        val inFlight = turns[turn.tag] ?: return
        inFlight.remove(turn.number)
        if (inFlight.isEmpty()) turns.remove(turn.tag)
    }

    /**
     * Posts [decision] under its tag, if [turn] is still the newest push there: the same subject again replaces it without a
     * second alert, and an older push that comes back late changes nothing.
     */
    @Synchronized
    fun show(turn: Turn, decision: SpiralPushDecision.Show, named: FeedPushWords?): Outcome {
        val inFlight = turns[turn.tag]
        if (inFlight == null || inFlight.lastOrNull() != turn.number) {
            // A newer one is in flight, or posted already, or the account signed out: this one ends here
            inFlight?.remove(turn.number)
            if (inFlight?.isEmpty() == true) turns.remove(turn.tag)
            return Outcome.Superseded
        }
        // Older ones in flight would only post what this one replaces
        turns.remove(turn.tag)
        val sessionId = SessionId(decision.sessionId)
        val tag = SpiralNotificationTags.of(sessionId, decision.subject, decision.content)
        val posted = displayer.showNotification(tag.tag, SpiralNotificationTags.NOTIFICATION_ID, factory.create(sessionId, decision, tag, named))
        if (posted && tag.group != null) updateFeedSummary(sessionId, posted = tag.tag, cancelled = emptySet())
        return if (posted) Outcome.Posted else Outcome.NotPosted
    }

    /** At once, for what isn't named: its turn and its post in one step. */
    fun show(decision: SpiralPushDecision.Show, named: FeedPushWords?): Outcome {
        val turn = take(decision)
        return try {
            show(turn, decision, named)
        } finally {
            release(turn)
        }
    }

    /** Takes [decision]'s notification away again: its account began to sign out while it was posted. */
    @Synchronized
    fun withdraw(decision: SpiralPushDecision.Show) {
        val sessionId = SessionId(decision.sessionId)
        val tag = SpiralNotificationTags.of(sessionId, decision.subject, decision.content)
        displayer.cancelNotification(tag.tag, SpiralNotificationTags.NOTIFICATION_ID)
        if (tag.group != null) updateFeedSummary(sessionId, posted = null, cancelled = setOf(tag.tag))
    }

    @Synchronized
    override fun clear(sessionId: SessionId, target: SpiralTarget) {
        val clear = SpiralNotificationTags.clearedBy(sessionId, target)
        val summary = SpiralNotificationTags.feedSummary(sessionId)
        // The summary is never cleared as one of the children: it follows them
        val gone = ours(sessionId).filter { it.tag != summary }.filter {
            when (clear) {
                is SpiralNotificationTags.Clear.Tags -> it.tag in clear.tags
                is SpiralNotificationTags.Clear.Prefix -> it.tag.startsWith(clear.prefix)
                is SpiralNotificationTags.Clear.Post -> it.notification.extras.getString(SpiralNotificationTags.POST_EXTRA) == clear.postId
            }
        }.map { it.tag }.toSet()
        gone.forEach { displayer.cancelNotification(it, SpiralNotificationTags.NOTIFICATION_ID) }
        if (gone.isNotEmpty()) updateFeedSummary(sessionId, posted = null, cancelled = gone)
    }

    @Synchronized
    override fun clearAll(sessionId: SessionId) {
        val base = SpiralNotificationTags.base(sessionId)
        turns.keys.removeAll { it.startsWith(base) }
        recentChildren.remove(SpiralNotificationTags.feedGroup(sessionId))
        val gone = ours(sessionId).map { it.tag }.toSet() + SpiralNotificationTags.feedSummary(sessionId)
        gone.forEach { displayer.cancelNotification(it, SpiralNotificationTags.NOTIFICATION_ID) }
    }

    /**
     * A feed child the person swiped away (its delete intent): a child posted lately that the shade may not list yet no longer counts.
     * A tag this presenter doesn't hold as such, of an unknown session or past its moment, changes nothing: the shade tells the rest.
     */
    @Synchronized
    fun onDismissed(sessionId: SessionId, tag: String) {
        val recent = recentChildren[SpiralNotificationTags.feedGroup(sessionId)] ?: return
        if (recent.remove(tag) == null) return
        if (recent.isEmpty()) recentChildren.remove(SpiralNotificationTags.feedGroup(sessionId))
        updateFeedSummary(sessionId, posted = null, cancelled = setOf(tag))
    }

    override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) = clearAll(SessionId(userId))

    /**
     * The summary from two children on; with the last child gone it goes too. The children are counted from what the shade said
     * and what was done to it lately, which it may not show yet, as for two pushes milliseconds apart: a child posted in the last
     * [SHADE_LAG_MILLIS] counts, a cancelled one doesn't. One the shade lists is the shade's from then on; one it never listed in
     * that time was swiped away.
     */
    private fun updateFeedSummary(sessionId: SessionId, posted: String?, cancelled: Set<String>) {
        val group = SpiralNotificationTags.feedGroup(sessionId)
        val summaryTag = SpiralNotificationTags.feedSummary(sessionId)
        val now = clock.epochMillis()
        val recent = recentChildren.getOrPut(group) { HashMap() }
        posted?.let { recent[it] = now }
        recent.keys.removeAll(cancelled)
        // Unreadable: the summary stays as it is rather than going on a failure
        val shown = activeNotifications.read() ?: run {
            if (recent.isEmpty()) recentChildren.remove(group)
            return
        }
        val listed = shown.filter { it.isOurs() && it.notification.group == group && it.tag != summaryTag && !it.isSummary() }
            .map { it.tag }
            .toSet()
        recent.entries.removeAll { (tag, postedAt) -> tag in listed || now - postedAt !in 0..SHADE_LAG_MILLIS }
        if (recent.isEmpty()) recentChildren.remove(group)
        val children = listed + recent.keys - cancelled
        if (children.size >= 2) {
            displayer.showNotification(summaryTag, SpiralNotificationTags.NOTIFICATION_ID, factory.createFeedSummary(sessionId))
        } else if (children.isEmpty()) {
            displayer.cancelNotification(summaryTag, SpiralNotificationTags.NOTIFICATION_ID)
        }
    }

    private fun ours(sessionId: SessionId): List<StatusBarNotification> {
        val base = SpiralNotificationTags.base(sessionId)
        return activeNotifications.read().orEmpty().filter { it.isOurs() && it.tag.startsWith(base) }
    }

    private fun StatusBarNotification.isOurs() = id == SpiralNotificationTags.NOTIFICATION_ID && tag != null

    private fun StatusBarNotification.isSummary() = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

    private companion object {
        /** How long a child just posted counts although the shade doesn't list it: a device's lag is milliseconds. */
        const val SHADE_LAG_MILLIS = 5_000L
    }
}
