/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.InviteResponse
import io.element.android.libraries.androidutils.clipboard.ClipboardHelper
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import timber.log.Timber

/**
 * `link`: the person's link once read and checked; `null` while it is read ([isLoading]) or after its read failed ([isFailed]).
 * `invitedBy`: whose link the person came by, if a person's.
 */
data class SpiralInviteState(
    val me: MatrixUser,
    val invitedBy: MatrixUser?,
    val link: InviteLink?,
    val isLoading: Boolean,
    val isFailed: Boolean,
    val showsFailure: Boolean,
    val seats: ImmutableList<InviteSeat>,
    /** How many came by an unlimited link; `null` for a link with seats, or one still read. */
    val count: InvitedCount?,
    /** `null` while what is shown was read, or is read for the first time. */
    val outdated: Outdated?,
    /** What Share and a free seat hand over, inside the share message; none once every seat is used. */
    val shareUrl: String?,
    /** The share message's second line, for a recipient on an iPhone: the App Clip's link, in a build that has it. */
    val shareAppClipUrl: String?,
    val eventSink: (SpiralInviteEvent) -> Unit,
)

sealed interface SpiralInviteEvent {
    data object CopyLink : SpiralInviteEvent

    data object Retry : SpiralInviteEvent

    data object DismissFailure : SpiralInviteEvent
}

/**
 * Invite to Spiral (W5 § 14, iOS `InvitePeopleScreenViewModel`): who invited the person is read beside the link, so the chain's top comes
 * with the page even when the link fails; then who came by the link, with the homeserver's profiles of those the page shows. The link the
 * page copies and shares is the one this build makes from the token, and the server's URL must say the same: else, or for a token outside
 * the link grammar, the read failed (A16 § 6.7).
 *
 * What was read before of an unlimited link is there from the first frame ([InviteStore]); a read that fails then leaves it, and says so.
 */
@Inject
class SpiralInvitePresenter(
    private val platform: AgentPlatformClient,
    private val store: InviteStore,
    private val matrixClient: MatrixClient,
    private val spiralLinks: SpiralLinks,
    private val clipboardHelper: ClipboardHelper,
    private val snackbarDispatcher: SnackbarDispatcher,
) : Presenter<SpiralInviteState> {
    @Composable
    override fun present(): SpiralInviteState {
        val me by matrixClient.userProfile.collectAsState()
        var attempt by remember { mutableIntStateOf(0) }
        var isReading by remember { mutableStateOf(true) }
        var isJoinedReading by remember { mutableStateOf(true) }
        var isFailed by remember { mutableStateOf(false) }
        var showsFailure by remember { mutableStateOf(false) }
        // What the page of an unlimited link showed last is there from the first frame; a link with seats is read from nothing
        var link by remember { mutableStateOf(store.link) }
        var invitedBy by remember { mutableStateOf(store.invitedBy) }
        var seated by remember { mutableStateOf<List<MatrixUser>>(emptyList()) }
        var outdated by remember { mutableStateOf<Outdated?>(null) }

        LaunchedEffect(attempt) {
            isReading = true
            isJoinedReading = true
            isFailed = false
            if (outdated != null) outdated = Outdated.Reading
            coroutineScope {
                val inviter = async { readInviter() }
                val read = readLink()
                // A retry keeps a name already shown while the profile is read again
                inviter.await()?.let { invitedBy = it }
                val known = read ?: link
                if (known == null) {
                    isFailed = true
                    showsFailure = true
                    isReading = false
                    isJoinedReading = false
                    return@coroutineScope
                }
                link = known
                isReading = false
                if (known.isUnlimited) {
                    store.keep(known, invitedBy)
                    val isJoinedRead = store.readNewest(faces = known.faces)
                    // Who came was never read: their count says so
                    outdated = Outdated.Failed.takeIf { (read == null || !isJoinedRead) && store.joined != null }
                } else {
                    store.clear()
                    outdated = null
                    seated = readSeated(known) ?: seated
                }
                isJoinedReading = false
            }
        }

        fun handle(event: SpiralInviteEvent) {
            when (event) {
                SpiralInviteEvent.CopyLink -> link?.takeUnless { it.isExhausted }?.let {
                    // The link carries the invitation's token: the clipboard's preview and the keyboard's suggestions hide it (baseline N1)
                    clipboardHelper.copyPlainText(it.url, isSensitive = true) {
                        snackbarDispatcher.post(SnackbarMessage(CommonStrings.common_copied_to_clipboard))
                    }
                }
                SpiralInviteEvent.Retry -> {
                    showsFailure = false
                    attempt++
                }
                SpiralInviteEvent.DismissFailure -> showsFailure = false
            }
        }

        val shownLink = link
        val joined = store.joined
        return SpiralInviteState(
            me = me,
            invitedBy = invitedBy,
            link = shownLink,
            isLoading = shownLink == null && isReading,
            isFailed = isFailed,
            showsFailure = showsFailure,
            count = shownLink?.takeIf { it.isUnlimited }?.let { countOf(it, joined, isJoinedReading) },
            outdated = outdated,
            seats = if (shownLink?.isUnlimited == true) {
                unlimitedSeats(shownLink, joined, isJoinedReading)
            } else {
                InviteSeats.seats(shownLink, seated, isLoading = shownLink == null && isReading, isJoinedLoading = isJoinedReading)
            }.toImmutableList(),
            shareUrl = shownLink?.takeUnless { it.isExhausted }?.url,
            shareAppClipUrl = shownLink?.takeUnless { it.isExhausted }?.appClipUrl,
            eventSink = ::handle,
        )
    }

    /** The link, checked against what this build makes of its token; `null` for any failure. */
    private suspend fun readLink(): InviteLink? {
        val answer = runCatchingExceptions { platform.me.getMyInvite() }.getOrNull()
        if (answer !is AgentPlatformResult.Success) {
            Timber.tag(TAG).w("Could not read the invite link: ${(answer as? AgentPlatformResult.Failure)?.error?.message}")
            return null
        }
        return answer.value.toLink(spiralLinks) ?: null.also { Timber.tag(TAG).w("The invite link's token or URL isn't this build's") }
    }

    private suspend fun readInviter(): MatrixUser? {
        val answer = runCatchingExceptions { platform.me.getInvitedBy() }.getOrNull() as? AgentPlatformResult.Success ?: return null
        val id = answer.value.inviterUserId?.takeIf(MatrixPatterns::isUserId) ?: return null
        return profileOf(UserId(id))
    }

    /** Who came by a link with seats, newest first; `null` when the list couldn't be read (their seats then count as taken). */
    private suspend fun readSeated(link: InviteLink): List<MatrixUser>? {
        val answer = runCatchingExceptions { platform.me.listJoined() }.getOrNull() as? AgentPlatformResult.Success ?: return null
        val people = answer.value.toJoinedPeople().people.take(link.faces)
        return coroutineScope { people.map { async { profileOf(it.userId) } }.awaitAll() }
    }

    private fun unlimitedSeats(link: InviteLink, joined: JoinedPeople?, isJoinedReading: Boolean): List<InviteSeat> = InviteSeats.unlimited(
        // A list that failed holds no place for anybody: nobody knows who
        used = if (isJoinedReading) link.used else 0,
        newest = joined?.people?.take(link.faces)?.map { store.userOf(it.userId) },
    )

    /** From the list alone: the link counts seats, also of those whose account is gone. */
    private fun countOf(link: InviteLink, joined: JoinedPeople?, isJoinedReading: Boolean): InvitedCount = when {
        joined != null -> InvitedCount.Known(joined.shownTotal)
        isJoinedReading -> InvitedCount.Reading(hasPeople = link.used > 0)
        else -> InvitedCount.Failed
    }

    private suspend fun profileOf(userId: UserId): MatrixUser = matrixClient.getProfile(userId).getOrNull() ?: MatrixUser(userId)

    private companion object {
        const val TAG = "SpiralInvite"
    }
}

/** The link this build makes from the token, when the server's URL says the same; `null` for a token outside the grammar or a mismatch. */
internal fun InviteResponse.toLink(spiralLinks: SpiralLinks): InviteLink? {
    val route = spiralLinks.inviteRoute(token) ?: return null
    val url = spiralLinks.webUrl(route) ?: return null
    if (url != this.url) return null
    return InviteLink(url = url, used = used, maxUses = maxUses, appClipUrl = spiralLinks.appClipUrl(route), isUnlimited = unlimited == true)
}
