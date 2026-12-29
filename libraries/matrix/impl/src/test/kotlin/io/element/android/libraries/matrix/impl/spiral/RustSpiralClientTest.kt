/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.exception.ClientException
import io.element.android.libraries.matrix.api.exception.ErrorKind
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.spiral.media.SpiralArtifactFetchException
import io.element.android.libraries.matrix.api.spiral.media.SpiralEncryptedUpload
import io.element.android.libraries.matrix.api.spiral.presence.SpiralLastSeen
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceState
import io.element.android.libraries.matrix.api.spiral.presence.SpiralUserPresence
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustUserProfile
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiClient
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.EncryptedUpload
import org.matrix.rustcomponents.sdk.PresenceLastSeen
import org.matrix.rustcomponents.sdk.PresenceState
import org.matrix.rustcomponents.sdk.SpiralContactProfileAnswer
import org.matrix.rustcomponents.sdk.UserPresence
import org.matrix.rustcomponents.sdk.UserProfile
import kotlin.time.Duration.Companion.milliseconds
import org.matrix.rustcomponents.sdk.ClientException as RustClientException
import org.matrix.rustcomponents.sdk.ErrorKind as RustErrorKind
import org.matrix.rustcomponents.sdk.SpiralAccountKind as RustSpiralAccountKind
import org.matrix.rustcomponents.sdk.SpiralArtifactFetchException as RustSpiralArtifactFetchException

class RustSpiralClientTest {
    @Test
    fun `an exact presence is mapped`() = runTest {
        val sut = createRustSpiralClient(
            FakeFfiClient(
                getUserPresenceResult = { userId ->
                    UserPresence(
                        userId = userId,
                        presence = PresenceState.ONLINE,
                        statusMsg = "In a call",
                        lastActiveAgoMs = 2500u,
                        currentlyActive = true,
                        lastSeen = null,
                    )
                }
            )
        )
        assertThat(sut.presence.getPresence(A_USER_ID_2).getOrThrow()).isEqualTo(
            SpiralUserPresence(
                userId = A_USER_ID_2,
                state = SpiralPresenceState.ONLINE,
                statusMessage = "In a call",
                lastActiveAgo = 2500.milliseconds,
                currentlyActive = true,
                lastSeen = null,
            )
        )
    }

    @Test
    fun `every coarse answer is mapped`() = runTest {
        val expected = mapOf(
            PresenceLastSeen.RECENTLY to SpiralLastSeen.RECENTLY,
            PresenceLastSeen.WITHIN_WEEK to SpiralLastSeen.WITHIN_WEEK,
            PresenceLastSeen.WITHIN_MONTH to SpiralLastSeen.WITHIN_MONTH,
            PresenceLastSeen.LONG_AGO to SpiralLastSeen.LONG_AGO,
        )
        assertThat(expected.keys).containsExactlyElementsIn(PresenceLastSeen.entries)
        expected.forEach { (rust, ours) ->
            val sut = createRustSpiralClient(
                FakeFfiClient(getUserPresenceResult = { UserPresence(it, PresenceState.OFFLINE, null, null, null, rust) })
            )
            val presence = sut.presence.getPresence(A_USER_ID_2).getOrThrow()
            assertThat(presence.lastSeen).isEqualTo(ours)
            assertThat(presence.lastActiveAgo).isNull()
            assertThat(presence.currentlyActive).isNull()
        }
    }

    @Test
    fun `a forbidden presence is told from other failures`() = runTest {
        val sut = createRustSpiralClient(
            FakeFfiClient(getUserPresenceResult = { throw RustClientException.MatrixApi(RustErrorKind.Forbidden, "M_FORBIDDEN", "no", null) })
        )
        val failure = sut.presence.getPresence(A_USER_ID_2).exceptionOrNull()
        assertThat((failure as ClientException.MatrixApi).kind).isEqualTo(ErrorKind.Forbidden)
    }

    @Test
    fun `own presence is set with the state asked for`() = runTest {
        val setPresence = lambdaRecorder<PresenceState, Boolean, Unit> { _, _ -> }
        val sut = createRustSpiralClient(FakeFfiClient(setPresenceResult = setPresence))
        assertThat(sut.presence.setOwnPresence(SpiralPresenceState.ONLINE, immediate = true).isSuccess).isTrue()
        assertThat(sut.presence.setOwnPresence(SpiralPresenceState.UNAVAILABLE, immediate = false).isSuccess).isTrue()
        assertThat(sut.presence.setOwnPresence(SpiralPresenceState.OFFLINE, immediate = true).isSuccess).isTrue()
        setPresence.assertions().isCalledExactly(3).withSequence(
            listOf(value(PresenceState.ONLINE), value(true)),
            listOf(value(PresenceState.UNAVAILABLE), value(false)),
            listOf(value(PresenceState.OFFLINE), value(true)),
        )
    }

    @Test
    fun `a profile field that is not set is no failure`() = runTest {
        val sut = createRustSpiralClient(FakeFfiClient(ownProfileFieldResult = { null }))
        assertThat(sut.profileFields.get("io.spiral.bio")).isEqualTo(Result.success(null))
    }

    @Test
    fun `a profile field that could not be read is a failure`() = runTest {
        val sut = createRustSpiralClient(FakeFfiClient(ownProfileFieldResult = { throw RustClientException.Generic("offline", null) }))
        assertThat(sut.profileFields.get("io.spiral.bio").exceptionOrNull()).isInstanceOf(ClientException.Generic::class.java)
    }

    @Test
    fun `profile fields are written, deleted and checked`() = runTest {
        val set = lambdaRecorder<String, String, Unit> { _, _ -> }
        val delete = lambdaRecorder<String, Unit> { }
        val sut = createRustSpiralClient(
            FakeFfiClient(
                canSetProfileFieldResult = { it == "io.spiral.bio" },
                setOwnProfileFieldResult = set,
                deleteOwnProfileFieldResult = delete,
            )
        )
        assertThat(sut.profileFields.canSet("io.spiral.bio")).isEqualTo(Result.success(true))
        assertThat(sut.profileFields.canSet("m.tz")).isEqualTo(Result.success(false))
        assertThat(sut.profileFields.set("io.spiral.bio", "Hi").isSuccess).isTrue()
        assertThat(sut.profileFields.delete("io.spiral.bio").isSuccess).isTrue()
        set.assertions().isCalledOnce().with(value("io.spiral.bio"), value("Hi"))
        delete.assertions().isCalledOnce().with(value("io.spiral.bio"))
    }

    @Test
    fun `an upload gives what a message needs`() = runTest {
        val sut = createRustSpiralClient(FakeFfiClient(uploadEncryptedMediaResult = { EncryptedUpload("mxc://a/b", """{"url":"mxc://a/b"}""") }))
        assertThat(sut.uploadEncryptedMedia(byteArrayOf(1))).isEqualTo(
            Result.success(SpiralEncryptedUpload("mxc://a/b", """{"url":"mxc://a/b"}"""))
        )
    }

    @Test
    fun `nobody ignored is told from not knowing`() = runTest {
        assertThat(createRustSpiralClient(FakeFfiClient(ignoredUsersResult = { emptyList() })).fetchIgnoredUsers())
            .isEqualTo(Result.success(emptyList<UserId>()))
        assertThat(createRustSpiralClient(FakeFfiClient(ignoredUsersResult = { listOf(A_USER_ID_2.value) })).fetchIgnoredUsers())
            .isEqualTo(Result.success(listOf(A_USER_ID_2)))
        val failing = createRustSpiralClient(FakeFfiClient(ignoredUsersResult = { throw RustClientException.Generic("offline", null) }))
        assertThat(failing.fetchIgnoredUsers().exceptionOrNull()).isInstanceOf(ClientException.Generic::class.java)
    }

    @Test
    fun `a post's artifact is the SDK's bounded read, and each of its failures is ours, its text left out`() = runTest {
        val source = MediaSource("mxc://server/artifact")
        val bytes = byteArrayOf(1, 2, 3)
        assertThat(createRustSpiralClient(FakeFfiClient(spiralPostArtifactFetchResult = { bytes })).fetchPostArtifact(source).getOrThrow())
            .isEqualTo(bytes)

        suspend fun failure(exception: Exception) =
            createRustSpiralClient(FakeFfiClient(spiralPostArtifactFetchResult = { throw exception })).fetchPostArtifact(source).exceptionOrNull()

        val tooLarge = failure(RustSpiralArtifactFetchException.TooLarge(atLeast = 5_000_001u))
        assertThat((tooLarge as SpiralArtifactFetchException.TooLarge).atLeast).isEqualTo(5_000_001L)
        assertThat((failure(RustSpiralArtifactFetchException.TooLarge(atLeast = ULong.MAX_VALUE)) as SpiralArtifactFetchException.TooLarge).atLeast)
            .isEqualTo(Long.MAX_VALUE)
        assertThat(failure(RustSpiralArtifactFetchException.NotFound())).isInstanceOf(SpiralArtifactFetchException.NotFound::class.java)
        val undecryptable = failure(RustSpiralArtifactFetchException.Undecryptable(msg = "hash mismatch"))
        assertThat(undecryptable).isInstanceOf(SpiralArtifactFetchException.Undecryptable::class.java)
        assertThat(undecryptable).hasMessageThat().isNull()
        val unavailable = failure(RustSpiralArtifactFetchException.Unavailable(msg = "timed out"))
        assertThat(unavailable).isInstanceOf(SpiralArtifactFetchException.Unavailable::class.java)
        assertThat(unavailable).hasMessageThat().isNull()
        assertThat(failure(IllegalStateException("destroyed"))).isInstanceOf(ClientException::class.java)
    }

    @Test
    fun `who an account is is Rust's answer for the session's own server, kind for kind`() = runTest {
        val asked = mutableListOf<Pair<String, String>>()
        val answers = RustSpiralAccountKind.entries.associateBy { "@${it.name.lowercase()}:spiral.md" }
        val sut = RustSpiralClient(
            client = FakeFfiClient(),
            dispatcher = testCoroutineDispatchers().io,
            ownServerName = "spiral.md",
            accountKindOf = { userId, server ->
                asked += userId to server
                answers.getValue(userId)
            },
        )
        assertThat(answers.keys.map(sut::accountKind)).containsExactly(
            SpiralAccountKind.PERSON,
            SpiralAccountKind.ASSISTANT,
            SpiralAccountKind.AGENT,
            SpiralAccountKind.BRIDGE,
            SpiralAccountKind.SERVICE,
        ).inOrder()
        assertThat(asked.map { it.second }.distinct()).containsExactly("spiral.md")
    }

    @Test
    fun `the session's own server is the SDK's answer, and its failure is ours`() = runTest {
        // What the SDK says now, not the server the client was built with
        val sut = createRustSpiralClient(FakeFfiClient(userIdServerNameResult = { "spiral.md" }))
        assertThat(sut.ownServerName().getOrNull()).isEqualTo("spiral.md")

        val failing = createRustSpiralClient(FakeFfiClient(userIdServerNameResult = { throw RustClientException.Generic("no session", null) }))
        assertThat(failing.ownServerName().exceptionOrNull()).isInstanceOf(ClientException.Generic::class.java)
    }

    // The operator, 2026-12-21: only the homeserver's «not found» takes a match away
    @Test
    fun `whether a contact's match stays is Rust's answer to how their profile's read ended`() = runTest {
        val asked = mutableListOf<SpiralContactProfileAnswer>()
        val read = mutableListOf<String>()
        listOf<() -> UserProfile>(
            { aRustUserProfile() },
            { throw RustClientException.MatrixApi(RustErrorKind.NotFound, "M_NOT_FOUND", "no", null) },
            { throw RustClientException.MatrixApi(RustErrorKind.Forbidden, "M_FORBIDDEN", "no", null) },
            { throw RustClientException.Generic("offline", null) },
        ).forEachIndexed { index, profile ->
            val client = FakeFfiClient(getProfileResult = {
                read += it
                profile()
            })
            val sut = createRustSpiralClient(client, matchStays = {
                asked += it
                index != 1
            })
            assertThat(sut.contactMatchStays(A_USER_ID_2)).isEqualTo(index != 1)
        }
        assertThat(asked).containsExactly(
            SpiralContactProfileAnswer.Found,
            SpiralContactProfileAnswer.Refused("M_NOT_FOUND"),
            SpiralContactProfileAnswer.Refused("M_FORBIDDEN"),
            SpiralContactProfileAnswer.NoAnswer,
        ).inOrder()
        assertThat(read.toSet()).containsExactly(A_USER_ID_2.value)
    }

    private fun TestScope.createRustSpiralClient(
        client: Client = FakeFfiClient(userId = A_USER_ID.value),
        matchStays: (SpiralContactProfileAnswer) -> Boolean = { error("not asked") },
    ) = RustSpiralClient(client, testCoroutineDispatchers().io, ownServerName = "server.org", matchStays = matchStays) { _, _ -> error("not asked") }
}
