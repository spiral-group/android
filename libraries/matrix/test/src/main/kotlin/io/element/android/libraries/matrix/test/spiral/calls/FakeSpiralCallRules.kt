/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.calls

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRules
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.tests.testutils.lambda.lambdaError

/** Rust's answers as the test gives them; [asked] holds every question, in order. */
class FakeSpiralCallRules(
    private val isMediaUnencryptedLambda: (isCallEncrypted: Boolean, isTrackEncrypted: Boolean) -> Boolean = { _, _ -> lambdaError() },
    private val startRingsLambda: (isAnswer: Boolean, participants: List<UserId>?, ownUserId: UserId) -> Boolean = { _, _, _ -> lambdaError() },
    private val callOfLambda: (Question) -> SpiralCall? = { lambdaError() },
) : SpiralCallRules {
    override fun isMediaUnencrypted(isCallEncrypted: Boolean, isTrackEncrypted: Boolean): Boolean = isMediaUnencryptedLambda(isCallEncrypted, isTrackEncrypted)

    override fun startRings(isAnswer: Boolean, participants: List<UserId>?, ownUserId: UserId): Boolean = startRingsLambda(isAnswer, participants, ownUserId)

    data class Question(
        val sender: UserId,
        val ownUserId: UserId,
        val isDm: Boolean,
        val ringTsMillis: Long,
        val sendFailed: Boolean,
        val content: CallNotifyContent,
    )

    val asked = mutableListOf<Question>()

    override fun callOf(
        sender: UserId,
        ownUserId: UserId,
        isDm: Boolean,
        ringTsMillis: Long,
        sendFailed: Boolean,
        content: CallNotifyContent,
    ): SpiralCall? = Question(sender, ownUserId, isDm, ringTsMillis, sendFailed, content).let { question ->
        asked += question
        callOfLambda(question)
    }
}
