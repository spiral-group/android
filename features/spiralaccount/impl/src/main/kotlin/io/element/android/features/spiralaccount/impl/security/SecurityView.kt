/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.preferences.PreferenceCategory
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralPreferencePage
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.utils.snackbar.LocalSnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.account.SignInMethods
import io.element.android.libraries.ui.strings.CommonStrings

/** Security (W10 § 8.2): sign-in, messages, this device. */
@Composable
fun SecurityView(
    state: SecurityState,
    onBackClick: () -> Unit,
    onOpenDevices: (String) -> Unit,
    onOpenEncryption: () -> Unit,
    onOpenScreenLock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarMessage by LocalSnackbarDispatcher.current.collectSnackbarMessageAsState()
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = snackbarMessage)
    SpiralPreferencePage(
        modifier = modifier,
        onBackClick = onBackClick,
        title = stringResource(CommonStrings.common_security),
        snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.navigationBarsPadding()) },
    ) {
        Column(modifier = Modifier.spiralReadableWidth()) {
            SignInSection(state, onOpenDevices)
            if (state.showEncryption) {
                PreferenceCategory(title = stringResource(SpiralStrings.screen_security_messages_section)) {
                    ListItem(
                        content = { Text(stringResource(SpiralStrings.common_encryption_spiral)) },
                        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Key())),
                        trailingContent = ListItemContent.Badge.takeIf { state.encryptionNeedsSetUp },
                        onClick = onOpenEncryption,
                    )
                    Footer(stringResource(SpiralStrings.screen_security_messages_footer))
                }
            }
            PreferenceCategory(title = stringResource(SpiralStrings.screen_security_this_device_section)) {
                ListItem(
                    content = { Text(stringResource(CommonStrings.common_screen_lock)) },
                    leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Lock())),
                    onClick = onOpenScreenLock,
                )
            }
        }
    }
    state.confirming?.let { flow ->
        ConfirmationDialog(
            title = stringResource(flow.rowTitle()),
            content = stringResource(
                if (flow == IdentityFlow.AddPhrase) SpiralStrings.screen_settings_add_phrase_message else SpiralStrings.screen_settings_new_phrase_message
            ),
            submitText = stringResource(CommonStrings.action_continue),
            onSubmitClick = { state.eventSink(SecurityEvent.Continue) },
            onDismiss = { state.eventSink(SecurityEvent.Dismiss) },
        )
    }
}

@Composable
private fun SignInSection(state: SecurityState, onOpenDevices: (String) -> Unit) {
    PreferenceCategory(title = stringResource(SpiralStrings.screen_security_sign_in_section), showTopDivider = false) {
        // "Add" only when the account is known to have none: the same row, so nothing moves when the read answers
        val phraseFlow = if (state.methods.phraseRow == SignInMethods.PhraseRow.Add) IdentityFlow.AddPhrase else IdentityFlow.NewPhrase
        ListItem(
            content = { Text(stringResource(phraseFlow.rowTitle())) },
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.DevicePasskey())),
            enabled = !state.isFlowOpen,
            onClick = { state.eventSink(SecurityEvent.Start(phraseFlow)) },
        )
        // Only once the server has answered: never a placeholder. Google before Apple, as on Android's sign-in page (google-sign-in § 6)
        ProviderRow(
            row = state.methods.googleRow,
            title = SpiralStrings.screen_settings_google_title,
            connected = SpiralStrings.screen_settings_google_connected,
            flow = IdentityFlow.AddGoogle,
            state = state,
        )
        ProviderRow(
            row = state.methods.appleRow,
            title = SpiralStrings.screen_settings_apple_title,
            connected = SpiralStrings.screen_settings_apple_connected,
            flow = IdentityFlow.AddApple,
            state = state,
        )
        state.devicesUrl?.let { url ->
            ListItem(
                content = { Text(stringResource(SpiralStrings.screen_settings_devices_title)) },
                leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Devices())),
                // Where it leads: a page outside the app
                trailingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.PopOut())),
                onClick = { onOpenDevices(url) },
            )
        }
        SignInFooter(state.signInFooter)
    }
}

/** A linked provider's row: "Connected" beside its name, or "Add …" that starts [flow]; nothing when [row] is null. */
@Composable
private fun ProviderRow(
    row: SignInMethods.ProviderRow?,
    @StringRes title: Int,
    @StringRes connected: Int,
    flow: IdentityFlow,
    state: SecurityState,
) {
    when (row) {
        SignInMethods.ProviderRow.Linked -> {
            val connectedText = stringResource(connected)
            // At large text the value goes under the title instead of being cut beside it (W10 § 1 rule 9)
            val isLargeText = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
            val connectedLine: @Composable () -> Unit = { Text(connectedText) }
            ListItem(
                content = { Text(stringResource(title)) },
                supportingContent = connectedLine.takeIf { isLargeText },
                leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Link())),
                trailingContent = ListItemContent.Text(connectedText).takeUnless { isLargeText },
            )
        }
        SignInMethods.ProviderRow.Add -> ListItem(
            content = { Text(stringResource(flow.rowTitle())) },
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Link())),
            enabled = !state.isFlowOpen,
            onClick = { state.eventSink(SecurityEvent.Start(flow)) },
        )
        null -> Unit
    }
}

/** Both texts hold the footer's space, so its height holds when the read answers; only [shown] is drawn and read out. */
@Composable
private fun SignInFooter(@StringRes shown: Int) {
    Box {
        for (text in SIGN_IN_FOOTERS) {
            Footer(stringResource(text), modifier = Modifier.alpha(0f).clearAndSetSemantics {})
        }
        Footer(stringResource(shown))
    }
}

private val SIGN_IN_FOOTERS = listOf(SpiralStrings.screen_security_sign_in_footer, SpiralStrings.screen_security_sign_in_footer_no_phrase)

@Composable
private fun Footer(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = ElementTheme.typography.fontBodySmRegular,
        color = ElementTheme.colors.textSecondary,
    )
}

private const val LARGE_TEXT_SCALE = 1.5f

private fun IdentityFlow.rowTitle(): Int = when (this) {
    IdentityFlow.NewPhrase -> SpiralStrings.screen_settings_new_phrase_title
    IdentityFlow.AddPhrase -> SpiralStrings.screen_settings_add_phrase_title
    IdentityFlow.AddApple -> SpiralStrings.screen_settings_apple_add_title
    IdentityFlow.AddGoogle -> SpiralStrings.screen_settings_google_add_title
}

internal class SecurityStatePreviewParam : PreviewParameterProvider<SecurityState> {
    override val values = sequenceOf(
        aSecurityState(),
        aSecurityState(
            SignInMethods(phrase = false, apple = true, isAppleAvailable = true, google = true, isGoogleAvailable = true),
            encryptionNeedsSetUp = true,
        ),
        aSecurityState(SignInMethods(phrase = true, apple = false, isAppleAvailable = true, google = false, isGoogleAvailable = true)),
        aSecurityState(SignInMethods(phrase = true, apple = false, isAppleAvailable = false, google = false, isGoogleAvailable = false), devicesUrl = null),
        aSecurityState(confirming = IdentityFlow.NewPhrase),
        aSecurityState(SignInMethods(phrase = false, apple = true, isAppleAvailable = true), confirming = IdentityFlow.AddPhrase),
        aSecurityState(isFlowOpen = true, showEncryption = false),
    )
}

internal fun aSecurityState(
    methods: SignInMethods = SignInMethods.Unknown,
    devicesUrl: String? = "https://account.example.org",
    showEncryption: Boolean = true,
    encryptionNeedsSetUp: Boolean = false,
    confirming: IdentityFlow? = null,
    isFlowOpen: Boolean = false,
) = SecurityState(
    methods = methods,
    devicesUrl = devicesUrl,
    showEncryption = showEncryption,
    encryptionNeedsSetUp = encryptionNeedsSetUp,
    confirming = confirming,
    isFlowOpen = isFlowOpen,
    eventSink = {},
)

@PreviewsDayNight
@Composable
internal fun SecurityViewPreview(@PreviewParameter(SecurityStatePreviewParam::class) state: SecurityState) = ElementPreview {
    SecurityView(state = state, onBackClick = {}, onOpenDevices = {}, onOpenEncryption = {}, onOpenScreenLock = {})
}
