/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.impl.notifications.DefaultNotificationDisplayer
import io.element.android.libraries.push.impl.notifications.NotificationDisplayer
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.spiralrules.push.FeedPushWords
import io.element.android.libraries.spiralrules.push.SpiralPushContent
import io.element.android.libraries.spiralrules.push.SpiralPushDecision
import io.element.android.libraries.spiralrules.push.SpiralPushPayload
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

private const val ALICE = "@alice:spiral.md"
private const val BOB = "@bob:spiral.md"

/** Groups, the feed summary and clearing (W1 § 6, § 15.7; A13 § 7.2, 7.3, 7.6). */
class SpiralNotificationPresenterTest : RobolectricTest() {
    private val context = RuntimeEnvironment.getApplication()
    private val system = context.getSystemService(NotificationManager::class.java)
    private val sessionObserver = FakeSessionObserver()
    private val presenter = createSpiralNotificationPresenter(context, sessionObserver)

    @Before
    fun grant() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun show(account: String, kind: String, id: String, post: String? = null, group: String? = null, named: FeedPushWords? = null): Boolean {
        val subject = SpiralPushPayload.Subject(kind, id, reason = null, post = post, group = group, clientSecret = "s")
        val decision = SpiralPushDecision.Show(account, subject, SpiralPushContent.of(subject), nameFrom = null, withActions = false)
        return presenter.show(decision, named) == SpiralNotificationPresenter.Outcome.Posted
    }

    private fun tags() = system.activeNotifications.map { it.tag }.toSet()

    private val aliceSummary = SpiralNotificationTags.feedSummary(SessionId(ALICE))

    @Test
    fun `the feed gets its summary from the second child and loses it with the last`() {
        show(ALICE, "feed_like", "p1", group = "2026-10-30")
        assertThat(tags()).doesNotContain(aliceSummary)
        show(ALICE, "feed_comment", "c1", post = "p2")
        assertThat(tags()).contains(aliceSummary)
        val summary = system.activeNotifications.single { it.tag == aliceSummary }.notification
        assertThat(summary.flags and Notification.FLAG_GROUP_SUMMARY).isNotEqualTo(0)
        assertThat(summary.group).isEqualTo("$ALICE|spiral.feed")
        assertThat(summary.groupAlertBehavior).isEqualTo(Notification.GROUP_ALERT_CHILDREN)

        presenter.clear(SessionId(ALICE), SpiralTarget.Post("p1"))
        // One child left: the summary may stay
        presenter.clear(SessionId(ALICE), SpiralTarget.Post("p2"))
        assertThat(tags()).isEmpty()
    }

    @Test
    fun `an approval and a verification are in no group and give no summary`() {
        show(ALICE, "approval", "a1")
        show(ALICE, "verification", "v1")
        assertThat(system.activeNotifications.map { it.notification.group }).containsExactly(null, null)
        assertThat(tags()).doesNotContain(aliceSummary)
    }

    @Test
    fun `opening a post clears its like, comment and reply, not another post's`() {
        show(ALICE, "feed_like", "P1", group = "2026-10-30")
        show(ALICE, "feed_comment", "c1", post = "p1")
        show(ALICE, "feed_reply", "c2", post = "p1")
        show(ALICE, "feed_comment", "c3", post = "p2")
        presenter.clear(SessionId(ALICE), SpiralTarget.Post("p1"))
        assertThat(tags() - aliceSummary).containsExactly("spiral|$ALICE|feed|comment:c3")
    }

    @Test
    fun `an approval clears itself, the notices list every notice, the activity every engagement`() {
        show(ALICE, "approval", "a1")
        show(ALICE, "approval", "a2")
        show(ALICE, "feed_notice", "n1")
        show(ALICE, "feed_notice", "n2")
        show(ALICE, "feed_like", "p1", group = "2026-10-30")
        show(ALICE, "feed_reply", "c2", post = "p1")
        presenter.clear(SessionId(ALICE), SpiralTarget.Approval("A1"))
        assertThat(tags()).doesNotContain("spiral|$ALICE|approval|a1")
        presenter.clear(SessionId(ALICE), SpiralTarget.Notices)
        assertThat(tags().filter { "feed_notice" in it }).isEmpty()
        presenter.clear(SessionId(ALICE), SpiralTarget.Activity)
        assertThat(tags()).containsExactly("spiral|$ALICE|approval|a2")
    }

    @Test
    fun `a sign-out takes that account's notifications and leaves the other's`() = runTest {
        show(ALICE, "approval", "a1")
        show(ALICE, "feed_like", "p1", group = "d")
        show(ALICE, "feed_notice", "n1")
        show(BOB, "approval", "b1")
        sessionObserver.onSessionDeleted(ALICE, wasLastSession = false)
        assertThat(tags()).containsExactly("spiral|$BOB|approval|b1")
    }

    @Test
    fun `named words are drawn with their context below`() {
        show(ALICE, "feed_comment", "c1", post = "p1", named = FeedPushWords.Quote(name = null, preview = "so true", context = FeedPushWords.Context.Comment))
        show(ALICE, "feed_like", "p2", group = "d", named = FeedPushWords.LikedMany(name = "Taras", others = 2))
        val byTag = system.activeNotifications.associate { it.tag to it.notification.extras }
        val comment = byTag.getValue("spiral|$ALICE|feed|comment:c1")
        assertThat(comment.getCharSequence(Notification.EXTRA_TEXT).toString()).isEqualTo("Spiral member: so true")
        assertThat(comment.getCharSequence(Notification.EXTRA_SUB_TEXT).toString()).isEqualTo("Comment on your post")
        assertThat(byTag.getValue("spiral|$ALICE|feed|like:p2:d").getCharSequence(Notification.EXTRA_TEXT).toString())
            .isEqualTo("Taras and 2 others liked your post")
    }

    @Test
    fun `without the permission nothing is posted`() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertThat(show(ALICE, "approval", "a1")).isFalse()
        assertThat(tags()).isEmpty()
    }

    /** A shade that tells, as a device may, what it held before the last post or cancel. */
    private class LaggingShade(private val system: NotificationManager, private val inner: NotificationDisplayer) :
        NotificationDisplayer by inner, SpiralActiveNotifications {
        private var before: List<StatusBarNotification> = emptyList()
        val cancelled = mutableListOf<String?>()

        override fun read(): List<StatusBarNotification> = before

        override fun showNotification(tag: String?, id: Int, notification: Notification): Boolean {
            before = system.activeNotifications.toList()
            return inner.showNotification(tag, id, notification)
        }

        override fun cancelNotification(tag: String?, id: Int) {
            before = system.activeNotifications.toList()
            cancelled += tag
            inner.cancelNotification(tag, id)
        }
    }

    private val shade = LaggingShade(system, DefaultNotificationDisplayer(context, NotificationManagerCompat.from(context)))

    private fun laggingPresenter() = createSpiralNotificationPresenter(context, displayer = shade, activeNotifications = shade)

    private fun SpiralNotificationPresenter.show(kind: String, id: String, post: String? = null, group: String? = null): Boolean {
        val subject = SpiralPushPayload.Subject(kind, id, reason = null, post = post, group = group, clientSecret = "s")
        val decision = SpiralPushDecision.Show(ALICE, subject, SpiralPushContent.of(subject), nameFrom = null, withActions = false)
        return show(decision, named = null) == SpiralNotificationPresenter.Outcome.Posted
    }

    @Test
    fun `the summary follows what was just posted and cancelled, also when the shade tells it a step late`() {
        val presenter = laggingPresenter()
        presenter.show("feed_like", "p1", group = "d")
        presenter.show("feed_comment", "c1", post = "p2")
        // The second child: its summary, although the shade doesn't list the child yet
        assertThat(tags()).contains(aliceSummary)

        presenter.clear(SessionId(ALICE), SpiralTarget.Post("p1"))
        presenter.clear(SessionId(ALICE), SpiralTarget.Post("p2"))
        // No child left: no summary, not an empty one left or posted again
        assertThat(tags()).isEmpty()
    }

    private val clock = FakeSystemClock(epochMillisResult = 1_000_000)

    /** A shade that hasn't caught up with a burst at all: it tells what it held before it, as a device may for some milliseconds. */
    private fun burstPresenter(shade: () -> List<StatusBarNotification>) =
        createSpiralNotificationPresenter(context, activeNotifications = { shade() }, clock = clock)

    @Test
    fun `two feed pushes milliseconds apart get their summary, although the shade lists neither yet`() {
        val presenter = burstPresenter { emptyList() }
        presenter.show("feed_like", "p1", group = "d")
        clock.epochMillisResult += 5
        presenter.show("feed_comment", "c1", post = "p2")
        assertThat(tags()).contains(aliceSummary)
    }

    @Test
    fun `a child the shade never listed counts only for a moment, and one the person swiped away gives no summary later`() {
        val presenter = burstPresenter { emptyList() }
        presenter.show("feed_like", "p1", group = "d")
        // Long after, the shade still doesn't list it: it was swiped away
        clock.epochMillisResult += 60_000
        presenter.show("feed_comment", "c1", post = "p2")
        assertThat(tags()).doesNotContain(aliceSummary)
    }

    @Test
    fun `a burst's child cancelled before the shade listed it no longer counts`() {
        val presenter = burstPresenter { emptyList() }
        presenter.show("feed_like", "p1", group = "d")
        presenter.withdrawTag("feed_like", "p1", group = "d")
        presenter.show("feed_comment", "c1", post = "p2")
        assertThat(tags()).doesNotContain(aliceSummary)
    }

    private val likeTag = "spiral|$ALICE|feed|like:p1:d"

    @Test
    fun `a child posted, swiped away within the moment, then another posted gives no summary`() {
        val presenter = burstPresenter { emptyList() }
        presenter.show("feed_like", "p1", group = "d")
        presenter.onDismissed(SessionId(ALICE), likeTag)
        clock.epochMillisResult += 5
        presenter.show("feed_comment", "c1", post = "p2")
        assertThat(tags()).doesNotContain(aliceSummary)
    }

    @Test
    fun `a feed child's delete intent is explicit, immutable and its own, and sending it takes the child out of the count`() = runTest {
        val presenter = burstPresenter { emptyList() }
        presenter.show("feed_like", "p1", group = "d")
        presenter.show("feed_notice", "n1")
        val like = system.activeNotifications.single { it.tag == likeTag }.notification.deleteIntent
        val notice = system.activeNotifications.single { it.tag == "spiral|$ALICE|feed_notice|n1" }.notification.deleteIntent
        assertThat(like).isNotNull()
        assertThat(shadowOf(like).isBroadcast).isTrue()
        assertThat(shadowOf(like).flags and PendingIntent.FLAG_IMMUTABLE).isNotEqualTo(0)
        val intent = shadowOf(like).savedIntent
        assertThat(intent.component?.className).isEqualTo(SpiralNotificationDismissReceiver::class.java.name)
        // One per tag: they never collapse into each other
        assertThat(shadowOf(notice).savedIntent.data).isNotEqualTo(intent.data)
        // Both swiped within the moment, then the next post
        val handler = SpiralNotificationDismissHandler(presenter, backgroundScope, testCoroutineDispatchers())
        for (dismissed in listOf(intent, shadowOf(notice).savedIntent)) handler.receive(dismissed) { {} }
        testScheduler.runCurrent()
        presenter.show("feed_comment", "c1", post = "p2")
        assertThat(tags()).doesNotContain(aliceSummary)
    }

    @Test
    fun `a tag the presenter doesn't count, unknown or past its moment, leaves the summary as it is`() {
        val presenter = createSpiralNotificationPresenter(context, clock = clock)
        presenter.show("feed_like", "p1", group = "d")
        presenter.show("feed_comment", "c1", post = "p2")
        assertThat(tags()).contains(aliceSummary)
        presenter.onDismissed(SessionId(ALICE), "spiral|$ALICE|feed|like:unknown")
        // Listed by the shade, so no longer counted as just posted
        presenter.onDismissed(SessionId(ALICE), likeTag)
        presenter.onDismissed(SessionId("@bob:spiral.md"), likeTag)
        assertThat(tags()).contains(aliceSummary)
    }

    @Test
    fun `an approval and a verification carry no delete intent, they are in no group`() {
        show(ALICE, "approval", "a1")
        show(ALICE, "verification", "v1")
        assertThat(system.activeNotifications.map { it.notification.deleteIntent }).containsExactly(null, null)
    }

    @Test
    fun `two tags of the same hash keep two delete intents`() {
        val factory = SpiralIntentFactory(context) { _, _ -> Intent() }
        val first = "spiral|$ALICE|feed|Aa"
        val second = "spiral|$ALICE|feed|BB"
        assertThat(first.hashCode()).isEqualTo(second.hashCode())
        val one = factory.dismissed(SessionId(ALICE), first)
        val two = factory.dismissed(SessionId(ALICE), second)
        assertThat(one).isNotEqualTo(two)
        assertThat(shadowOf(one).savedIntent.getStringExtra(SpiralIntentFactory.EXTRA_TAG)).isEqualTo(first)
        assertThat(shadowOf(two).savedIntent.getStringExtra(SpiralIntentFactory.EXTRA_TAG)).isEqualTo(second)
    }

    private fun SpiralNotificationPresenter.withdrawTag(kind: String, id: String, post: String? = null, group: String? = null) {
        val subject = SpiralPushPayload.Subject(kind, id, reason = null, post = post, group = group, clientSecret = "s")
        withdraw(SpiralPushDecision.Show(ALICE, subject, SpiralPushContent.of(subject), nameFrom = null, withActions = false))
    }

    @Test
    fun `the activity clears its children and the summary goes with them, never as one of them`() {
        val presenter = laggingPresenter()
        presenter.show("feed_like", "p1", group = "d")
        presenter.show("feed_reply", "c2", post = "p1")
        presenter.show("feed_notice", "n1")
        presenter.show("feed_notice", "n2")
        presenter.clear(SessionId(ALICE), SpiralTarget.Activity)
        // Two notices stay, and their summary with them, never taken away and posted again
        assertThat(tags()).containsExactly("spiral|$ALICE|feed_notice|n1", "spiral|$ALICE|feed_notice|n2", aliceSummary)
        assertThat(shade.cancelled).doesNotContain(aliceSummary)
        presenter.clear(SessionId(ALICE), SpiralTarget.Notices)
        assertThat(tags()).isEmpty()
    }
}
