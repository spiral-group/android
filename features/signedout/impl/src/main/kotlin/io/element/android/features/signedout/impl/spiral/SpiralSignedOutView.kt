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
import androidx.compose.ui.input.pointer.pointerInput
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
 * The server signed this device out: from another device or the web, or the account was deleted there (1.0.5, iOS Q9). Element's
 * signed-out page with Spiral's title and one body (operator, 2026-12-20) for Element's subtitle and its three reasons, which name causes
 * a Spiral account doesn't have. Shown only for a session whose token the server refused: a sign-out the person asked for removes its
 * session without one, and a deletion this device started has [SpiralAccountDeletedView]. One exception shows this page for such a
 * deletion: an auth error later than A16-5's 3 s finds the deletion's mark cleared; the body names a deletion among its causes.
 */
@Composable
fun SpiralSignedOutView(
    state: SignedOutState,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = { state.eventSink(SignedOutEvent.Submit) })
    HeaderFooterPage(
        modifier = modifier
            .fillMaxSize()
            // Drawn over every other screen of the app, as Element's: the background behind the system bars too, and no touch reaches
            // the screens underneath
            .background(ElementTheme.colors.bgCanvasDefault)
            .pointerInput(Unit) {}
            .systemBarsPadding()
            .imePadding(),
        isScrollable = true,
        header = {
            IconTitleSubtitleMolecule(
                modifier = Modifier.padding(top = 60.dp, bottom = 12.dp),
                title = stringResource(SpiralStrings.screen_signed_out_title_spiral),
                subTitle = stringResource(SpiralStrings.screen_signed_out_content_spiral),
                iconStyle = BigIcon.Style.Default(vectorIcon = CompoundIcons.Devices()),
            )
        },
        content = {
            // Its own height, not the page's
            Column(modifier = Modifier.padding(top = 8.dp)) {
                AccountInfoCard(AccountInfoCardState(matrixUser = state.signedOutMatrixUser, mode = AccountInfoCardMode.Simple))
            }
        },
        footer = {
            val isRemovingSession = state.submitAction.isLoading()
            ButtonColumnMolecule {
                Button(
                    text = stringResource(CommonStrings.action_ok),
                    onClick = { state.eventSink(SignedOutEvent.Submit) },
                    enabled = !isRemovingSession,
                    showProgress = isRemovingSession,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

@PreviewsDayNight
@Composable
internal fun SpiralSignedOutViewPreview(@PreviewParameter(SignedOutStatePreviewParam::class) state: SignedOutState) = ElementPreview {
    SpiralSignedOutView(state = state)
}
