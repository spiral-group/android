/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.ipc

/**
 * The private https origins a post is served from (W9 § 8.5), which never resolve. Both processes name them: the main process asks the
 * SDK for the shell's and an artifact's policies on these origins (P5), and `:posts` serves its bytes there.
 */
object SpiralPostOrigins {
    const val DOMAIN = "spiral-post.invalid"
    const val SHELL_HOST = "shell.$DOMAIN"
    const val SHELL_ORIGIN = "https://$SHELL_HOST"
    const val SHELL_URL = "$SHELL_ORIGIN/index.html"

    /** The origin an artifact of [digest] is served from, which its policy names. */
    fun artifactOrigin(digest: String) = "https://${artifactHost(digest)}"

    /** `a<hex 1–32>.b<hex 33–64>.spiral-post.invalid`: a DNS label holds 63 characters, so the digest is split in two. */
    fun artifactHost(digest: String): String {
        require(digest.length == 64) { "a SHA-256 in hex" }
        return "a${digest.substring(0, 32)}.b${digest.substring(32)}.$DOMAIN"
    }
}
