/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.ExistingWorkPolicy
import androidx.work.OutOfQuotaPolicy
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.NotificationDecision
import io.element.android.libraries.workmanager.api.WorkManagerWorkerType
import io.element.android.services.toolbox.impl.strings.AndroidStringProvider
import io.element.android.services.toolbox.test.sdk.FakeBuildVersionSdkIntProvider
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** What the buttons are and send (W1 § 8, W5 § 11.1, § 16 item 4), and the run they ask for (§ 11.2). */
class DefaultApprovalNotificationActionsTest : RobolectricTest() {
    private val context = RuntimeEnvironment.getApplication()

    private fun actions(sdk: Int = Build.VERSION_CODES.S) =
        DefaultApprovalNotificationActions(context, AndroidStringProvider(context.resources), FakeBuildVersionSdkIntProvider(sdk))

    @Test
    fun `Approve and Reject ask for the unlock and send our broadcast, immutable`() {
        val built = actions().build(ALICE, CARD, reason = "first_contact")
        assertThat(built.map { it.title.toString() }).containsExactly("Approve", "Reject").inOrder()
        built.forEach { action ->
            assertThat(action.isAuthenticationRequired).isTrue()
            assertThat(action.remoteInputs).isNull()
            val pending = shadowOf(action.actionIntent)
            assertThat(pending.isBroadcast).isTrue()
            assertThat(pending.isImmutable).isTrue()
            assertThat(pending.savedIntent.component).isEqualTo(ComponentName(context, ApprovalActionReceiver::class.java))
        }
        val taps = built.map { ApprovalActionIntents.read(shadowOf(it.actionIntent).savedIntent) }
        assertThat(taps).containsExactly(
            ApprovalActionIntents.Tap(ALICE.value, CARD, NotificationDecision.Approve),
            ApprovalActionIntents.Tap(ALICE.value, CARD, NotificationDecision.Reject),
        ).inOrder()
    }

    @Test
    fun `no two sessions, cards or decisions share a PendingIntent`() {
        val intents = listOf(
            actions().build(ALICE, CARD, null),
            actions().build(BOB, CARD, null),
            actions().build(ALICE, "another", null),
        ).flatten().map { it.actionIntent }
        assertThat(intents.toSet()).hasSize(6)
        assertThat(intents.map { shadowOf(it).savedIntent.data }.toSet()).hasSize(6)
    }

    @Test
    fun `a block request and Android 11 have no buttons`() {
        assertThat(actions().build(ALICE, CARD, reason = "block_sender")).isEmpty()
        assertThat(actions(sdk = Build.VERSION_CODES.R).build(ALICE, CARD, reason = "first_contact")).isEmpty()
    }

    @Test
    fun `the receiver isn't exported`() {
        val info = context.packageManager.getReceiverInfo(ComponentName(context, ApprovalActionReceiver::class.java), PackageManager.GET_META_DATA)
        assertThat(info.exported).isFalse()
    }

    @Test
    fun `the run is unique per card, kept, untagged by network, never held for one`() {
        val builder = ApprovalActionRequestBuilder(SessionId(ALICE.value), CARD)
        val request = builder.request()
        assertThat(builder.type()).isEqualTo(WorkManagerWorkerType.Unique("spiral-approval-${ALICE.value}-$CARD", ExistingWorkPolicy.KEEP))
        assertThat(request.workSpec.constraints.requiredNetworkType).isEqualTo(androidx.work.NetworkType.NOT_REQUIRED)
        assertThat(request.workSpec.expedited).isTrue()
        assertThat(request.workSpec.outOfQuotaPolicy).isEqualTo(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        assertThat(request.tags).contains("spiral_approval_action-${ALICE.value}")
        assertThat(request.workSpec.input.getString(ApprovalActionWorker.SESSION_ID)).isEqualTo(ALICE.value)
        assertThat(request.workSpec.input.getString(ApprovalActionWorker.APPROVAL_ID)).isEqualTo(CARD)
    }
}
