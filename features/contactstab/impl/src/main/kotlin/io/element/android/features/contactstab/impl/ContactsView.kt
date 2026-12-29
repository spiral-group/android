/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.contactstab.impl.call.ContactCallEnd
import io.element.android.features.contactstab.impl.people.ContactPerson
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeTabReselectionEffect
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.startchat.api.AgentChatNotGivenBackException
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.libraries.androidutils.system.openAppSettingsPage
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.async.AsyncActionView
import io.element.android.libraries.designsystem.spiral.SpiralSectionHeading
import io.element.android.libraries.matrix.ui.components.CreateDmConfirmationBottomSheet
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList

private const val PLACEHOLDERS = 8
private const val LOOKING_PLACEHOLDERS = 2
private const val SCROLL_WITHOUT_ANIMATION_FROM = 10

/**
 * What is under the chips on the Contacts side.
 *
 * @param state the lists, and what comes first.
 * @param scope the tab's: its routes and its reselections.
 * @param contentPadding the floating bar's space, and the insets.
 * @param modifier the modifier of the whole.
 * @param lazyListState where the list is.
 * @param now a clock that never goes back, in milliseconds.
 */
@Composable
internal fun ContactsView(
    state: ContactsState,
    scope: HomeTabScope,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    lazyListState: LazyListState = rememberLazyListState(),
    now: () -> Long = SystemClock::elapsedRealtime,
) {
    HomeTabReselectionEffect(scope) {
        if (lazyListState.firstVisibleItemIndex > SCROLL_WITHOUT_ANIMATION_FROM) lazyListState.scrollToItem(SCROLL_WITHOUT_ANIMATION_FROM)
        lazyListState.animateScrollToItem(0)
    }
    PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = { state.eventSink(ContactsEvent.Refresh) },
        modifier = modifier.fillMaxSize(),
    ) {
        when (val content = state.content) {
            ContactsContent.Waiting -> Unit
            ContactsContent.Placeholders -> ContactPlaceholders(contentPadding)
            is ContactsContent.People -> ContactsList(content, state, scope, contentPadding, lazyListState, now)
        }
    }
}

/**
 * What a call to somebody puts over the tab, whether it was started from their row here or in a search: the question before a new chat, the
 * wait, a failure.
 *
 * @param state of Contacts.
 * @param onCallEnd the direct chat is there: it is called, or opened.
 */
@Composable
internal fun ContactsOverlay(state: ContactsState, onCallEnd: (ContactCallEnd) -> Unit) {
    CallProgress(state, onCallEnd)
    LeaveEffect(onStop = { state.eventSink(ContactsEvent.Stopped) }, onLeave = { state.eventSink(ContactsEvent.Left) })
}

/** As «Message» on the profile asks. Here it follows a call button, and no call starts yet, which its last sentence says. */
@Composable
internal fun AskBeforeNewChat(
    asked: ConfirmingStartDmWithMatrixUser,
    onYes: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CreateDmConfirmationBottomSheet(
        matrixUser = asked.matrixUser,
        isUserIdentityUnknown = asked.isUserIdentityUnknown,
        onSendInvite = onYes,
        onDismiss = onDismiss,
        modifier = modifier,
        note = stringResource(SpiralStrings.screen_contacts_call_after_invite),
    )
}

/** Home and a locked phone stop the screen and keep it composed. Turning the phone is neither of the two. */
@Composable
private fun LeaveEffect(onStop: () -> Unit, onLeave: () -> Unit) {
    val activity = LocalActivity.current
    val latestOnStop by rememberUpdatedState(onStop)
    val latestOnLeave by rememberUpdatedState(onLeave)
    LifecycleStartEffect(activity) {
        onStopOrDispose { if (activity?.isChangingConfigurations != true) latestOnStop() }
    }
    DisposableEffect(activity) {
        onDispose { if (activity?.isChangingConfigurations != true) latestOnLeave() }
    }
}

@Composable
private fun ContactsList(
    content: ContactsContent.People,
    state: ContactsState,
    scope: HomeTabScope,
    contentPadding: PaddingValues,
    lazyListState: LazyListState,
    now: () -> Long,
) {
    val context = LocalContext.current
    val eventSink by rememberUpdatedState(state.eventSink)
    val guard = remember { ContactTapGuard(now) }
    val order = remember(content) { content.order() }
    val drawnBefore = remember { DrawnBefore(order.firstOrNull()) }
    SideEffect {
        guard.onRows(order)
        // A list at its top stays there, and shows the card or the people that just came over it
        if (drawnBefore.first != order.firstOrNull() && !lazyListState.canScrollBackward) lazyListState.requestScrollToItem(0)
        drawnBefore.first = order.firstOrNull()
    }
    val actions = remember(scope, lazyListState) {
        contactRowActions(
            scope = scope,
            onEvent = { eventSink(it) },
            mayCall = { guard.allowsCall(lazyListState.isScrollInProgress) },
            mayCallByName = guard::allowsNamedCall,
        )
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(TestTags.spiralContactsList),
        state = lazyListState,
        contentPadding = contentPadding,
    ) {
        content.card?.let { card ->
            item(key = "card", contentType = "card") {
                ContactsCardView(
                    card = card,
                    onClick = {
                        when (card) {
                            ContactsCard.AddNumber -> scope.open(HomeRoute.Settings(SettingsTarget.PhoneNumber))
                            ContactsCard.FindPeople -> eventSink(ContactsEvent.AskPermission)
                            ContactsCard.NoAccess -> context.openAppSettingsPage()
                        }
                    },
                )
            }
        }
        if (content.isLimitReached) item(key = "limit", contentType = "limit") { LimitReachedLine() }
        found(content.found, actions, onInvite = { scope.open(HomeRoute.Settings(SettingsTarget.InviteToSpiral)) }) { eventSink(ContactsEvent.Refresh) }
        content.empty?.let { empty ->
            item(key = "empty", contentType = "empty") {
                ContactsEmptyView(empty, onInvite = { scope.open(HomeRoute.Settings(SettingsTarget.InviteToSpiral)) })
            }
        }
        section(SpiralStrings.screen_contacts_section_chats, content.chats, actions)
        section(SpiralStrings.screen_contacts_section_assistants, content.assistants, actions)
    }
}

private fun LazyListScope.found(section: FoundSection, actions: ContactRowActions, onInvite: () -> Unit, onRetry: () -> Unit) {
    if (section is FoundSection.Found) {
        section(SpiralStrings.screen_contacts_section_on_spiral, section.people, actions)
        return
    }
    if (section == FoundSection.Hidden) return
    header(SpiralStrings.screen_contacts_section_on_spiral)
    item(key = "found", contentType = "found") {
        when (section) {
            FoundSection.Looking -> LoadingRows(LOOKING_PLACEHOLDERS)
            FoundSection.Nobody -> NobodyFoundRow(onInvite)
            FoundSection.Failed -> FailedRow(onRetry = onRetry)
            is FoundSection.Found,
            FoundSection.Hidden -> Unit
        }
    }
}

private fun LazyListScope.section(@StringRes title: Int, people: ImmutableList<ContactPerson>, actions: ContactRowActions) {
    if (people.isEmpty()) return
    header(title)
    items(people, key = { it.userId.value }, contentType = { "person" }) { person -> ContactRowView(person, actions) }
}

private fun LazyListScope.header(@StringRes title: Int) {
    item(key = title, contentType = "header") {
        SpiralSectionHeading(title = stringResource(title))
    }
}

/** What the last drawing had on top; not a state, as only the next one asks. */
private class DrawnBefore(var first: String?)

/** What stands where, from the top: a card and a header move the rows as a person does. */
private fun ContactsContent.People.order(): List<String> = buildList {
    card?.let { add(it.name) }
    if (isLimitReached) add("limit")
    when (val section = found) {
        FoundSection.Hidden -> Unit
        is FoundSection.Found -> {
            add("found")
            section.people.forEach { add(it.userId.value) }
        }
        else -> add(section.toString())
    }
    empty?.let { add(it.name) }
    add("chats")
    chats.forEach { add(it.userId.value) }
    add("assistants")
    assistants.forEach { add(it.userId.value) }
}

/** One element to a screen reader, and nothing to scroll. */
@Composable
private fun ContactPlaceholders(contentPadding: PaddingValues) {
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = contentPadding, userScrollEnabled = false) {
        // With the place of the first heading, so that the rows come in where these stand
        item { LoadingRows(PLACEHOLDERS, hasHeading = true) }
    }
}

@Composable
private fun LoadingRows(count: Int, hasHeading: Boolean = false) {
    val label = stringResource(CommonStrings.common_loading)
    Column(modifier = Modifier.clearAndSetSemantics { contentDescription = label }) {
        if (hasHeading) {
            Box(contentAlignment = Alignment.CenterStart) {
                SpiralSectionHeading(title = "")
                // In the heading's own padding, more over it than under it
                PlaceholderBar(
                    style = ElementTheme.typography.fontBodyMdMedium,
                    width = 120.dp,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                )
            }
        }
        repeat(count) { ContactRowPlaceholder() }
    }
}

@Composable
private fun CallProgress(state: ContactsState, onCallEnd: (ContactCallEnd) -> Unit) {
    AsyncActionView(
        async = state.call,
        // Half a minute with a slow network: there is a way out, as for a row one didn't mean
        progressDialog = {
            ProgressDialog(
                text = stringResource(CommonStrings.common_starting_chat),
                showCancelButton = true,
                onDismissRequest = { state.eventSink(ContactsEvent.Left) },
            )
        },
        onSuccess = { end ->
            state.eventSink(ContactsEvent.ResetCall)
            onCallEnd(end)
        },
        errorMessage = { error ->
            stringResource((error as? AgentChatNotGivenBackException)?.messageResId ?: SpiralStrings.spiral_screen_start_chat_error_starting_chat)
        },
        onErrorDismiss = { state.eventSink(ContactsEvent.ResetCall) },
        confirmationDialog = { asked ->
            if (asked is ConfirmingStartDmWithMatrixUser) {
                AskBeforeNewChat(
                    asked = asked,
                    onYes = { state.eventSink(ContactsEvent.MakeChat) },
                    onDismiss = { state.eventSink(ContactsEvent.ResetCall) },
                )
            }
        },
    )
}
