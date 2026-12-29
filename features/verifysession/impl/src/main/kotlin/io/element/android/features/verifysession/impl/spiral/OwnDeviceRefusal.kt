/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.verifysession.impl.spiral

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.TopAppBarDefaults.topAppBarColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import dev.zacsweers.metro.Inject
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.enterprise.api.SessionEnterpriseService
import io.element.android.features.verifysession.impl.ui.VerificationBottomMenu
import io.element.android.libraries.androidutils.browser.openUrlInChromeCustomTab
import io.element.android.libraries.designsystem.atomic.molecules.IconTitleSubtitleMolecule
import io.element.android.libraries.designsystem.atomic.pages.HeaderFooterPage
import io.element.android.libraries.designsystem.components.BigIcon
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.verification.SpiralVerificationFailure
import io.element.android.libraries.matrix.api.verification.SessionVerificationService
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * Verifying another person failed over a device of one's own that isn't confirmed: nothing about the other person, so Element's words about
 * a declined request would be untrue.
 *
 * @property devicesUrl the account's page with its devices, as Security has it; null where the server has none, or it couldn't be read
 */
data class OwnDeviceRefusal(val devicesUrl: String?)

class OwnDeviceRefusalPresenter @Inject constructor(
    private val sessionVerificationService: SessionVerificationService,
    private val matrixClient: MatrixClient,
    private val sessionEnterpriseService: SessionEnterpriseService,
) {
    /**
     * [isOfPerson]: another person is verified, not a session of one's own, which sends nothing encrypted. The page's address is asked for
     * before anything fails, so that its button is there with the words.
     */
    @Composable
    fun present(isOfPerson: Boolean, hasFailed: Boolean): OwnDeviceRefusal? {
        if (!isOfPerson) return null
        val devicesUrl by produceState<String?>(null) {
            value = matrixClient.getAccountManagementUrl(null).getOrNull()?.let { sessionEnterpriseService.tweakMasUrl(it) }
        }
        // Set before the state it is the reason of, and kept until the next attempt
        val isRefused = remember(hasFailed) { hasFailed && sessionVerificationService.spiralFailure == SpiralVerificationFailure.OwnDevicesUnconfirmed }
        return if (isRefused) OwnDeviceRefusal(devicesUrl) else null
    }
}

/** Opens the account's page with its devices over the verification's. */
@Composable
internal fun rememberOpenDevices(): (String) -> Unit {
    val activity = LocalActivity.current
    val isDark = !ElementTheme.isLightTheme
    return remember(activity, isDark) { { url -> activity?.openUrlInChromeCustomTab(null, isDark, url) } }
}

/** In the place of Element's page of a failed verification, for both the one who asked and the one who was asked. */
@Composable
internal fun OwnDeviceRefusalView(
    refusal: OwnDeviceRefusal,
    onOpenDevices: (String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onDone)
    HeaderFooterPage(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { BackButton(onClick = onDone) },
                colors = topAppBarColors(containerColor = Color.Transparent),
            )
        },
        header = {
            IconTitleSubtitleMolecule(
                modifier = Modifier
                    .padding(bottom = 16.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                iconStyle = BigIcon.Style.AlertSolid,
                title = stringResource(CommonStrings.common_verification_failed),
                subTitle = stringResource(SpiralStrings.screen_session_verification_own_device_not_verified),
            )
        },
        footer = {
            VerificationBottomMenu {
                if (refusal.devicesUrl != null) {
                    WrappingButton(
                        text = stringResource(SpiralStrings.screen_settings_devices_title),
                        onClick = { onOpenDevices(refusal.devicesUrl) },
                    )
                    TextButton(modifier = Modifier.fillMaxWidth(), text = stringResource(CommonStrings.action_done), onClick = onDone)
                } else {
                    Button(modifier = Modifier.fillMaxWidth(), text = stringResource(CommonStrings.action_done), onClick = onDone)
                }
            }
        },
        isScrollable = true,
    )
}

/** The primary button's look; Element's has one line, and would cut these words at 200 % text. */
@Composable
private fun WrappingButton(text: String, onClick: () -> Unit) {
    Text(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(ElementTheme.colors.bgActionPrimaryRest)
            .clickable(role = Role.Button, onClick = onClick)
            .wrapContentHeight(Alignment.CenterVertically)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        text = text,
        style = ElementTheme.typography.fontBodyLgMedium,
        color = ElementTheme.colors.textOnSolidPrimary,
        textAlign = TextAlign.Center,
    )
}

internal class OwnDeviceRefusalPreviewParam : PreviewParameterProvider<OwnDeviceRefusal> {
    override val values = sequenceOf(OwnDeviceRefusal(devicesUrl = "https://account.example.org"), OwnDeviceRefusal(devicesUrl = null))
}

@PreviewsDayNight
@Composable
internal fun OwnDeviceRefusalViewPreview(@PreviewParameter(OwnDeviceRefusalPreviewParam::class) refusal: OwnDeviceRefusal) = ElementPreview {
    OwnDeviceRefusalView(refusal, onOpenDevices = {}, onDone = {})
}
