/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.verifysession.impl.outgoing

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedInject
import io.element.android.annotations.ContributesNode
import io.element.android.features.verifysession.api.OutgoingVerificationEntryPoint
import io.element.android.features.verifysession.impl.spiral.OwnDeviceRefusalPresenter
import io.element.android.features.verifysession.impl.spiral.OwnDeviceRefusalView
import io.element.android.features.verifysession.impl.spiral.rememberOpenDevices
import io.element.android.libraries.architecture.callback
import io.element.android.libraries.architecture.inputs
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.verification.VerificationRequest

@ContributesNode(SessionScope::class)
@AssistedInject
class OutgoingVerificationNode(
    @Assisted buildContext: BuildContext,
    @Assisted plugins: List<Plugin>,
    presenterFactory: OutgoingVerificationPresenter.Factory,
    private val ownDeviceRefusalPresenter: OwnDeviceRefusalPresenter, // AGENT-PLATFORM
) : Node(buildContext, plugins = plugins) {
    private val callback: OutgoingVerificationEntryPoint.Callback = callback()
    private val inputs = inputs<OutgoingVerificationEntryPoint.Params>()

    private val presenter = presenterFactory.create(
        showDeviceVerifiedScreen = inputs.showDeviceVerifiedScreen,
        verificationRequest = inputs.verificationRequest,
    )

    @Composable
    override fun View(modifier: Modifier) {
        val state = presenter.present()
        // AGENT-PLATFORM: a device of one's own has a page of its own, as Element's says something of the other person
        val refusal = ownDeviceRefusalPresenter.present(
            isOfPerson = inputs.verificationRequest is VerificationRequest.Outgoing.User,
            hasFailed = state.step == OutgoingVerificationState.Step.Canceled,
        )
        if (refusal != null) {
            OwnDeviceRefusalView(
                refusal = refusal,
                onOpenDevices = rememberOpenDevices(),
                onDone = { state.eventSink(OutgoingVerificationViewEvent.Reset) },
                modifier = modifier,
            )
            return
        }
        OutgoingVerificationView(
            state = state,
            modifier = modifier,
            onLearnMoreClick = callback::navigateToLearnMoreAboutEncryption,
            onFinish = callback::onDone,
            onBack = callback::onBack,
        )
    }
}
