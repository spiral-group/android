/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.share.impl

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpiralShareUriPolicyTest {
    private val own = OwnApp(
        packageName = "md.spiral.messenger.dev.debug",
        applicationIds = SpiralShareUriPolicy.applicationIds("md.spiral.messenger.dev.debug"),
        providerAuthorities = setOf("md.spiral.messenger.dev.debug.fileprovider", "com.vendor.sdk.initprovider"),
        privateDirs = listOf(
            "/data/user/0/md.spiral.messenger.dev.debug",
            "/data/user/0/md.spiral.messenger.dev.debug/files",
            "/data/user/0/md.spiral.messenger.dev.debug/cache",
            "/data/user/0/md.spiral.messenger.dev.debug/no_backup",
        ),
    )

    private fun refusal(scheme: String?, authority: String?, providerPackage: String? = null) =
        SpiralShareUriPolicy.refusal(scheme, authority, providerPackage, own)

    @Test
    fun `the release id is ours as well as the running one`() {
        assertThat(SpiralShareUriPolicy.applicationIds("md.spiral.messenger.dev.debug"))
            .containsExactly("md.spiral.messenger.dev.debug", "md.spiral.messenger.dev")
        assertThat(SpiralShareUriPolicy.applicationIds("md.spiral.messenger")).containsExactly("md.spiral.messenger")
    }

    @Test
    fun `a file uri is refused`() {
        assertThat(refusal("file", null)).isEqualTo(ShareUriRefusal.NotContent)
        assertThat(refusal("file", "")).isEqualTo(ShareUriRefusal.NotContent)
    }

    @Test
    fun `an unknown scheme is refused, and so is content in another case`() {
        assertThat(refusal("android.resource", "com.other.app")).isEqualTo(ShareUriRefusal.NotContent)
        assertThat(refusal("https", "example.org")).isEqualTo(ShareUriRefusal.NotContent)
        assertThat(refusal(null, "com.other.app")).isEqualTo(ShareUriRefusal.NotContent)
        assertThat(refusal("CONTENT", "com.other.app")).isEqualTo(ShareUriRefusal.NotContent)
    }

    @Test
    fun `a content uri without authority is refused`() {
        assertThat(refusal("content", null)).isEqualTo(ShareUriRefusal.NoAuthority)
        assertThat(refusal("content", "")).isEqualTo(ShareUriRefusal.NoAuthority)
        assertThat(refusal("content", "0@")).isEqualTo(ShareUriRefusal.NoAuthority)
    }

    @Test
    fun `our file provider is refused, for the running id and the release one`() {
        assertThat(refusal("content", "md.spiral.messenger.dev.debug.fileprovider")).isEqualTo(ShareUriRefusal.OwnAuthority)
        assertThat(refusal("content", "md.spiral.messenger.dev.fileprovider")).isEqualTo(ShareUriRefusal.OwnAuthority)
    }

    @Test
    fun `an authority that starts with our id plus a suffix is refused`() {
        assertThat(refusal("content", "md.spiral.messenger.dev.debugx")).isEqualTo(ShareUriRefusal.OwnAuthority)
        assertThat(refusal("content", "md.spiral.messenger.dev.notifications.fileprovider")).isEqualTo(ShareUriRefusal.OwnAuthority)
        assertThat(refusal("content", "MD.Spiral.Messenger.Dev.FileProvider")).isEqualTo(ShareUriRefusal.OwnAuthority)
    }

    @Test
    fun `an authority with a user id in front is still ours`() {
        assertThat(refusal("content", "0@md.spiral.messenger.dev.debug.fileprovider")).isEqualTo(ShareUriRefusal.OwnAuthority)
        assertThat(refusal("content", "10@com.vendor.sdk.initprovider")).isEqualTo(ShareUriRefusal.OwnAuthority)
    }

    @Test
    fun `our own other provider is refused by its declared authority`() {
        assertThat(refusal("content", "com.vendor.sdk.initprovider")).isEqualTo(ShareUriRefusal.OwnAuthority)
    }

    @Test
    fun `a provider the system resolves to our package is refused`() {
        assertThat(refusal("content", "com.vendor.late.provider", providerPackage = "md.spiral.messenger.dev.debug"))
            .isEqualTo(ShareUriRefusal.OwnProvider)
        assertThat(refusal("content", "com.vendor.late.provider", providerPackage = "md.spiral.messenger.dev"))
            .isEqualTo(ShareUriRefusal.OwnProvider)
    }

    @Test
    fun `a picture from MediaStore and a file from a documents provider are accepted`() {
        assertThat(refusal("content", "media", providerPackage = "com.android.providers.media.module")).isNull()
        assertThat(refusal("content", "com.android.providers.downloads.documents", providerPackage = "com.android.providers.downloads"))
            .isNull()
        // A provider we can't see (package visibility) is another app's: ours always resolve
        assertThat(refusal("content", "com.other.app.provider", providerPackage = null)).isNull()
    }

    @Test
    fun `an opened file in our private storage is refused, however it is named`() {
        listOf(
            "/data/user/0/md.spiral.messenger.dev.debug/databases/session.sqlite",
            "/data/user/0/md.spiral.messenger.dev.debug/cache/../databases/x",
            "/data/user/0/md.spiral.messenger.dev.debug/cache/./logs/../../shared_prefs/keys.xml",
            "/data/user/0/md.spiral.messenger.dev.debug",
            "/data/data/md.spiral.messenger.dev.debug/shared_prefs/keys.xml",
            "/data/user/10/md.spiral.messenger.dev.debug/files/x",
            "/data/user_de/0/md.spiral.messenger.dev.debug/files/x",
            "/storage/emulated/0/../../../data/user/0/md.spiral.messenger.dev.debug/files/x",
        ).forEach { path ->
            assertThat(SpiralShareUriPolicy.pathRefusal(path, own)).isEqualTo(ShareUriRefusal.PrivatePath)
        }
    }

    @Test
    fun `an opened file elsewhere is accepted`() {
        listOf(
            "/storage/emulated/0/Pictures/cat.jpg",
            "/data/media/0/Download/report.pdf",
            "/data/user/0/md.spiral.messenger.dev.debugger/files/x",
            "/data/user/0/com.other.app/files/../cache/x",
            "pipe:[12345]",
            "anon_inode:[memfd]",
        ).forEach { path ->
            assertThat(SpiralShareUriPolicy.pathRefusal(path, own)).isNull()
        }
    }
}
