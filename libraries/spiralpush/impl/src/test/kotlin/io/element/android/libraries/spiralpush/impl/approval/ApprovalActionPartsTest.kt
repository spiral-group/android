/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ListenableWorker
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.ApprovalDecisions
import io.element.android.libraries.agents.test.FakeApprovalDecisions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.push.impl.notifications.DefaultNotificationDisplayer
import io.element.android.libraries.spiralpush.api.NotificationDecision
import io.element.android.libraries.spiralpush.api.QueuedApprovalAction
import io.element.android.libraries.spiralpush.api.SpiralChannels
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.libraries.spiralpush.impl.notifications.DefaultSpiralActiveNotifications
import io.element.android.libraries.spiralpush.impl.notifications.SpiralIntentFactory
import io.element.android.libraries.spiralpush.impl.notifications.SpiralNotificationTags
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import kotlin.time.Duration.Companion.seconds

/** The pieces around the run: the client, the worker, the shade, the receiver, the report's start, the lock, the card's view. */
class ApprovalActionPartsTest : RobolectricTest() {
    private val context = RuntimeEnvironment.getApplication()
    private val system = context.getSystemService(NotificationManager::class.java)

    @Before
    fun grant() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun clients(provider: MatrixClientProvider, made: MutableList<MatrixClient> = mutableListOf()) =
        DefaultApprovalActionClients(provider) { client ->
            made += client
            FakeApprovalDecisions()
        }

    private fun provider(getOrRestore: suspend (SessionId) -> Result<MatrixClient>) = object : MatrixClientProvider {
        override suspend fun getOrRestore(sessionId: SessionId): Result<MatrixClient> = getOrRestore(sessionId)

        override fun getOrNull(sessionId: SessionId): MatrixClient? = null
    }

    @Test
    fun `no other account's client decides a card, and none that isn't there in 20 s`() = runTest {
        val made = mutableListOf<MatrixClient>()
        val own: ApprovalDecisions? = clients(provider { Result.success(FakeMatrixClient(sessionId = it)) }, made).decisions(ALICE)
        assertThat(own).isNotNull()
        assertThat(made.single().sessionId).isEqualTo(ALICE)

        assertThat(clients(provider { Result.success(FakeMatrixClient(sessionId = BOB)) }).decisions(ALICE)).isNull()
        assertThat(clients(provider { Result.failure(IllegalStateException()) }).decisions(ALICE)).isNull()

        val answer = CompletableDeferred<ApprovalDecisions?>()
        backgroundScope.launch { answer.complete(clients(provider { awaitCancellation() }).decisions(ALICE)) }
        advanceTimeBy(DefaultApprovalActionClients.CLIENT_WAIT - 1.seconds)
        assertThat(answer.isCompleted).isFalse()
        advanceTimeBy(2.seconds)
        runCurrent()
        assertThat(answer.await()).isNull()
    }

    @Test
    fun `the worker succeeds whatever its run did, a failure too, and never asks for a retry`() = runTest {
        val input = workDataOf(ApprovalActionWorker.SESSION_ID to ALICE.value, ApprovalActionWorker.APPROVAL_ID to CARD)
        val ran = mutableListOf<String>()
        assertThat(runApprovalAction(input) { _, id -> ran += id }).isEqualTo(ListenableWorker.Result.success())
        assertThat(runApprovalAction(input) { _, _ -> error("boom") }).isEqualTo(ListenableWorker.Result.success())
        assertThat(runApprovalAction(workDataOf()) { _, id -> ran += id }).isEqualTo(ListenableWorker.Result.success())
        assertThat(ran).containsExactly(CARD)
    }

    private val targets = mutableListOf<SpiralTarget?>()

    private fun shade() = NotificationManagerCompat.from(context).let { manager ->
        DefaultApprovalActionShade(
            context = context,
            displayer = DefaultNotificationDisplayer(context, manager),
            activeNotifications = DefaultSpiralActiveNotifications(manager),
            intentFactory = SpiralIntentFactory(context) { _, target ->
                targets += target
                Intent(context, Activity::class.java).setAction(Intent.ACTION_VIEW)
            },
        )
    }

    private fun shown(tag: String): Notification? = system.activeNotifications.firstOrNull { it.tag == tag }?.notification

    @Test
    fun `a notice stays on the phone, has no buttons, and opens the card only where it can be decided`() {
        val opensCard = setOf(ApprovalNotice.SendFailed, ApprovalNotice.AuthRequired, ApprovalNotice.Failed, ApprovalNotice.Unconfirmed)
        for (notice in ApprovalNotice.entries) {
            targets.clear()
            shade().post(ALICE, CARD, notice)
            val posted = shown(SpiralNotificationTags.approvalResult(ALICE, CARD)) ?: error("$notice not posted")
            assertThat(posted.flags and Notification.FLAG_LOCAL_ONLY).isNotEqualTo(0)
            assertThat(posted.actions).isNull()
            assertThat(posted.channelId).isEqualTo(SpiralChannels.APPROVALS)
            assertThat(targets).containsExactly(if (notice in opensCard) SpiralTarget.Approval(CARD) else null)
        }
    }

    @Test
    fun `the buttons are taken off the approval's own notification, which stays`() {
        val tag = SpiralNotificationTags.approval(ALICE, CARD)
        val opens = android.app.PendingIntent.getActivity(context, 1, Intent(context, Activity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        val withButtons = NotificationCompat.Builder(context, SpiralChannels.APPROVALS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentText("words")
            .setContentIntent(opens)
            .setGroup("a group")
            .setLocalOnly(true)
            .addAction(NotificationCompat.Action(0, "Approve", null))
            .build()
        system.notify(tag, SpiralNotificationTags.NOTIFICATION_ID, withButtons)
        shade().removeButtons(ALICE, CARD)
        val kept = shown(tag) ?: error("gone")
        assertThat(kept.actions).isNull()
        // All else stays: the tap still opens the card, it is in its group, and it stays on the phone
        assertThat(kept.contentIntent).isEqualTo(opens)
        assertThat(kept.group).isEqualTo("a group")
        assertThat(kept.flags and Notification.FLAG_LOCAL_ONLY).isNotEqualTo(0)
    }

    @Test
    fun `the receiver takes only its own action, and always ends the broadcast`() = runTest {
        assertThat(isTap(Intent(ApprovalActionIntents.ACTION))).isTrue()
        assertThat(isTap(Intent("something.else"))).isFalse()
        assertThat(isTap(Intent())).isFalse()

        val intent = ApprovalActionIntents.intent(context, ALICE, CARD, NotificationDecision.Reject)
        var finished = 0
        val taps = mutableListOf<ApprovalActionIntents.Tap>()
        answerTap(intent, { taps += it }, { finished++ })
        answerTap(intent, { error("boom") }, { finished++ })
        assertThat(taps).containsExactly(ApprovalActionIntents.Tap(ALICE.value, CARD, NotificationDecision.Reject))
        assertThat(finished).isEqualTo(2)
    }

    @Test
    fun `the report runs at each foreground only, and is started once`() = runTest {
        val foreground = FakeAppForegroundStateService(initialForegroundValue = false)
        var reports = 0
        val reporter = DefaultApprovalActionReporter(backgroundScope, foreground, aRunner(onReport = { reports++ }), aStore())
        reporter.start()
        reporter.start()
        runCurrent()
        assertThat(reports).isEqualTo(0)
        foreground.givenIsInForeground(true)
        runCurrent()
        foreground.givenIsInForeground(false)
        runCurrent()
        foreground.givenIsInForeground(true)
        runCurrent()
        assertThat(reports).isEqualTo(2)
    }

    @Test
    fun `a phone whose lock can't be read is taken as locked`() {
        assertThat(isLocked(null)).isTrue()
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        shadowOf(keyguard).setIsDeviceLocked(true)
        assertThat(isLocked(keyguard)).isTrue()
        shadowOf(keyguard).setIsDeviceLocked(false)
        assertThat(isLocked(keyguard)).isFalse()
    }

    @Test
    fun `the card sees each tap with whether a run holds it, and its settle goes to the report`() = runTest {
        val store = aStore()
        store.putUnlessSending(anEntry())
        store.markSending(ALICE, CARD)
        val settled = mutableListOf<String>()
        val runner = aRunner(onReportOne = { settled += it })
        val queue = DefaultApprovalActionQueue(store, runner)
        val unheld = QueuedApprovalAction(NotificationDecision.Approve, isSending = true, isRunning = false)
        assertThat(queue.actions(ALICE).first()).containsExactly(CARD, unheld)
        runner.claims.value = setOf(claimKey(ALICE, CARD))
        assertThat(queue.actions(ALICE).first()).containsExactly(CARD, unheld.copy(isRunning = true))
        queue.settleUnheld(ALICE, CARD)
        assertThat(settled).containsExactly(CARD)
    }
}

private class FakeApprovalActionRunner(
    private val onReport: () -> Unit,
    private val onReportOne: (String) -> Unit,
) : ApprovalActionRunner {
    val claims = MutableStateFlow<Set<String>>(emptySet())
    override val running: StateFlow<Set<String>> = claims

    override suspend fun run(sessionId: SessionId, approvalId: String) = error("not run here")

    override suspend fun report() = onReport()

    override suspend fun reportOne(sessionId: SessionId, approvalId: String) = onReportOne(approvalId)
}

private fun aRunner(onReport: () -> Unit = {}, onReportOne: (String) -> Unit = {}) = FakeApprovalActionRunner(onReport, onReportOne)
