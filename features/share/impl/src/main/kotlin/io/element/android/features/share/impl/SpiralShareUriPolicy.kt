/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.share.impl

/**
 * Why a file shared into Spiral was refused. Logged as is: a log line never carries the URI, its path or a file name.
 */
enum class ShareUriRefusal {
    /** Not a `content://` URI: `file://` and every other scheme. */
    NotContent,

    /** A `content://` URI without an authority, so nobody is named to serve it. */
    NoAuthority,

    /** The authority is ours: it starts with one of our application ids, or one of our own providers declares it. */
    OwnAuthority,

    /** The provider serving the authority belongs to our own package. */
    OwnProvider,

    /** The file actually opened lies in our private storage. */
    PrivatePath,

    /** The file was opened, but where it lies could not be told. */
    UnknownPlace,
}

/**
 * What the app knows about itself to judge a shared URI, read from the system when a share arrives.
 *
 * @param packageName the running package.
 * @param applicationIds the running application id and the release id it was built from (debug, benchmark and nightly add a suffix).
 * @param providerAuthorities every authority a `<provider>` of our merged manifest declares.
 * @param privateDirs our private storage: the data, files, cache, no-backup and code cache folders and the device-protected data folder,
 *   as the system names them and canonically.
 */
data class OwnApp(
    val packageName: String,
    val applicationIds: Set<String>,
    val providerAuthorities: Set<String>,
    val privateDirs: List<String>,
)

/**
 * Security baseline F4: an incoming share reads only other apps' `content://` URIs. Another app can share our own private files to
 * us (`file:///data/user/0/<our id>/…`, `content://<our id>.fileprovider/…`); Spiral's process can read them, and the person who picks
 * a chat would send a session database, a log or the key preferences without choosing them.
 */
object SpiralShareUriPolicy {
    /** The suffixes our build types add to the application id (app/build.gradle.kts). */
    private val BUILD_TYPE_SUFFIXES = listOf(".debug", ".benchmark", ".nightly")

    /** The running id and, for a build type with a suffix, the release id it was made from. */
    fun applicationIds(packageName: String): Set<String> = buildSet {
        add(packageName)
        BUILD_TYPE_SUFFIXES
            .firstOrNull { packageName.endsWith(it) }
            ?.let { add(packageName.removeSuffix(it)) }
    }

    /**
     * Null when the URI may be read, else why not.
     *
     * @param scheme the URI's scheme as given; only exactly `content` is read, as the content resolver compares it.
     * @param authority the URI's authority as given.
     * @param providerPackage the package of the provider the system resolves [authority] to, null when it resolves to none we can see.
     * @param own what we know about our own app.
     */
    fun refusal(
        scheme: String?,
        authority: String?,
        providerPackage: String?,
        own: OwnApp,
    ): ShareUriRefusal? {
        if (scheme != SCHEME_CONTENT) return ShareUriRefusal.NotContent
        if (authority.isNullOrBlank()) return ShareUriRefusal.NoAuthority
        // The system strips a leading "<userId>@" before it looks the provider up: `content://0@<our id>.fileprovider/…` is ours too
        val bare = authority.substringAfterLast('@').lowercase()
        if (bare.isBlank()) return ShareUriRefusal.NoAuthority
        if (own.applicationIds.any { bare.startsWith(it.lowercase()) }) return ShareUriRefusal.OwnAuthority
        if (own.providerAuthorities.any { it.lowercase() == bare }) return ShareUriRefusal.OwnAuthority
        if (providerPackage != null && (providerPackage == own.packageName || providerPackage in own.applicationIds)) {
            return ShareUriRefusal.OwnProvider
        }
        return null
    }

    /**
     * Null when the file opened for a share lies outside our private storage, else [ShareUriRefusal.PrivatePath].
     *
     * @param path the path of the file actually opened (as the kernel names it); `..` and `.` are resolved here.
     * @param own what we know about our own app.
     */
    fun pathRefusal(path: String, own: OwnApp): ShareUriRefusal? {
        if (!path.startsWith("/")) return null // a pipe, a socket or another anonymous file: nothing of ours on disk
        val normalized = normalize(path)
        val roots = own.privateDirs.map(::normalize)
        if (roots.any { normalized.isUnder(it) }) return ShareUriRefusal.PrivatePath
        // Whatever folder the system names: credential-protected (/data/data, /data/user/<n>) and device-protected (/data/user_de/<n>)
        val pkg = Regex.escape(own.packageName)
        val dataRoot = Regex("^/data/(data|user/\\d+|user_de/\\d+)/$pkg(/.*)?$")
        if (dataRoot.matches(normalized)) return ShareUriRefusal.PrivatePath
        return null
    }

    /** An absolute path with `.`, `..` and repeated slashes resolved, as the kernel would; `..` above the root stays at the root. */
    private fun normalize(path: String): String {
        val parts = ArrayDeque<String>()
        path.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString(separator = "/", prefix = "/")
    }

    private fun String.isUnder(root: String): Boolean = root.isNotEmpty() && root != "/" && (this == root || startsWith("$root/"))

    private const val SCHEME_CONTENT = "content"
}
