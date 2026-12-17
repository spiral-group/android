/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.yourdata

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.paths.SessionPaths
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Instant

/** W10 § 8.5: an export is written for the share sheet and is gone after it. */
class PersonalDataExportsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val now = Instant.parse("2026-11-28T10:15:30Z")
    private val sessionObserver = FakeSessionObserver()

    @Test
    fun `an export is the body as it came, under its own folder, and goes with that folder`() = runTest {
        val exports = anExports()
        val file = exports.write("""  {"export_metadata":{}}""".toResponseBody(), PersonalDataExports.Kind.Account, now)
        assertThat(file.name).isEqualTo("spiral-data-2026-11-28.json")
        assertThat(file.readText()).isEqualTo("""  {"export_metadata":{}}""")

        exports.discard(file)

        assertThat(file.parentFile!!.exists()).isFalse()
        assertThat(exportsOf(A_SESSION_ID).listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun `a body that isn't a JSON object is no export, and leaves nothing behind`() = runTest {
        val exports = anExports()
        val failure = runCatchingExceptions { exports.write("<html>502</html>".toResponseBody(), PersonalDataExports.Kind.Account, now) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(exportsOf(A_SESSION_ID).listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun `leftovers older than an hour go, newer ones stay`() = runTest {
        val exports = anExports()
        val old = exports.write("{}".toResponseBody(), PersonalDataExports.Kind.Account, now)
        old.parentFile!!.setLastModified(now.minusSeconds(3601).toEpochMilli())
        val recent = exports.write("{}".toResponseBody(), PersonalDataExports.Kind.Call(now), now)
        recent.parentFile!!.setLastModified(now.minusSeconds(60).toEpochMilli())

        exports.removeLeftovers(now)

        assertThat(old.exists()).isFalse()
        assertThat(recent.exists()).isTrue()
        assertThat(recent.name).isEqualTo("spiral-call-20261128T101530Z.json")
    }

    @Test
    fun `a write that fails or is cancelled half way leaves no part of the export`() = runTest {
        val exports = anExports()
        val broken = object : Source {
            private var sent = false

            override fun read(sink: Buffer, byteCount: Long): Long {
                if (sent) throw IOException("connection reset")
                sent = true
                sink.writeUtf8("""{"export_metadata":""")
                return 19
            }

            override fun timeout() = Timeout.NONE

            override fun close() = Unit
        }.buffer().asResponseBody()
        assertThat(runCatchingExceptions { exports.write(broken, PersonalDataExports.Kind.Account, now) }.exceptionOrNull())
            .isInstanceOf(IOException::class.java)
        assertThat(exportsOf(A_SESSION_ID).listFiles().orEmpty()).isEmpty()

        val cancelled = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long = throw CancellationException("the page went away")

            override fun timeout() = Timeout.NONE

            override fun close() = Unit
        }.buffer().asResponseBody()
        val cancellation = try {
            exports.write(cancelled, PersonalDataExports.Kind.Account, now)
            null
        } catch (e: CancellationException) {
            e
        }
        assertThat(cancellation).isNotNull()
        assertThat(exportsOf(A_SESSION_ID).listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun `the exports go when the account's session goes, a sign-out or a deletion, and the listener with them`() = runTest {
        val exports = anExports()
        val file = exports.write("{}".toResponseBody(), PersonalDataExports.Kind.Account, now)

        sessionObserver.onSessionDeleted("@someone-else:server.org")
        assertThat(file.exists()).isTrue()
        sessionObserver.onSessionDeleted(A_SESSION_ID.value)

        assertThat(exportsOf(A_SESSION_ID).exists()).isFalse()
        assertThat(sessionObserver.listeners).isEmpty()
    }

    // Hardening 5: the session graph, and the exports in it, is made anew with every recreated activity (a font size change)
    @Test
    fun `a new session graph over the same client adds no second listener, and the exports still go with the session`() = runTest {
        val client = aClient()
        val memory = PersonalDataExportsMemory()
        anExports(client, memory)
        val recreated = anExports(client, memory)
        assertThat(sessionObserver.listeners).hasSize(1)

        val file = recreated.write("{}".toResponseBody(), PersonalDataExports.Kind.Account, now)
        sessionObserver.onSessionDeleted(A_SESSION_ID.value)
        assertThat(file.exists()).isFalse()
        assertThat(sessionObserver.listeners).isEmpty()
    }

    @Test
    fun `a new client, a sign-in, listens for its own session`() = runTest {
        val memory = PersonalDataExportsMemory()
        anExports(aClient(), memory)
        anExports(aClient(), memory)
        assertThat(sessionObserver.listeners).hasSize(2)
    }

    // Hardening 6b: the exports were one folder for the device, so one account's sign-out removed another's open export
    @Test
    fun `an account's exports are its own - its sign-out leaves another account's open export, and takes all of its own`() = runTest {
        val other = SessionId("@other:server.org")
        val mine = anExports(aClient())
        val theirs = anExports(aClient(other))
        val myFile = mine.write("{}".toResponseBody(), PersonalDataExports.Kind.Account, now)
        val theirFile = theirs.write("{}".toResponseBody(), PersonalDataExports.Kind.Account, now)

        sessionObserver.onSessionDeleted(A_SESSION_ID.value)

        assertThat(myFile.exists()).isFalse()
        assertThat(exportsOf(A_SESSION_ID).exists()).isFalse()
        assertThat(theirFile.exists()).isTrue()
    }

    @Test
    fun `an export is in its account's session cache directory, which every end of the session deletes`() = runTest {
        val file = anExports().write("{}".toResponseBody(), PersonalDataExports.Kind.Account, now)
        assertThat(file.canonicalPath).startsWith(sessionCacheOf(A_SESSION_ID).canonicalPath + File.separator)
    }

    @Test
    fun `leftovers are another account's never`() = runTest {
        val mine = anExports(aClient())
        val theirs = anExports(aClient(SessionId("@other:server.org")))
        val theirFile = theirs.write("{}".toResponseBody(), PersonalDataExports.Kind.Account, now)
        // Old enough to be a leftover of its own account
        theirFile.parentFile!!.setLastModified(now.toEpochMilli())

        mine.removeLeftovers(now.plusSeconds(EXPORT_LEFTOVER_AGE.inWholeSeconds * 2))

        assertThat(theirFile.exists()).isTrue()
    }

    @Test
    fun `the device-wide folder of builds before hardening 6b goes with the leftovers`() = runTest {
        val old = File(folder.root, "${PersonalDataExports.FOLDER}/some-export/spiral-data-2026-11-28.json").apply {
            parentFile!!.mkdirs()
            writeText("{}")
        }

        anExports().removeLeftovers(now)

        assertThat(old.exists()).isFalse()
        assertThat(File(folder.root, PersonalDataExports.FOLDER).exists()).isFalse()
    }

    private fun sessionCacheOf(sessionId: SessionId) = File(folder.root, "sessions/${sessionId.value.hashCode()}")

    private fun exportsOf(sessionId: SessionId) = File(sessionCacheOf(sessionId), PersonalDataExports.FOLDER)

    /** A client whose session's cache directory is its own, as `SessionPathsFactory` makes them. */
    private fun aClient(sessionId: SessionId = A_SESSION_ID) = FakeMatrixClient(
        sessionId = sessionId,
        sessionPaths = SessionPaths(fileDirectory = File(folder.root, "files"), cacheDirectory = sessionCacheOf(sessionId)),
    )

    private fun TestScope.anExports(
        client: FakeMatrixClient = aClient(),
        memory: PersonalDataExportsMemory = PersonalDataExportsMemory(),
    ) = PersonalDataExports(
        appCache = folder.root,
        dispatchers = testCoroutineDispatchers(),
        matrixClient = client,
        sessionObserver = sessionObserver,
        memory = memory,
    )
}
