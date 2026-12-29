/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.shared.spiral

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.startchat.api.AgentChatNotGivenBackException
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.features.userprofile.api.UserProfileEvent
import io.element.android.features.userprofile.api.UserProfileVerificationState
import io.element.android.features.userprofile.api.spiral.AgentBlockRow
import io.element.android.features.userprofile.api.spiral.EraseMemoryState
import io.element.android.features.userprofile.api.spiral.SpiralProfileEvent
import io.element.android.features.userprofile.api.spiral.SpiralProfileState
import io.element.android.features.userprofile.shared.R
import io.element.android.features.userprofile.shared.UserProfileHeaderSection
import io.element.android.features.userprofile.shared.blockuser.BlockUserDialogs
import io.element.android.features.userprofile.shared.blockuser.BlockUserSection
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.async.AsyncActionView
import io.element.android.libraries.designsystem.components.async.AsyncActionViewDefaults
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.ui.components.CreateDmConfirmationBottomSheet
import io.element.android.libraries.matrix.ui.spiral.presenceLine
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * Element's profile page (`UserProfileView`) with Spiral's part (A16-3 § 5.1, W10 § 7.3): an agent's role line, Verify for a
 * person, Block as W10 § 7.4 says, erasing what the person's assistants know of someone, the blocks the agents asked for, and placeholders of the final
 * size while the profile is read. Used by the session's profile and by a room member's.
 */
@Composable
fun SpiralUserProfileView(
    state: SpiralProfileState,
    onShareUser: (() -> Unit)?, // AGENT-PLATFORM: null hides Share
    onOpenDm: (RoomId) -> Unit,
    onStartCall: (RoomId, CallIntent) -> Unit,
    goBack: () -> Unit,
    openAvatarPreview: (username: String, url: String) -> Unit,
    onVerifyClick: (UserId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val profile = state.profile
    LifecycleResumeEffect(Unit) {
        state.eventSink(SpiralProfileEvent.Shown)
        onPauseOrDispose { }
    }
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = profile.snackbarMessage)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(title = { }, navigationIcon = { BackButton(onClick = goBack) })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .verticalScroll(rememberScrollState())
                .spiralReadableWidth(),
        ) {
            UserProfileHeaderSection(
                avatarUrl = profile.avatarUrl,
                userId = profile.userId,
                userName = profile.userName,
                verificationState = profile.verificationState,
                displayedStatus = profile.displayedStatus,
                openAvatarPreview = { avatarUrl -> openAvatarPreview(state.displayName, avatarUrl) },
                onUserIdClick = { profile.eventSink(UserProfileEvent.CopyToClipboard(profile.userId.value)) },
                withdrawVerificationClick = { profile.eventSink(UserProfileEvent.WithdrawVerification) },
                isNameLoading = state.isLoading,
                roleLine = state.agent?.let { agent ->
                    stringResource(if (agent.isAssistant) SpiralStrings.screen_profile_agent_kind_assistant else SpiralStrings.screen_profile_agent_kind_agent)
                },
                presenceLine = presenceLine(state.hasPresenceLine, state.presence),
                isOnline = state.presence?.isOnline == true,
            )
            SpiralProfileActions(
                isCurrentUser = profile.isCurrentUser,
                canCall = profile.canCall,
                onShareUser = onShareUser,
                onStartDM = { profile.eventSink(UserProfileEvent.StartDM) },
                onCall = { intent -> profile.dmRoomId?.let { onStartCall(it, intent) } },
            )
            Spacer(modifier = Modifier.height(26.dp))
            if (state.areRowsLoading) {
                LoadingRows()
            } else if (!profile.isCurrentUser) {
                if (state.offersVerify && profile.verificationState == UserProfileVerificationState.UNVERIFIED) {
                    ListItem(
                        content = { Text(stringResource(CommonStrings.common_verify_user)) },
                        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Lock())),
                        onClick = { onVerifyClick(profile.userId) },
                    )
                }
                AgentBlocks(state)
                EraseMemoryRow(state)
                BlockUserSection(profile)
                val blockLine = stringResource(SpiralStrings.screen_room_member_details_block_alert_agents)
                val unblockLine = stringResource(SpiralStrings.screen_room_member_details_unblock_alert_agents)
                BlockUserDialogs(profile) { isBlocking -> if (isBlocking) blockLine else unblockLine }
            }
            AsyncActionView(
                async = profile.startDmActionState,
                progressDialog = {
                    AsyncActionViewDefaults.ProgressDialog(progressText = stringResource(CommonStrings.common_starting_chat))
                },
                onSuccess = onOpenDm,
                // The own agent's chat the platform didn't give back says why, as iOS's Message does
                errorMessage = { error ->
                    stringResource((error as? AgentChatNotGivenBackException)?.messageResId ?: R.string.screen_start_chat_error_starting_chat)
                },
                // iOS offers no retry where one now can't help: a paused agent, the platform's minute, a refusal
                onRetry = { profile.eventSink(UserProfileEvent.StartDM) }.takeIf { profile.startDmActionState.offersRetry() },
                onErrorDismiss = { profile.eventSink(UserProfileEvent.ClearStartDMState) },
                confirmationDialog = { data ->
                    if (data is ConfirmingStartDmWithMatrixUser) {
                        CreateDmConfirmationBottomSheet(
                            matrixUser = data.matrixUser,
                            isUserIdentityUnknown = data.isUserIdentityUnknown,
                            onSendInvite = { profile.eventSink(UserProfileEvent.StartDM) },
                            onDismiss = { profile.eventSink(UserProfileEvent.ClearStartDMState) },
                        )
                    }
                },
            )
        }
    }
    EraseMemoryDialogs(state)
    AgentUnblockDialog(state)
}

/** Two rows' worth of placeholders: the rows come all at once, below everything already drawn, so nothing moves. */
@Composable
private fun LoadingRows() {
    repeat(2) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaceholderAtom(width = 24.dp, height = 24.dp)
            Spacer(modifier = Modifier.width(16.dp))
            PlaceholderAtom(width = 160.dp, height = 20.dp)
        }
    }
}

@Composable
private fun AgentBlocks(state: SpiralProfileState) {
    if (state.agentBlocks.isEmpty()) return
    state.agentBlocks.forEach { row -> AgentBlockItem(row, onUnblock = { state.eventSink(SpiralProfileEvent.UnblockForAgent(row.agentId)) }) }
    Text(
        text = stringResource(SpiralStrings.screen_room_member_details_agent_block_footer),
        style = ElementTheme.typography.fontBodySmRegular,
        color = ElementTheme.colors.textSecondary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun AgentBlockItem(row: AgentBlockRow, onUnblock: () -> Unit) {
    ListItem(
        content = { Text(stringResource(SpiralStrings.screen_room_member_details_agent_block_title, row.agentName)) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Block())),
        trailingContent = ListItemContent.Custom {
            if (row.isUnblocking) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                TextButton(text = stringResource(SpiralStrings.screen_room_member_details_agent_unblock_action), onClick = onUnblock)
            }
        },
    )
}

@Composable
private fun EraseMemoryRow(state: SpiralProfileState) {
    val memory = state.memory
    if (memory == EraseMemoryState.Hidden) return
    val label = stringResource(SpiralStrings.screen_room_member_details_erase_assistant_memory)
    ListItem(
        content = { Text(label) },
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Delete())),
        style = ListItemStyle.Destructive,
        enabled = memory != EraseMemoryState.Running,
        trailingContent = if (memory == EraseMemoryState.Running) {
            ListItemContent.Custom { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp) }
        } else {
            null
        },
        onClick = { state.eventSink(SpiralProfileEvent.EraseMemory) },
    )
}

/** Every failure offers Retry, but the own agent's chat the platform refused for a reason a retry now can't change. */
private fun AsyncAction<*>.offersRetry(): Boolean = ((this as? AsyncAction.Failure)?.error as? AgentChatNotGivenBackException)?.canRetry ?: true

@Composable
private fun EraseMemoryDialogs(state: SpiralProfileState) {
    when (state.memory) {
        EraseMemoryState.Confirming -> ConfirmationDialog(
            title = stringResource(SpiralStrings.screen_room_member_details_erase_assistant_memory_alert_title, state.displayName),
            content = stringResource(SpiralStrings.screen_room_member_details_erase_assistant_memory_alert_message, state.displayName),
            submitText = stringResource(SpiralStrings.screen_room_member_details_erase_assistant_memory_alert_action),
            destructiveSubmit = true,
            onSubmitClick = { state.eventSink(SpiralProfileEvent.ConfirmEraseMemory) },
            onDismiss = { state.eventSink(SpiralProfileEvent.DismissEraseMemory) },
        )
        EraseMemoryState.Running -> ProgressDialog()
        EraseMemoryState.Hidden, EraseMemoryState.Offered -> Unit
    }
}

@Composable
private fun AgentUnblockDialog(state: SpiralProfileState) {
    val row = state.unblockAsked ?: return
    ConfirmationDialog(
        title = stringResource(SpiralStrings.screen_room_member_details_agent_unblock_alert_title, state.displayName, row.agentName),
        content = stringResource(SpiralStrings.screen_room_member_details_agent_unblock_alert_message, row.agentName),
        submitText = stringResource(SpiralStrings.screen_room_member_details_agent_unblock_action),
        onSubmitClick = { state.eventSink(SpiralProfileEvent.ConfirmUnblockForAgent) },
        onDismiss = { state.eventSink(SpiralProfileEvent.DismissUnblockForAgent) },
    )
}

@PreviewsDayNight
@Composable
internal fun SpiralUserProfileViewPreview(
    @PreviewParameter(SpiralProfileStatePreviewParam::class) state: SpiralProfileState
) = ElementPreview {
    SpiralUserProfileView(
        state = state,
        onShareUser = {},
        onOpenDm = {},
        onStartCall = { _, _ -> },
        goBack = {},
        openAvatarPreview = { _, _ -> },
        onVerifyClick = {},
    )
}

/** The presence line under the name (W10 § 7.3, § 7.5): a person last seen a while ago, an own assistant paused, an agent online. */
@PreviewsDayNight
@Composable
internal fun UserProfilePresencePreview(@PreviewParameter(SpiralProfileStatePresencePreviewParam::class) state: SpiralProfileState) = ElementPreview {
    SpiralUserProfileView(
        state = state,
        onShareUser = {},
        onOpenDm = {},
        onStartCall = { _, _ -> },
        goBack = {},
        openAvatarPreview = { _, _ -> },
        onVerifyClick = {},
    )
}
