/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.zacsweers.metro.Inject
import io.element.android.features.enterprise.api.SessionEnterpriseService
import io.element.android.features.spiralaccount.impl.owner.DeviceOwnerCheckProvider
import io.element.android.features.spiralaccount.impl.owner.IdentityPageOpenerProvider
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.indicator.api.IndicatorService
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.verification.SessionVerificationService
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.account.SignInMethods
import kotlinx.coroutines.launch

@Immutable
data class SecurityState(
    val methods: SignInMethods,
    /** The account page's address, for Devices; null hides the row. */
    val devicesUrl: String?,
    val showEncryption: Boolean,
    val encryptionNeedsSetUp: Boolean,
    /** A phrase flow waiting for its Continue. */
    val confirming: IdentityFlow?,
    /** A flow is open: no row starts another. */
    val isFlowOpen: Boolean,
    val eventSink: (SecurityEvent) -> Unit,
) {
    /** The sign-in footer: today's words unless the account is known to have no phrase, so a pending or failed read never claims none. */
    @StringRes
    val signInFooter: Int = if (methods.phraseRow == SignInMethods.PhraseRow.Add) {
        SpiralStrings.screen_security_sign_in_footer_no_phrase
    } else {
        SpiralStrings.screen_security_sign_in_footer
    }
}

sealed interface SecurityEvent {
    /** A row of the sign-in section: the phrase asks first, Apple and Google start at once. */
    data class Start(val flow: IdentityFlow) : SecurityEvent
    data object Continue : SecurityEvent
    data object Dismiss : SecurityEvent
}

/** Security (W10 § 8.2): sign-in, messages, this device. */
@Inject
class SecurityPresenter(
    private val store: SignInMethodsStore,
    private val runner: IdentityFlowRunner,
    private val ownerCheckProvider: DeviceOwnerCheckProvider,
    private val openerProvider: IdentityPageOpenerProvider,
    private val matrixClient: MatrixClient,
    private val sessionVerificationService: SessionVerificationService,
    private val indicatorService: IndicatorService,
    private val sessionEnterpriseService: SessionEnterpriseService,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Presenter<SecurityState> {
    @Composable
    override fun present(): SecurityState {
        val scope = rememberCoroutineScope()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val ui = IdentityFlowUi(
            lifecycle = remember(lifecycle) { lifecycle.currentStateFlow },
            ownerCheck = ownerCheckProvider.rememberDeviceOwnerCheck(),
            opener = openerProvider.rememberIdentityPageOpener(),
        )
        val methods by store.value.collectAsState()
        // Read on opening; after every flow the flow's own coroutine reads again
        LaunchedEffect(Unit) { store.refresh() }
        val devicesUrl by produceState<String?>(initialValue = null) {
            value = matrixClient.getAccountManagementUrl(null).getOrNull()?.let { sessionEnterpriseService.tweakMasUrl(it) }
        }
        val canVerifyUserSession by sessionVerificationService.needsSessionVerification.collectAsState(false)
        val encryptionNeedsSetUp by indicatorService.showSettingChatBackupIndicator()
        // The dialog is gone after a recreation, as every dialog (W10 § 1 rule 14)
        var confirming by remember { mutableStateOf<IdentityFlow?>(null) }
        // Forgotten with the screen, as the flow itself is
        var isFlowOpen by remember { mutableStateOf(false) }

        fun start(flow: IdentityFlow) {
            isFlowOpen = true
            scope.launch {
                val end = runner.run(flow, reason = flow.authReason(), ui = ui)
                isFlowOpen = false
                if (end == null) return@launch
                // What doesn't depend on the re-read is said at once, so a slow network neither delays nor loses it
                val waitsForRead = flow.waitsForRead(end)
                if (!waitsForRead) flow.snackbarFor(end)?.let { snackbarDispatcher.post(SnackbarMessage(it)) }
                // Re-read after every flow, whatever its end; a provider's «added» or «taken» waits for it, as any app can send the return
                val read = if (store.refresh()) store.value.value else null
                if (waitsForRead) flow.confirmedSnackbarFor(end, read)?.let { snackbarDispatcher.post(SnackbarMessage(it)) }
            }
        }

        fun handle(event: SecurityEvent) {
            when (event) {
                is SecurityEvent.Start -> {
                    if (isFlowOpen) return
                    when (event.flow) {
                        IdentityFlow.NewPhrase,
                        IdentityFlow.AddPhrase -> confirming = event.flow
                        IdentityFlow.AddApple,
                        IdentityFlow.AddGoogle -> start(event.flow)
                    }
                }
                SecurityEvent.Continue -> {
                    val flow = confirming ?: return
                    confirming = null
                    if (!isFlowOpen) start(flow)
                }
                SecurityEvent.Dismiss -> confirming = null
            }
        }

        return SecurityState(
            methods = methods,
            devicesUrl = devicesUrl,
            showEncryption = !canVerifyUserSession,
            encryptionNeedsSetUp = encryptionNeedsSetUp,
            confirming = confirming,
            isFlowOpen = isFlowOpen,
            eventSink = ::handle,
        )
    }
}

@StringRes
internal fun IdentityFlow.authReason(): Int = when (this) {
    IdentityFlow.NewPhrase -> SpiralStrings.screen_settings_new_phrase_auth_reason
    IdentityFlow.AddPhrase -> SpiralStrings.screen_settings_add_phrase_auth_reason
    IdentityFlow.AddApple -> SpiralStrings.screen_settings_apple_auth_reason
    IdentityFlow.AddGoogle -> SpiralStrings.screen_settings_google_auth_reason
}

/** A provider's «added» or «taken»: the only words that wait for the re-read ([confirmedSnackbarFor]). */
internal fun IdentityFlow.waitsForRead(end: IdentityFlowEnd): Boolean =
    (this == IdentityFlow.AddApple || this == IdentityFlow.AddGoogle) && (end == IdentityFlowEnd.Linked || end == IdentityFlowEnd.Taken)

/**
 * The snackbar of [end] once the sign-in methods were re-read ([read], null when the read failed). Any app can send a provider's return,
 * so «added» shows only when the read says the provider is linked, and «taken» only when it says it isn't; otherwise nothing.
 */
@StringRes
internal fun IdentityFlow.confirmedSnackbarFor(end: IdentityFlowEnd, read: SignInMethods?): Int? {
    val linked = when (this) {
        IdentityFlow.AddApple -> read?.apple
        IdentityFlow.AddGoogle -> read?.google
        IdentityFlow.NewPhrase,
        IdentityFlow.AddPhrase -> return snackbarFor(end)
    }
    return when (end) {
        IdentityFlowEnd.Linked -> snackbarFor(end).takeIf { linked == true }
        IdentityFlowEnd.Taken -> snackbarFor(end).takeIf { linked == false }
        else -> snackbarFor(end)
    }
}

/** W10 § 8.2's table; a cancel says nothing. */
@StringRes
internal fun IdentityFlow.snackbarFor(end: IdentityFlowEnd): Int? = when (end) {
    IdentityFlowEnd.Changed -> if (this ==
        IdentityFlow.AddPhrase) {
            SpiralStrings.screen_settings_add_phrase_done
        } else {
            SpiralStrings.screen_settings_new_phrase_done
        }
    IdentityFlowEnd.Linked -> if (this == IdentityFlow.AddGoogle) SpiralStrings.screen_settings_google_linked else SpiralStrings.screen_settings_apple_linked
    IdentityFlowEnd.Taken -> if (this == IdentityFlow.AddGoogle) SpiralStrings.screen_settings_google_taken else SpiralStrings.screen_settings_apple_taken
    IdentityFlowEnd.NoDeviceCredential -> if (this == IdentityFlow.AddApple || this == IdentityFlow.AddGoogle) {
        SpiralStrings.screen_settings_sign_in_passcode_required
    } else {
        SpiralStrings.screen_settings_new_phrase_passcode_required
    }
    IdentityFlowEnd.Failed -> when (this) {
        IdentityFlow.NewPhrase -> SpiralStrings.screen_settings_new_phrase_failed
        IdentityFlow.AddPhrase -> SpiralStrings.screen_settings_add_phrase_failed
        IdentityFlow.AddApple -> SpiralStrings.screen_settings_apple_failed
        IdentityFlow.AddGoogle -> SpiralStrings.screen_settings_google_failed
    }
    IdentityFlowEnd.Cancelled -> null
}
