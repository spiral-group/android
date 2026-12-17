/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.share.impl

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Build
import android.system.Os
import io.element.android.libraries.core.extensions.runCatchingExceptions
import timber.log.Timber

/**
 * Security baseline F4, the Android side of [SpiralShareUriPolicy]: which URIs of an incoming share Spiral may read and grant.
 * Called by Element's [DefaultShareIntentHandler] before it grants anything.
 */
internal class SpiralShareUris(private val context: Context) {
    /** Leaves in [uris] only what [accepted] keeps, as it parsed it. */
    fun keepAccepted(uris: MutableList<Uri>) {
        val accepted = accepted(uris)
        uris.clear()
        uris.addAll(accepted)
    }

    /**
     * The URIs of [uris] that belong to another app, in their order. A refused one is logged by its reason only. Each is parsed again
     * from its text, which is what it is judged by and what goes on: a parcelled URI may carry an authority whose decoded form differs.
     */
    fun accepted(uris: List<Uri>): List<Uri> {
        if (uris.isEmpty()) return uris
        val own = ownApp(context)
        val refusals = mutableListOf<ShareUriRefusal>()
        val accepted = uris.map { Uri.parse(it.toString()) }.filter { uri ->
            val refusal = SpiralShareUriPolicy.refusal(
                scheme = uri.scheme,
                authority = uri.authority,
                providerPackage = providerPackage(uri.authority),
                own = own,
            )
            refusal?.let(refusals::add)
            refusal == null
        }
        logRefusals(refusals, uris.size)
        return accepted
    }

    private fun providerPackage(authority: String?): String? {
        val bare = authority?.substringAfterLast('@')?.takeIf { it.isNotBlank() } ?: return null
        return runCatchingExceptions { context.packageManager.resolveContentProviderCompat(bare)?.packageName }.getOrNull()
    }

    companion object {
        /** What the system says about our own package, read on every share so a provider added later is covered without a list. */
        fun ownApp(context: Context): OwnApp {
            val packageName = context.packageName
            val authorities = runCatchingExceptions {
                context.packageManager.getPackageInfoCompat(packageName, PackageManager.GET_PROVIDERS).providers
                    .orEmpty()
                    .flatMap { provider -> provider.authority.orEmpty().split(';') }
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toSet()
            }.getOrElse {
                // Not knowing our own providers must not open them: the id prefix still covers every one declared as ${applicationId}.…
                Timber.w("Could not read our own providers for an incoming share")
                emptySet()
            }
            val dirs = buildList {
                add(context.dataDir)
                add(context.filesDir)
                add(context.cacheDir)
                add(context.noBackupFilesDir)
                add(context.codeCacheDir)
                add(context.createDeviceProtectedStorageContext().dataDir)
            }
                .filterNotNull()
                .flatMap { dir -> listOfNotNull(dir.path, runCatchingExceptions { dir.canonicalPath }.getOrNull()) }
                .distinct()
            return OwnApp(
                packageName = packageName,
                applicationIds = SpiralShareUriPolicy.applicationIds(packageName),
                providerAuthorities = authorities,
                privateDirs = dirs,
            )
        }

        fun logRefusals(refusals: List<ShareUriRefusal>, total: Int) {
            if (refusals.isEmpty()) return
            val byReason = refusals.groupingBy { it }.eachCount().entries.joinToString { (reason, count) -> "$reason=$count" }
            Timber.w("Incoming share: refused ${refusals.size} of $total files ($byReason)")
        }

        /** The path the kernel gives the open file [fd], or null when it has none to give. */
        fun openFilePath(fd: Int): String? = runCatchingExceptions { Os.readlink("/proc/self/fd/$fd") }.getOrNull()
    }
}

private fun PackageManager.getPackageInfoCompat(packageName: String, flags: Int): PackageInfo =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
    } else {
        @Suppress("DEPRECATION")
        getPackageInfo(packageName, flags)
    }

private fun PackageManager.resolveContentProviderCompat(authority: String): ProviderInfo? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        resolveContentProvider(authority, PackageManager.ComponentInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        resolveContentProvider(authority, 0)
    }
