/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.notifications

import android.Manifest
import android.app.Notification
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.push.impl.notifications.DefaultNotificationDisplayer
import io.element.android.libraries.push.impl.notifications.NotificationDisplayer
import io.element.android.libraries.spiralrules.push.SpiralPushContent
import io.element.android.libraries.spiralrules.push.SpiralPushDecision
import io.element.android.libraries.spiralrules.push.SpiralPushPayload
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

private const val ALICE = "@alice:spiral.md"

/** The dismiss receiver's work: what it takes, when it holds the broadcast, and that a failure stays inside it. */
class SpiralNotificationDismissHandlerTest : RobolectricTest() {
    private val context = RuntimeEnvironment.getApplication()
    private val likeTag = "spiral|$ALICE|feed|like:p1:d"
    private val ours = Intent(SpiralIntentFactory.ACTION_DISMISSED)
        .putExtra(SpiralIntentFactory.EXTRA_SESSION_ID, ALICE)
        .putExtra(SpiralIntentFactory.EXTRA_TAG, likeTag)

    /** How often the receiver went async, and how often it finished. */
    private var asyncs = 0
    private var finishes = 0
    private val goAsync: () -> () -> Unit = {
        asyncs++
        { finishes++ }
    }

    /** Posts and cancels until [isBroken], then throws as a refused notify would. */
    private var isBroken = false
    private var threw = false
    private val displayer = object : NotificationDisplayer by DefaultNotificationDisplayer(context, NotificationManagerCompat.from(context)) {
        override fun showNotification(tag: String?, id: Int, notification: Notification): Boolean {
            if (isBroken) throw SecurityException("refused").also { threw = true }
            return DefaultNotificationDisplayer(context, NotificationManagerCompat.from(context)).showNotification(tag, id, notification)
        }

        override fun cancelNotification(tag: String?, id: Int) {
            if (isBroken) throw SecurityException("refused").also { threw = true }
            DefaultNotificationDisplayer(context, NotificationManagerCompat.from(context)).cancelNotification(tag, id)
        }
    }

    // The shade hasn't caught up: what was just posted is what counts
    private val presenter = createSpiralNotificationPresenter(context, displayer = displayer, activeNotifications = { emptyList() })

    @Before
    fun grant() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun TestScope.handler() = SpiralNotificationDismissHandler(presenter, backgroundScope, testCoroutineDispatchers())

    @Test
    fun `a dismissal of ours holds the broadcast until its work is done`() = runTest {
        handler().receive(ours, goAsync)
        assertThat(asyncs).isEqualTo(1)
        assertThat(finishes).isEqualTo(0)
        testScheduler.runCurrent()
        assertThat(finishes).isEqualTo(1)
    }

    @Test
    fun `a failure in the work stays inside it, and the broadcast still finishes`() = runTest {
        val subject = SpiralPushPayload.Subject("feed_like", "p1", reason = null, post = null, group = "d", clientSecret = "s")
        presenter.show(SpiralPushDecision.Show(ALICE, subject, SpiralPushContent.of(subject), nameFrom = null, withActions = false), named = null)
        // Its dismissal recounts the summary, and taking it away throws
        isBroken = true
        handler().receive(ours, goAsync)
        testScheduler.runCurrent()
        assertThat(threw).isTrue()
        assertThat(finishes).isEqualTo(1)
    }

    @Test
    fun `anything but its own action, with a valid session and a tag of it, never holds the broadcast`() = runTest {
        val handler = handler()
        handler.receive(Intent(ours).setAction("other"), goAsync)
        // A tag of another session
        handler.receive(Intent(ours).putExtra(SpiralIntentFactory.EXTRA_SESSION_ID, "@bob:spiral.md"), goAsync)
        // A session id that isn't one, with a tag that starts as its own would
        handler.receive(
            Intent(ours).putExtra(SpiralIntentFactory.EXTRA_SESSION_ID, "alice").putExtra(SpiralIntentFactory.EXTRA_TAG, "spiral|alice|feed|like:p1:d"),
            goAsync,
        )
        handler.receive(Intent(ours).apply { removeExtra(SpiralIntentFactory.EXTRA_TAG) }, goAsync)
        handler.receive(Intent(ours).apply { removeExtra(SpiralIntentFactory.EXTRA_SESSION_ID) }, goAsync)
        testScheduler.runCurrent()
        assertThat(asyncs).isEqualTo(0)
        handler.receive(ours, goAsync)
        assertThat(asyncs).isEqualTo(1)
    }
}
