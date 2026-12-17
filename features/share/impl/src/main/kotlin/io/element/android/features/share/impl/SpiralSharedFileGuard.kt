/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.share.impl

import android.content.Context
import android.os.ParcelFileDescriptor
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.share.api.UriToShare
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.withContext

/**
 * Security baseline F4, the second check: before a shared file is copied for the upload, the file its provider actually opens must
 * not lie in our private storage. The authority check ([SpiralShareUris]) already refuses our own providers; this one catches any
 * provider, ours under a name we didn't expect or another's, that hands us one of our own files.
 */
fun interface SpiralSharedFileGuard {
    /** Which of [files] may be sent, in their order. Reads off the main thread. */
    suspend fun check(files: List<UriToShare>): SharedFilesCheck
}

/**
 * @param sendable the files to send.
 * @param withheld true when a file was kept back because where it lies couldn't be told: the share must then say it failed.
 */
data class SharedFilesCheck(
    val sendable: List<UriToShare>,
    val withheld: Boolean,
)

@ContributesBinding(AppScope::class)
class DefaultSpiralSharedFileGuard(
    @ApplicationContext private val context: Context,
    private val dispatchers: CoroutineDispatchers,
) : SpiralSharedFileGuard {
    /** The path the kernel gives an open file; a seam for tests, whose host has no /proc. */
    internal var openFilePath: (ParcelFileDescriptor) -> String? = { SpiralShareUris.openFilePath(it.fd) }

    override suspend fun check(files: List<UriToShare>): SharedFilesCheck = withContext(dispatchers.io) {
        if (files.isEmpty()) return@withContext SharedFilesCheck(files, withheld = false)
        val own = SpiralShareUris.ownApp(context)
        val refusals = mutableListOf<ShareUriRefusal>()
        val sendable = files.filter { file ->
            val refusal = refusal(file, own)
            refusal?.let(refusals::add)
            refusal == null
        }
        SpiralShareUris.logRefusals(refusals, files.size)
        SharedFilesCheck(sendable = sendable, withheld = ShareUriRefusal.UnknownPlace in refusals)
    }

    private fun refusal(file: UriToShare, own: OwnApp): ShareUriRefusal? {
        // The same call the upload's copy makes (openInputStream opens this descriptor), so what is checked is what would be read.
        // One that can't be opened goes on: the upload fails on it as loudly as before, and it can't be ours (the handler let through
        // no authority of ours, and another app's provider only opens what that app can read).
        val opened = runCatchingExceptions { context.contentResolver.openAssetFileDescriptor(file.uri, "r") }.getOrNull() ?: return null
        val path = opened.use { runCatchingExceptions { openFilePath(it.parcelFileDescriptor) }.getOrNull() }
            // Opened, but where it lies can't be told: kept back, and the share says it failed
            ?: return ShareUriRefusal.UnknownPlace
        return SpiralShareUriPolicy.pathRefusal(path, own)
    }
}
