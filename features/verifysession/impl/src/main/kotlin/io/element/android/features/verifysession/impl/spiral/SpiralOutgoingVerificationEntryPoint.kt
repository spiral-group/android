/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.verifysession.impl.spiral

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.verifysession.api.OutgoingVerificationEntryPoint
import io.element.android.features.verifysession.impl.outgoing.DefaultOutgoingVerificationEntryPoint
import io.element.android.libraries.matrix.api.verification.VerificationRequest
import io.element.android.libraries.spiralrules.people.SpiralAgentId

/**
 * Every verification this device starts comes through here: a person's from their profile and from a room member's page, and this
 * device's own. An agent's is refused, whoever asks: nobody is at its other end to compare the emoji (operator, 2026-12-22).
 */
@ContributesBinding(AppScope::class, replaces = [DefaultOutgoingVerificationEntryPoint::class])
class SpiralOutgoingVerificationEntryPoint : OutgoingVerificationEntryPoint {
    private val verification = DefaultOutgoingVerificationEntryPoint()

    override fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        params: OutgoingVerificationEntryPoint.Params,
        callback: OutgoingVerificationEntryPoint.Callback,
    ): Node {
        val userId = (params.verificationRequest as? VerificationRequest.Outgoing.User)?.userId
        return if (userId != null && SpiralAgentId.kind(userId.value) != null) {
            RefusedVerificationNode(buildContext)
        } else {
            verification.createNode(parentNode, buildContext, params, callback)
        }
    }
}

/** Draws nothing, asks nobody and goes back to the page it was opened from. */
internal class RefusedVerificationNode(buildContext: BuildContext) : Node(buildContext) {
    @Composable
    override fun View(modifier: Modifier) {
        LaunchedEffect(Unit) { navigateUp() }
    }
}
