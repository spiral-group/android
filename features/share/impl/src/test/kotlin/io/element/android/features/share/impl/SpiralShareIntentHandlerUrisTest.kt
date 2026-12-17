/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.share.impl

import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.features.share.api.ShareIntentData
import io.element.android.features.share.api.UriToShare
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Security baseline F4: an incoming share reads only other apps' `content://` URIs. */
class SpiralShareIntentHandlerUrisTest : RobolectricTest() {
    private val app get() = RuntimeEnvironment.getApplication()
    private val pkg get() = app.packageName

    // Robolectric serves `content://media` itself; the policy test holds that authority, this one MediaStore as the picker hands it
    private val mediaStoreImage = "content://com.android.providers.media.documents/document/image%3A1000000034".toUri()
    private val downloadsDocument = "content://com.android.providers.downloads.documents/document/msf%3A1000000018".toUri()

    @Test
    fun `a file uri into our own databases is refused`() {
        assertRefused("file:///data/user/0/$pkg/databases/x".toUri())
    }

    @Test
    fun `our own file provider is refused`() {
        assertRefused("content://$pkg.fileprovider/cache/logs/logs-0.log.gz".toUri())
        assertRefused("content://0@$pkg.fileprovider/cache/logs/logs-0.log.gz".toUri())
    }

    @Test
    fun `our own other provider, under an authority that isn't our id, is refused`() {
        shadowOf(app.packageManager).addOrUpdateProvider(
            ProviderInfo().apply {
                authority = "com.vendor.sdk.initprovider"
                packageName = pkg
                name = EmptyProvider::class.java.name
            }
        )
        assertRefused("content://com.vendor.sdk.initprovider/anything".toUri())
    }

    @Test
    fun `an authority that starts with our id plus a suffix is refused`() {
        assertRefused("content://${pkg}x.provider/f".toUri())
    }

    @Test
    fun `an unknown scheme is refused`() {
        assertRefused("android.resource://$pkg/raw/x".toUri())
        assertRefused("https://example.org/x.jpg".toUri())
    }

    @Test
    fun `a picture from MediaStore and a file from a documents provider are shared`() {
        listOf(mediaStoreImage, downloadsDocument).forEach { uri ->
            val result = createHandler().handleIncomingShareIntent(aSendIntent(uri))
            assertThat(result).isEqualTo(ShareIntentData.Uris(text = null, uris = listOf(UriToShare(uri, "image/jpeg"))))
        }
    }

    @Test
    fun `of one bad and one good uri only the good one goes on, and only it is granted`() {
        val bad = "file:///data/user/0/$pkg/shared_prefs/keys.xml".toUri()
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(bad, mediaStoreImage))
        }
        givenAnApplicationHandling(intent)
        val context = GrantRecordingContext(app)
        val result = DefaultShareIntentHandler(context).handleIncomingShareIntent(intent)
        assertThat(result).isEqualTo(ShareIntentData.Uris(text = null, uris = listOf(UriToShare(mediaStoreImage, "image/jpeg"))))
        assertThat(context.granted).containsExactly(mediaStoreImage)
    }

    @Test
    fun `a refused uri is never granted, and with none left the share has no file, as one without any`() {
        val intent = aSendIntent("content://$pkg.fileprovider/cache/x".toUri()).apply {
            putExtra(Intent.EXTRA_TEXT, "a caption")
        }
        givenAnApplicationHandling(intent)
        val context = GrantRecordingContext(app)
        val result = DefaultShareIntentHandler(context).handleIncomingShareIntent(intent)
        assertThat(context.granted).isEmpty()
        assertThat(result).isEqualTo(ShareIntentData.Uris(text = "a caption", uris = emptyList()))
    }

    // Android 10 without the 2020 security patch still trusts a parcelled part's decoded form (later ones keep one form only); the
    // app runs there too
    @Config(sdk = [29])
    @Test
    fun `a uri whose authority reads other than its text is judged by its text, and goes on as its text`() {
        // As a parcel can carry it: an authority part whose decoded form (another app's) isn't what its encoded form says (ours)
        val forged = aUriWithAuthority(encoded = "$pkg.fileprovider", decoded = "com.android.providers.downloads.documents", path = "cache/x")
        assertThat(forged.authority).isEqualTo("com.android.providers.downloads.documents")
        assertThat(SpiralShareUris(app).accepted(listOf(forged))).isEmpty()
        assertRefused(forged)

        // The other way round, what goes on is the uri its text says, never the one read by its parts
        val other = aUriWithAuthority(encoded = "com.android.providers.downloads.documents", decoded = "$pkg.fileprovider", path = "document/1")
        val accepted = SpiralShareUris(app).accepted(listOf(other)).single()
        assertThat(accepted.authority).isEqualTo("com.android.providers.downloads.documents")
    }

    /** A hierarchical `content://` uri whose authority part holds [encoded] and [decoded] that disagree, as `Uri.CREATOR` reads one. */
    private fun aUriWithAuthority(encoded: String, decoded: String, path: String): Uri {
        val partClass = Class.forName("android.net.Uri\$Part")
        val part = partClass.getDeclaredMethod("from", String::class.java, String::class.java)
            .apply { isAccessible = true }
            .invoke(null, encoded, decoded)
        val builder = Uri.Builder().scheme("content")
        Uri.Builder::class.java.getDeclaredMethod("authority", partClass)
            .apply { isAccessible = true }
            .invoke(builder, part)
        return builder.appendEncodedPath(path).build()
    }

    private fun assertRefused(uri: Uri) {
        val intent = aSendIntent(uri)
        givenAnApplicationHandling(intent)
        val context = GrantRecordingContext(app)
        val result = DefaultShareIntentHandler(context).handleIncomingShareIntent(intent)
        assertThat(result).isEqualTo(ShareIntentData.Uris(text = null, uris = emptyList()))
        assertThat(context.granted).isEmpty()
    }

    private fun createHandler() = DefaultShareIntentHandler(context = app)

    private fun aSendIntent(uri: Uri) = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
    }

    private fun givenAnApplicationHandling(intent: Intent) {
        val componentName = ComponentName(A_PACKAGE_NAME, AN_ACTIVITY_NAME)
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(componentName)
            addIntentFilterForActivity(
                componentName,
                IntentFilter(intent.action).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataType(intent.type)
                }
            )
        }
    }

    class EmptyProvider : ContentProvider() {
        override fun onCreate() = true

        override fun getType(uri: Uri): String? = null

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? =
            null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private class GrantRecordingContext(context: Context) : ContextWrapper(context) {
        val granted = mutableListOf<Uri>()

        override fun grantUriPermission(toPackage: String, uri: Uri, modeFlags: Int) {
            granted += uri
        }
    }

    private companion object {
        const val A_PACKAGE_NAME = "io.element.android.x"
        const val AN_ACTIVITY_NAME = "io.element.android.x.MainActivity"
    }
}
