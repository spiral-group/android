/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.agecheck.api.AgeClosedEntryPoint.AccountPage
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.Spark
import io.element.android.libraries.designsystem.spiral.SpiralFirstRunPage
import io.element.android.libraries.designsystem.spiral.SpiralLaunchContentReady
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.age.SpiralAgeClosedReason
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * The closed app (age-signal-check.md §§ 3, 11; sketch A): Spark with the shield, why, and «Check again» or «Share». What an account can
 * still do is on the refused screen itself, and behind «Data and account» while the age isn't known. Back leaves the app: nothing is under
 * this screen.
 */
@Composable
fun AgeClosedView(
    state: AgeClosedState,
    onAccountPageClick: (SessionId, AccountPage) -> Unit,
    onSignInClick: () -> Unit,
    onOpenStoreClick: () -> Unit,
    onSupportClick: () -> Unit,
    onDeveloperSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Held while the root opens the app, so that the screen it leaves doesn't change on its way out
    var lastReason by remember { mutableStateOf(state.reason) }
    if (state.reason != null) lastReason = state.reason
    val reason = lastReason ?: return
    val accounts = state.accounts
    SpiralLaunchContentReady(isReady = accounts != null)
    if (state.areAccountsShown && reason != SpiralAgeClosedReason.Refused && !accounts.isNullOrEmpty()) {
        AgeClosedAccounts(
            accounts = accounts,
            onAccountPageClick = onAccountPageClick,
            onBackClick = { state.eventSink(AgeClosedEvent.HideAccounts) },
            modifier = modifier,
        )
        return
    }
    if (state.isAgeUnknown) {
        ConfirmationDialog(
            content = stringResource(SpiralStrings.screen_age_check_failed),
            submitText = stringResource(SpiralStrings.screen_age_check_try_again),
            onSubmitClick = { state.eventSink(AgeClosedEvent.CheckAgain) },
            onDismiss = { state.eventSink(AgeClosedEvent.ClearError) },
        )
    }
    Box(modifier = modifier) {
        when (reason) {
            SpiralAgeClosedReason.Refused -> AccountsPage(state, onAccountPageClick, onSignInClick)
            SpiralAgeClosedReason.NotShared -> CheckPage(state, onSignInClick)
            SpiralAgeClosedReason.VerificationNeeded -> StorePage(state, onOpenStoreClick, onSignInClick)
        }
        if (state.showDeveloperSettings) {
            IconButton(
                onClick = onDeveloperSettingsClick,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .systemBarsPadding()
                    .testTag(TestTags.spiralClosedDeveloperSettings),
            ) {
                Icon(imageVector = CompoundIcons.Settings(), contentDescription = stringResource(CommonStrings.common_developer_options))
            }
        }
    }
    if (state.isSourceShown && reason == SpiralAgeClosedReason.Refused) {
        SourceSheet(
            onSupportClick = onSupportClick,
            onDismiss = { state.eventSink(AgeClosedEvent.HideSource) },
        )
    }
}

@Composable
private fun AccountsPage(
    state: AgeClosedState,
    onAccountPageClick: (SessionId, AccountPage) -> Unit,
    onSignInClick: () -> Unit,
) {
    SpiralFirstRunPage(
        spark = Spark.Shield,
        sparkScale = SPARK_SCALE,
        title = stringResource(SpiralStrings.screen_age_check_closed_title),
        content = {
            Message(stringResource(SpiralStrings.screen_age_check_closed_message))
            Spacer(modifier = Modifier.height(24.dp))
            CheckAgainButton(state)
            AgeClosedButton(
                text = stringResource(SpiralStrings.screen_age_check_source_title),
                isText = true,
                onClick = { state.eventSink(AgeClosedEvent.ShowSource) },
                textColor = ElementTheme.colors.textActionAccent,
                modifier = Modifier.testTag(TestTags.spiralClosedSource),
            )
            Spacer(modifier = Modifier.height(16.dp))
            val accounts = state.accounts ?: return@SpiralFirstRunPage
            if (accounts.isEmpty()) {
                SignInCard(onSignInClick)
            } else {
                AccountCards(accounts, onAccountPageClick)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(SpiralStrings.screen_age_check_account_kept),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        },
        buttons = {},
    )
}

@Composable
private fun CheckPage(state: AgeClosedState, onSignInClick: () -> Unit) {
    SpiralFirstRunPage(
        spark = Spark.Shield,
        sparkScale = SPARK_SCALE,
        title = stringResource(SpiralStrings.screen_age_check_share_title),
        content = {
            Message(stringResource(SpiralStrings.screen_age_check_share_message))
            Spacer(modifier = Modifier.height(16.dp))
            Message(stringResource(SpiralStrings.screen_age_check_share_supervised))
        },
        buttons = {
            AgeClosedButton(
                text = stringResource(CommonStrings.action_share),
                onClick = { state.eventSink(AgeClosedEvent.CheckAgain) },
                isWaiting = state.isChecking,
                modifier = Modifier.testTag(TestTags.spiralClosedCheckAgain),
            )
            AccountsButton(state, onSignInClick)
        },
    )
}

@Composable
private fun StorePage(state: AgeClosedState, onOpenStoreClick: () -> Unit, onSignInClick: () -> Unit) {
    SpiralFirstRunPage(
        spark = Spark.Shield,
        sparkScale = SPARK_SCALE,
        title = stringResource(SpiralStrings.screen_age_check_verify_title),
        content = { Message(stringResource(SpiralStrings.screen_age_check_verify_message)) },
        buttons = {
            AgeClosedButton(
                text = stringResource(SpiralStrings.screen_age_check_open_store),
                onClick = onOpenStoreClick,
                modifier = Modifier.testTag(TestTags.spiralClosedOpenStore),
            )
            AgeClosedButton(
                text = stringResource(SpiralStrings.screen_age_check_again),
                isText = true,
                onClick = { state.eventSink(AgeClosedEvent.CheckAgain) },
                isWaiting = state.isChecking,
                modifier = Modifier.testTag(TestTags.spiralClosedCheckAgain),
            )
            AccountsButton(state, onSignInClick)
        },
    )
}

@Composable
private fun Message(text: String) {
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun CheckAgainButton(state: AgeClosedState) {
    AgeClosedButton(
        text = stringResource(SpiralStrings.screen_age_check_again),
        onClick = { state.eventSink(AgeClosedEvent.CheckAgain) },
        isWaiting = state.isChecking,
        modifier = Modifier.testTag(TestTags.spiralClosedCheckAgain),
    )
}

/** «Data and account», or the way in to them on a phone without an account. */
@Composable
private fun AccountsButton(state: AgeClosedState, onSignInClick: () -> Unit) {
    val hasNoAccount = state.accounts?.isEmpty() == true
    AgeClosedButton(
        text = stringResource(if (hasNoAccount) SpiralStrings.screen_age_check_sign_in else SpiralStrings.screen_age_check_data_and_account),
        isText = true,
        onClick = { if (hasNoAccount) onSignInClick() else state.eventSink(AgeClosedEvent.ShowAccounts) },
        modifier = Modifier.testTag(if (hasNoAccount) TestTags.spiralClosedSignIn else TestTags.spiralClosedAccounts),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgeClosedAccounts(
    accounts: ImmutableList<ClosedAccount>,
    onAccountPageClick: (SessionId, AccountPage) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBackClick)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(onClick = onBackClick) },
                titleStr = stringResource(SpiralStrings.screen_age_check_data_and_account),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .spiralReadableWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            AccountCards(accounts, onAccountPageClick)
        }
    }
}

/** One card for each account, under its name when there are several. */
@Composable
private fun AccountCards(accounts: ImmutableList<ClosedAccount>, onAccountPageClick: (SessionId, AccountPage) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        accounts.forEach { account ->
            Column {
                if (accounts.size > 1) {
                    Text(
                        text = account.name,
                        style = ElementTheme.typography.fontBodyMdMedium,
                        color = ElementTheme.colors.textPrimary,
                        modifier = Modifier
                            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                            .semantics { heading() },
                    )
                }
                ActionCard {
                    ActionRow(
                        text = stringResource(SpiralStrings.screen_your_data_export_account),
                        onClick = { onAccountPageClick(account.sessionId, AccountPage.ExportData) },
                        modifier = Modifier.testTag(TestTags.spiralClosedExport),
                    )
                    RowDivider()
                    ActionRow(
                        text = stringResource(SpiralStrings.screen_signout_preference_item_spiral),
                        onClick = { onAccountPageClick(account.sessionId, AccountPage.SignOut) },
                        modifier = Modifier.testTag(TestTags.spiralClosedSignOut),
                    )
                    RowDivider()
                    ActionRow(
                        text = stringResource(SpiralStrings.screen_age_check_delete_account),
                        color = ElementTheme.colors.textCriticalPrimary,
                        onClick = { onAccountPageClick(account.sessionId, AccountPage.DeleteAccount) },
                        modifier = Modifier.testTag(TestTags.spiralClosedDelete),
                    )
                }
            }
        }
    }
}

@Composable
private fun SignInCard(onSignInClick: () -> Unit) {
    ActionCard {
        ActionRow(
            text = stringResource(SpiralStrings.screen_age_check_sign_in),
            onClick = onSignInClick,
            modifier = Modifier.testTag(TestTags.spiralClosedSignIn),
        )
    }
}

@Composable
private fun ActionCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(SpiralRadius.block))
            .background(ElementTheme.colors.bgSubtleSecondary),
        content = content,
    )
}

@Composable
private fun ActionRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = ElementTheme.colors.textPrimary,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text = text, style = ElementTheme.typography.fontBodyLgRegular, color = color)
    }
}

@Composable
private fun RowDivider() {
    // The primary one: the secondary has the card's own colour
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = ElementTheme.colors.separatorPrimary)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceSheet(onSupportClick: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, scrollable = true) {
        AgeClosedSource(onSupportClick)
    }
}

/** Whose word the age range is. It says nowhere how to change one: a law forbids an app to prompt that (age-signal-check.md). */
@Composable
private fun AgeClosedSource(onSupportClick: () -> Unit) {
    Column(modifier = Modifier.padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 32.dp)) {
        Text(
            text = stringResource(SpiralStrings.screen_age_check_source_title),
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(modifier = Modifier.height(12.dp))
        val message = stringResource(SpiralStrings.screen_age_check_source_message)
        val linkColor = ElementTheme.colors.textActionAccent
        val currentOnSupportClick by rememberUpdatedState(onSupportClick)
        Text(
            text = remember(message, linkColor) { withSupportLink(message, linkColor) { currentOnSupportClick() } },
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textPrimary,
        )
    }
}

private fun withSupportLink(message: String, color: Color, onClick: () -> Unit): AnnotatedString = buildAnnotatedString {
    append(message)
    val start = message.indexOf(SUPPORT)
    if (start >= 0) {
        addLink(
            LinkAnnotation.Clickable(SUPPORT, TextLinkStyles(SpanStyle(color = color, fontWeight = FontWeight.Medium))) { onClick() },
            start = start,
            end = start + SUPPORT.length,
        )
    }
}

/** Its name, the same in every language. */
private const val SUPPORT = "Spiral Support"

/** As on the first run's question about AI, so that the two look alike. */
private const val SPARK_SCALE = 0.55f

@Composable
private fun PreviewAgeClosedView(state: AgeClosedState) = AgeClosedView(
    state = state,
    onAccountPageClick = { _, _ -> },
    onSignInClick = {},
    onOpenStoreClick = {},
    onSupportClick = {},
    onDeveloperSettingsClick = {},
)

@PreviewsDayNight
@Composable
internal fun AgeClosedViewPreview(@PreviewParameter(AgeClosedStatePreviewParam::class) state: AgeClosedState) = ElementPreview {
    PreviewAgeClosedView(state)
}

/** «Data and account» with two accounts. */
@PreviewsDayNight
@Composable
internal fun AgeClosedAccountsPreview() = ElementPreview {
    val state = anAgeClosedState(accountNames = listOf("Olena Kovalenko", "@a.very.long.account.name.of.a.second.account:spiral.md"))
    AgeClosedAccounts(
        accounts = state.accounts.orEmpty().toImmutableList(),
        onAccountPageClick = { _, _ -> },
        onBackClick = {},
    )
}

/** What «Where this comes from» holds. */
@PreviewsDayNight
@Composable
internal fun AgeClosedSourcePreview() = ElementPreview {
    AgeClosedSource(onSupportClick = {})
}
