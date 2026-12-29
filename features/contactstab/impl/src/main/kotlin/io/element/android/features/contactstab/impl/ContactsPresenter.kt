/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl

import android.Manifest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.zacsweers.metro.Inject
import io.element.android.features.contactstab.impl.call.ContactCalls
import io.element.android.features.contactstab.impl.lookup.ContactsLookup
import io.element.android.features.contactstab.impl.lookup.ContactsWords
import io.element.android.features.contactstab.impl.lookup.LookupProgress
import io.element.android.features.contactstab.impl.people.ContactLists
import io.element.android.features.contactstab.impl.people.ContactPerson
import io.element.android.features.contactstab.impl.people.ContactsPeople
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.collectShown
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.permissions.api.PermissionsStore
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumber
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumberState
import io.element.android.libraries.spiralcontacts.api.RoundSaid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val PERMISSION = Manifest.permission.READ_CONTACTS

/** What this device has is there sooner, and shows no placeholder. */
internal val placeholderDelay = 300.milliseconds

/** What is read from the network is waited for this long, so that a card has its place from the start; then the rest shows without it. */
internal val firstAnswerWait = 2.seconds

/** Whether the person may still be asked for their contacts. */
internal enum class ContactsAccess { Allowed, NotAsked, Refused }

/** Contacts, composed while it is chosen in the Calls tab and Home is on the screen: that is when the person has it open. */
@Inject
class ContactsPresenter(
    private val people: ContactsPeople,
    private val lookup: ContactsLookup,
    private val calls: ContactCalls,
    private val ownNumber: OwnPhoneNumber,
    private val agentsStore: AgentsStore,
    private val permissionProvider: ContactsPermissionProvider,
    private val permissionsStore: PermissionsStore,
    private val words: ContactsWords,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
) : Presenter<ContactsState> {
    /**
     * The system's window was answered: from then on only Settings can change the answer. Null until it is read; what it said last is there
     * at the first frame of the next visit, and the list with it, as with the words' below.
     */
    private val wasAnsweredFlow = permissionsStore.isPermissionAsked(PERMISSION).stateIn(sessionCoroutineScope, SharingStarted.WhileSubscribed(), null)

    /** The permission is the phone's; the words before it are said to each account. */
    private val wereWordsAcceptedFlow = words.wereAccepted.stateIn(sessionCoroutineScope, SharingStarted.WhileSubscribed(), null)

    /** The list was shown once: nothing it waited for then is waited for again. */
    private var hasBeenShown = false

    @Composable
    override fun present(): ContactsState {
        val coroutineScope = rememberCoroutineScope()
        val wasAnswered by wasAnsweredFlow.collectAsState()
        val wereWordsAccepted by wereWordsAcceptedFlow.collectAsState()
        var canRead by remember { mutableStateOf<Boolean?>(null) }
        var wasRefusedOnce by remember { mutableStateOf(false) }
        // The window can also be closed without an answer: the next tap asks again
        var wasClosedOnce by remember { mutableStateOf(false) }
        var isPulled by remember { mutableStateOf(false) }

        fun rememberAnswer() = coroutineScope.launch { permissionsStore.setPermissionAsked(PERMISSION, true) }

        fun readPermission(permission: ContactsPermission) {
            canRead = permission.canRead()
            wasRefusedOnce = permission.wasRefusedOnce()
            // Once allowed, a permission that is gone was taken away in Settings, where alone it comes back
            if (canRead == true || wasRefusedOnce) rememberAnswer()
        }
        val permission = permissionProvider.rememberContactsPermission { answered ->
            readPermission(answered)
            when {
                canRead == true -> lookup.refresh()
                wasRefusedOnce -> Unit
                // No answer: closed, or the system refuses without a word. A second time in a row it can't be told apart from a no
                wasClosedOnce -> rememberAnswer()
                else -> wasClosedOnce = true
            }
        }

        // Before the first frame, which it decides
        if (canRead == null) {
            canRead = permission.canRead()
            wasRefusedOnce = permission.wasRefusedOnce()
        }

        agentsStore.collectShown(AgentsResource.Spaces)
        LifecycleStartEffect(permission) {
            readPermission(permission)
            people.readNamesAgain()
            agentsStore.refresh(AgentsResource.Spaces)
            lookup.onShown()
            onStopOrDispose {}
        }

        val lists by people.lists.collectAsState()
        val own by ownNumber.state.collectAsState()
        val progress by lookup.progress.collectAsState()
        val call by calls.state.collectAsState()
        LaunchedEffect(progress.looks) { isPulled = false }

        val isPlaceholderDue by produceState(initialValue = false) {
            delay(placeholderDelay)
            value = true
        }
        val isWaitOver by produceState(initialValue = hasBeenShown) {
            delay(firstAnswerWait)
            value = true
        }
        val access = when {
            wereWordsAccepted != true -> ContactsAccess.NotAsked
            canRead == true -> ContactsAccess.Allowed
            wasAnswered == true || wasRefusedOnce -> ContactsAccess.Refused
            else -> ContactsAccess.NotAsked
        }
        val isKnown = wasAnswered != null && wereWordsAccepted != null && (own != OwnPhoneNumberState.Unknown || progress.looks > 0 || isWaitOver)
        val content = lists?.takeIf { isKnown && (it.areChatsKnown || it.chats.isNotEmpty() || isWaitOver) }
            ?.toContent(own, access, progress)
            ?: if (isPlaceholderDue) ContactsContent.Placeholders else ContactsContent.Waiting
        SideEffect { if (content is ContactsContent.People) hasBeenShown = true }

        fun handleEvent(event: ContactsEvent) {
            when (event) {
                ContactsEvent.AskPermission -> coroutineScope.launch {
                    words.accept()
                    when {
                        // Another account of this phone has it already
                        permission.canRead() -> lookup.refresh()
                        // Refused before: the card that leads to Settings takes this one's place
                        wasAnswered == true || wasRefusedOnce -> Unit
                        else -> permission.ask()
                    }
                }
                ContactsEvent.Refresh -> {
                    isPulled = true
                    people.readNamesAgain()
                    agentsStore.refresh(AgentsResource.Spaces)
                    lookup.refresh()
                }
                is ContactsEvent.Seen -> people.onSeen(event.userId)
                is ContactsEvent.Call -> calls.start(event.person.toUser(), event.isAudio)
                ContactsEvent.ResetCall -> calls.reset()
                ContactsEvent.MakeChat -> calls.makeChat()
                ContactsEvent.Stopped -> calls.stop()
                ContactsEvent.Left -> calls.leave()
            }
        }

        return ContactsState(
            content = content,
            isRefreshing = isPulled,
            call = call,
            eventSink = ::handleEvent,
        )
    }
}

/** As the row names them, for the sheet that asks before a new chat; only their ID leaves the phone. */
private fun ContactPerson.toUser() = MatrixUser(userId = userId, displayName = name, avatarUrl = avatar.url)

/** The number comes first, as without one the contacts would be asked for in vain. */
internal fun cardOf(own: OwnPhoneNumberState, access: ContactsAccess): ContactsCard? = when {
    own !is OwnPhoneNumberState.Known -> null
    !own.hasNumber -> ContactsCard.AddNumber
    // The server holds its lookups back: there is nothing to do about it here
    !own.mayLookUp -> null
    else -> when (access) {
        ContactsAccess.Allowed -> null
        ContactsAccess.NotAsked -> ContactsCard.FindPeople
        ContactsAccess.Refused -> ContactsCard.NoAccess
    }
}

internal fun ContactLists.toContent(
    own: OwnPhoneNumberState,
    access: ContactsAccess,
    progress: LookupProgress,
): ContactsContent.People {
    val card = cardOf(own, access)
    val found = foundSection(own, access, progress)
    val isLimitReached = access == ContactsAccess.Allowed && own is OwnPhoneNumberState.Known && own.mayLookUp && progress.said == RoundSaid.LeftOver
    val hasNobody = found !is FoundSection.Found && found !is FoundSection.Looking && found !is FoundSection.Failed && chats.isEmpty()
    val empty = when {
        card != null || !hasNobody -> null
        // A round that asked nothing says nothing of who isn't here either
        areChatsKnown && !isLimitReached && progress.said != RoundSaid.Nothing -> ContactsEmpty.Nobody
        else -> ContactsEmpty.NotKnown
    }
    return ContactsContent.People(
        card = card,
        // «No contacts yet» says it for both
        found = found.takeUnless { empty != null } ?: FoundSection.Hidden,
        chats = chats,
        assistants = assistants,
        empty = empty,
        isLimitReached = isLimitReached,
        areChatsKnown = areChatsKnown,
    )
}

/** «Nobody» only after a round that asked about the whole book; a failure, or a day's quota that ended before it, says no such thing. */
private fun ContactLists.foundSection(own: OwnPhoneNumberState, access: ContactsAccess, progress: LookupProgress): FoundSection {
    if (access != ContactsAccess.Allowed) return FoundSection.Hidden
    // An account whose number went, or a server that has no numbers now, shows nobody, though the store may still be on its way to empty
    if (own == OwnPhoneNumberState.Unavailable || own is OwnPhoneNumberState.Known && !own.mayLookUp) return FoundSection.Hidden
    if (!found.isNullOrEmpty()) return FoundSection.Found(found)
    if (own !is OwnPhoneNumberState.Known) return FoundSection.Hidden
    // What the last round said stays while a later one runs
    return when (progress.said) {
        null -> FoundSection.Looking
        RoundSaid.CheckedAll -> FoundSection.Nobody
        RoundSaid.Failed -> FoundSection.Failed
        RoundSaid.LeftOver,
        RoundSaid.Nothing -> FoundSection.Hidden
    }
}
