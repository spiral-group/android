/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.signedout.impl.spiral

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.signedout.impl.SignedOutEvent
import io.element.android.features.signedout.impl.SignedOutState
import io.element.android.features.signedout.impl.SignedOutStatePreviewParam
import io.element.android.libraries.designsystem.atomic.molecules.ButtonColumnMolecule
import io.element.android.libraries.designsystem.atomic.molecules.IconTitleSubtitleMolecule
import io.element.android.libraries.designsystem.atomic.pages.HeaderFooterPage
import io.element.android.libraries.designsystem.components.BigIcon
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.matrix.ui.components.accountinfo.AccountInfoCard
import io.element.android.libraries.matrix.ui.components.accountinfo.AccountInfoCardMode
import io.element.android.libraries.matrix.ui.components.accountinfo.AccountInfoCardState
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The end of a session whose account this device deleted, when the server's confirmation didn't come but the account's credentials are
 * already gone (A16-5): the last steps finish on the server. Element's signed-out page, with Spiral's words and no list of reasons.
 */
@Composable
fun SpiralAccountDeletedView(
    state: SignedOutState,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = { state.eventSink(SignedOutEvent.Submit) })
    HeaderFooterPage(
        modifier = modifier
            .fillMaxSize()
            // Drawn over the root's splash, as Element's signed-out page: the background behind the system bars too
            .background(ElementTheme.colors.bgCanvasDefault)
            .systemBarsPadding()
            .imePadding(),
        isScrollable = true,
        header = {
            IconTitleSubtitleMolecule(
                modifier = Modifier.padding(top = 60.dp, bottom = 12.dp),
                title = stringResource(SpiralStrings.screen_account_deletion_finishing_title),
                subTitle = stringResource(SpiralStrings.screen_account_deletion_finishing_message),
                iconStyle = BigIcon.Style.Default(vectorIcon = CompoundIcons.Delete()),
            )
        },
        content = {
            // Its own height, not the page's
            Column(modifier = Modifier.padding(top = 8.dp)) {
                AccountInfoCard(AccountInfoCardState(matrixUser = state.signedOutMatrixUser, mode = AccountInfoCardMode.Simple))
            }
        },
        footer = {
            ButtonColumnMolecule {
                Button(
                    text = stringResource(CommonStrings.action_ok),
                    onClick = { state.eventSink(SignedOutEvent.Submit) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

@PreviewsDayNight
@Composable
internal fun SpiralAccountDeletedViewPreview(@PreviewParameter(SignedOutStatePreviewParam::class) state: SignedOutState) = ElementPreview {
    SpiralAccountDeletedView(state = state)
}
