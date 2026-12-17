/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.share.impl

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import com.google.common.truth.Truth.assertThat
import io.element.android.features.share.api.UriToShare
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.FileNotFoundException

/** Security baseline F4: a shared file whose provider opens one of our private files is not sent. */
class DefaultSpiralSharedFileGuardTest : RobolectricTest() {
    private val app get() = RuntimeEnvironment.getApplication()
    private val first = UriToShare("content://$AUTHORITY/first".toUri(), "image/jpeg")
    private val second = UriToShare("content://$AUTHORITY/second".toUri(), "image/jpeg")

    @Test
    fun `a file opened under our data folder, reached through dot-dot, is refused`() = runTest {
        Robolectric.setupContentProvider(FileProvidingContentProvider::class.java, AUTHORITY)
        val guard = guard(paths = listOf("${app.dataDir.path}/cache/../databases/x"))
        assertThat(guard.check(listOf(first)).sendable).isEmpty()
    }

    @Test
    fun `a file opened under our files, cache or no-backup folder is refused`() = runTest {
        Robolectric.setupContentProvider(FileProvidingContentProvider::class.java, AUTHORITY)
        listOf(app.filesDir, app.cacheDir, app.noBackupFilesDir).forEach { dir ->
            assertThat(guard(paths = listOf("${dir.canonicalPath}/x")).check(listOf(first)).sendable).isEmpty()
        }
    }

    @Test
    fun `a file opened elsewhere goes on`() = runTest {
        Robolectric.setupContentProvider(FileProvidingContentProvider::class.java, AUTHORITY)
        val guard = guard(paths = listOf("/storage/emulated/0/Pictures/cat.jpg"))
        assertThat(guard.check(listOf(first))).isEqualTo(SharedFilesCheck(listOf(first), withheld = false))
    }

    @Test
    fun `of one private and one other file only the other goes on`() = runTest {
        Robolectric.setupContentProvider(FileProvidingContentProvider::class.java, AUTHORITY)
        val guard = guard(paths = listOf("${app.dataDir.path}/shared_prefs/keys.xml", "/storage/emulated/0/Download/a.pdf"))
        assertThat(guard.check(listOf(first, second))).isEqualTo(SharedFilesCheck(listOf(second), withheld = false))
    }

    @Test
    fun `a file that cannot be opened goes on, so that the upload fails loudly`() = runTest {
        Robolectric.setupContentProvider(FailingContentProvider::class.java, AUTHORITY)
        assertThat(guard(paths = emptyList()).check(listOf(first))).isEqualTo(SharedFilesCheck(listOf(first), withheld = false))
    }

    @Test
    fun `a file opened whose place can't be told is withheld, and the check says so`() = runTest {
        Robolectric.setupContentProvider(FileProvidingContentProvider::class.java, AUTHORITY)
        val guard = guard(paths = listOf(null, "/storage/emulated/0/Download/a.pdf"))
        assertThat(guard.check(listOf(first, second))).isEqualTo(SharedFilesCheck(listOf(second), withheld = true))
    }

    @Test
    fun `a file opened under our code cache or device-protected data folder is refused`() = runTest {
        Robolectric.setupContentProvider(FileProvidingContentProvider::class.java, AUTHORITY)
        listOf(app.codeCacheDir, app.createDeviceProtectedStorageContext().dataDir).forEach { dir ->
            assertThat(guard(paths = listOf("${dir.path}/x")).check(listOf(first)).sendable).isEmpty()
        }
    }

    private fun TestScope.guard(paths: List<String?>) = DefaultSpiralSharedFileGuard(
        context = app,
        dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
    ).apply {
        val answers = ArrayDeque(paths)
        openFilePath = { answers.removeFirst() }
    }

    class FileProvidingContentProvider : ContentProvider() {
        override fun onCreate() = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = File.createTempFile("shared", ".jpg").apply { deleteOnExit() }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri) = "image/jpeg"

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? =
            null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    class FailingContentProvider : ContentProvider() {
        override fun onCreate() = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = throw FileNotFoundException()

        override fun getType(uri: Uri) = "image/jpeg"

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? =
            null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private companion object {
        const val AUTHORITY = "com.other.app.provider"
    }
}
