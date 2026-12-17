/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.impl.spiral

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.userprofile.api.spiral.OwnerBlocksResync
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import timber.log.Timber

/**
 * Erases what the person's assistants know about a contact, then says what came of it. It runs in the session, not on the page: a
 * rotation or a closed page mid-request ends neither the erase nor the resync after it (`OwnerBlocksSync.swift`'s resync comes from the
 * service the same way). The erase may drop the rows the owner's blocks live in, so the blocks are sent again whenever it may have landed.
 */
@SingleIn(SessionScope::class)
@Inject
class SpiralContactMemoryEraser(
    @SessionCoroutineScope private val sessionScope: CoroutineScope,
    private val platform: AgentPlatformClient,
    private val ownerBlocksResync: OwnerBlocksResync,
    private val snackbarDispatcher: SnackbarDispatcher,
) {
    /** Returns when it is done; the caller going away doesn't stop it. [name] is what the snackbar calls them. */
    suspend fun erase(contact: UserId, name: String) {
        sessionScope.async { eraseNow(contact, name) }.await()
    }

    private suspend fun eraseNow(contact: UserId, name: String) {
        // Nothing thrown here reaches the session's scope or the page: an unexpected failure is a failed erase that may have landed
        val result = runCatchingExceptions { platform.me.deleteMeMemory(contact.value) }.getOrElse {
            Timber.e(it, "Erasing what the assistants know about a person threw")
            AgentPlatformResult.Failure(AgentPlatformError.Network(it::class.simpleName.orEmpty(), mayHaveBeenSent = true))
        }
        val error = (result as? AgentPlatformResult.Failure)?.error
        if (error == null || error.mayHaveLanded()) ownerBlocksResync.resync()
        val text = when {
            result is AgentPlatformResult.Success && result.value.deletedCount == 0 -> SpiralStrings.screen_room_member_details_erase_assistant_memory_nothing
            error == null || error is AgentPlatformError.Decoding -> SpiralStrings.screen_room_member_details_erase_assistant_memory_done
            error is AgentPlatformError.Http && error.status == 403 -> SpiralStrings.screen_room_member_details_erase_assistant_memory_refused
            else -> SpiralStrings.screen_room_member_details_erase_assistant_memory_failed
        }
        if (error != null) Timber.w(error, "Erasing what the assistants know about a person failed")
        val arguments = if (error == null || error is AgentPlatformError.Decoding) listOf(name) else emptyList()
        snackbarDispatcher.post(SnackbarMessage(text, spiralText = SpiralSnackbarText.Text(text, arguments)))
    }
}

/** The server may have erased: a success it couldn't tell, a request that may have reached it, or its own failure after the fact. */
private fun AgentPlatformError.mayHaveLanded(): Boolean = when (this) {
    is AgentPlatformError.Decoding -> true
    is AgentPlatformError.Network -> mayHaveBeenSent
    is AgentPlatformError.Http -> status >= 500
    is AgentPlatformError.InvalidRequest, is AgentPlatformError.NoPlatform -> false
}
