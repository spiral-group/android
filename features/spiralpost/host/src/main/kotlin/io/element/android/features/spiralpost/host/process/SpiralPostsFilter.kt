/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.StrictMode
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.spiralrules.posts.SpiralPostPlay
import java.io.File
import java.net.InetAddress

/**
 * The seccomp filter of `:posts` (W9 § 8, I1 fix B; `spiral_posts_filter.c`) and the proof that it holds (I1b § 10.1): the process
 * carries one filter more than before the install, and every socket that could lead anywhere, the resolver's door and a name lookup
 * are refused. Otherwise `:posts` plays no post.
 */
@RequiresApi(SpiralPostPlay.MIN_SDK)
object SpiralPostsFilter {
    /** The outcome of the install: `null` when the filter is on and every probe was refused, else what went wrong. */
    fun install(): String? {
        val before = filterCount()
        val code = try {
            System.loadLibrary("spiralpostsfilter")
            nativeInstall()
        } catch (e: UnsatisfiedLinkError) {
            return "filter library: ${e.javaClass.simpleName}"
        }
        if (code != 0) return "filter: errno ${-code}"
        return verifyFilterAdded(before, filterCount()) ?: probe()
    }

    /** What a socket gets in this process; `null` when everything was refused as it must be. */
    fun probe(): String? {
        for ((name, domain, type) in REFUSED) {
            try {
                Os.close(Os.socket(domain, type, 0))
                return "probe: an $name socket opened"
            } catch (e: ErrnoException) {
                if (e.errno != OsConstants.EACCES) return "probe: an $name socket failed with errno ${e.errno}, not EACCES"
            }
        }
        // The resolver's own door, as bionic opens it
        val resolver = runCatchingExceptions {
            LocalSocket(LocalSocket.SOCKET_STREAM).use { it.connect(LocalSocketAddress("dnsproxyd", LocalSocketAddress.Namespace.RESERVED)) }
        }
        if (resolver.isSuccess) return "probe: the resolver's socket connected"
        // Every socket above is refused, so this can't reach a resolver; a name it found would mean the filter has a hole.
        // On the main thread StrictMode would refuse the lookup itself, which proves nothing about the filter
        val policy = StrictMode.getThreadPolicy()
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.LAX)
        val lookup = try {
            runCatchingExceptions { InetAddress.getByName(PROBE_NAME) }
        } finally {
            StrictMode.setThreadPolicy(policy)
        }
        if (lookup.isSuccess) return "probe: a name lookup answered"
        return null
    }

    /** `Seccomp_filters` of this process, the number of filters stacked on it. */
    fun filterCount(): Int? = runCatchingExceptions {
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("Seccomp_filters:") }?.substringAfter(':')?.trim()?.toInt()
    }.getOrNull()

    private const val PROBE_NAME = "spiral-posts-probe.invalid"
    private const val AF_VSOCK = 40

    // A sample of what the allowlist refuses: the internet families, the packet and vsock families, and the AF_UNIX stream
    private val REFUSED = listOf(
        Triple("inet", OsConstants.AF_INET, OsConstants.SOCK_DGRAM),
        Triple("inet stream", OsConstants.AF_INET, OsConstants.SOCK_STREAM),
        Triple("inet6", OsConstants.AF_INET6, OsConstants.SOCK_DGRAM),
        Triple("packet", OsConstants.AF_PACKET, OsConstants.SOCK_DGRAM),
        Triple("vsock", AF_VSOCK, OsConstants.SOCK_STREAM),
        Triple("unix stream", OsConstants.AF_UNIX, OsConstants.SOCK_STREAM),
    )

    @JvmStatic
    private external fun nativeInstall(): Int
}

/**
 * Whether a filter was added: every app process already carries the zygote's, so `Seccomp: 2` proves nothing; where the kernel counts
 * filters (`Seccomp_filters`, Linux 5.9 on), the count must have grown by exactly ours. An older kernel (a phone launched on Android
 * 11–13 keeps its 4.14, 4.19 or 5.4 through its update to 14) has no count at all: then the socket probes decide alone, and they catch a
 * no-op install, since the zygote's filter refuses no socket. `null` when it holds.
 */
fun verifyFilterAdded(before: Int?, after: Int?): String? = when {
    before == null && after == null -> null
    before == null || after == null -> "probe: the filter count is readable only before or after the install"
    after != before + 1 -> "probe: $before seccomp filters before the install, $after after"
    else -> null
}
