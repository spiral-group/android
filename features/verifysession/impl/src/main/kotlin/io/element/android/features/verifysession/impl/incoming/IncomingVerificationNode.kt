/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.verifysession.impl.incoming

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.verifysession.api.IncomingVerificationEntryPoint
import io.element.android.features.verifysession.impl.spiral.OwnDeviceRefusalPresenter
import io.element.android.features.verifysession.impl.spiral.OwnDeviceRefusalView
import io.element.android.features.verifysession.impl.spiral.rememberOpenDevices
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.verification.VerificationRequest

@ContributesNode(SessionScope::class)
@AssistedInject
class IncomingVerificationNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: IncomingVerificationPresenter.Factory,
    private val ownDeviceRefusalPresenter: OwnDeviceRefusalPresenter, // AGENT-PLATFORM
) : Node(buildContext, plugins = plugins),
    IncomingVerificationNavigator {
    private val callback: IncomingVerificationEntryPoint.Callback = callback()
    private val presenter = presenterFactory.create(
        verificationRequest = inputs<IncomingVerificationEntryPoint.Params>().verificationRequest,
        navigator = this,
    )

    override fun onFinish() {
        callback.onDone()
    }

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        // AGENT-PLATFORM: a device of one's own has a page of its own, as Element's says something of the other person
        val refusal = ownDeviceRefusalPresenter.present(
            isOfPerson = state.request is VerificationRequest.Incoming.User,
            hasFailed = state.step == IncomingVerificationState.Step.Failure,
        )
        if (refusal != null) {
            OwnDeviceRefusalView(
                refusal = refusal,
                onOpenDevices = rememberOpenDevices(),
                onDone = { state.eventSink(IncomingVerificationViewEvent.GoBack) },
                modifier = modifier,
            )
            return
        }
        IncomingVerificationView(
            state = state,
            modifier = modifier,
        )
    }
}
