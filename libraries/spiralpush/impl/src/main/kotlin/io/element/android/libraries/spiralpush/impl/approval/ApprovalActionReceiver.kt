/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.approval

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Approve and Reject on an approval's notification land here (W5 § 11.1). Not exported: only this app's PendingIntents reach it. It
 * writes the tap and asks for its run; it starts no activity and sends nothing itself.
 */
class ApprovalActionReceiver : BroadcastReceiver() {
    @Inject lateinit var tap: ApprovalActionTap

    @AppCoroutineScope
    @Inject lateinit var appCoroutineScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (!isTap(intent)) return
        context.bindings<ApprovalActionReceiverBindings>().inject(this)
        val pending = goAsync()
        appCoroutineScope.launch { answerTap(intent, { tap.onTap(it) }, pending::finish) }
    }
}

/** Only our own action is a tap. */
internal fun isTap(intent: Intent): Boolean = intent.action == ApprovalActionIntents.ACTION

/** The tap, then [finish], whatever came of it: a failure is logged by its class only, and the broadcast always ends. */
internal suspend fun answerTap(intent: Intent, onTap: suspend (ApprovalActionIntents.Tap) -> Unit, finish: () -> Unit) {
    try {
        runCatchingExceptions { onTap(ApprovalActionIntents.read(intent)) }
            .onFailure { Timber.tag(TAG).e("A tap on an approval failed: ${it.javaClass.simpleName}") }
    } finally {
        finish()
    }
}

@ContributesTo(AppScope::class)
interface ApprovalActionReceiverBindings {
    fun inject(receiver: ApprovalActionReceiver)
}
