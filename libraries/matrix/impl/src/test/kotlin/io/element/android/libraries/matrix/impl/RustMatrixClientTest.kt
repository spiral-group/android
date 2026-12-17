/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.matrix.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.data.bytes
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.paths.SessionPaths
import io.element.android.libraries.matrix.api.spiral.AccountEnd
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustUserProfile
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiClient
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSpiralPlatformSync
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSyncService
import io.element.android.libraries.matrix.impl.room.FakeTimelineEventFilterFactory
import io.element.android.libraries.matrix.impl.search.RustSearchBackfillService
import io.element.android.libraries.matrix.impl.search.workmanager.SearchBackfillRequestBuilder
import io.element.android.libraries.matrix.impl.spiral.platform.RustSpiralPlatform
import io.element.android.libraries.matrix.test.AN_AVATAR_URL
import io.element.android.libraries.matrix.test.A_DEVICE_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.A_USER_NAME
import io.element.android.libraries.matrix.test.scanner.FakeContentScanner
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.workmanager.api.WorkManagerRequestWrapper
import io.element.android.libraries.workmanager.test.FakeWorkManagerScheduler
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.lambda.any
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientDelegate
import org.matrix.rustcomponents.sdk.ClientException
import org.matrix.rustcomponents.sdk.CreateRoomParameters
import org.matrix.rustcomponents.sdk.IgnoredUsersListener
import org.matrix.rustcomponents.sdk.MediaSource
import org.matrix.rustcomponents.sdk.RoomHistoryVisibility
import org.matrix.rustcomponents.sdk.StoreSizes
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

private const val AN_ACCOUNT_DATA_EVENT_TYPE = "org.example.custom"
private const val AN_ACCOUNT_DATA_CONTENT = """{"key":"value"}"""

class RustMatrixClientTest {
    @Test
    fun `ensure that sessionId and deviceId can be retrieved from the client`() = runTest {
        createRustMatrixClient().run {
            assertThat(sessionId).isEqualTo(A_USER_ID)
            assertThat(deviceId).isEqualTo(A_DEVICE_ID)
            destroy()
        }
    }

    @Test
    fun `clear cache invokes the method clearCaches from the client and close it`() = runTest {
        val clearCachesResult = lambdaRecorder<Unit> { }
        val closeResult = lambdaRecorder<Unit> { }
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                clearCachesResult = clearCachesResult,
                closeResult = closeResult,
            )
        )
        client.clearCache()
        clearCachesResult.assertions().isCalledOnce()
        closeResult.assertions().isCalledOnce()
        client.destroy()
    }

    @Test
    fun `retrieving the UserProfile updates the database`() = runTest {
        val profilePersisted = CompletableDeferred<Unit>()
        val updateUserProfileResult = lambdaRecorder<String, String?, String?, String?, Unit> { _, _, _, _ -> profilePersisted.complete(Unit) }
        val getMediaThumbnailResult = lambdaRecorder<MediaSource, ULong, ULong, ByteArray> { _, _, _ -> byteArrayOf(1, 2, 3) }
        val sessionStore = InMemorySessionStore(
            initialList = listOf(
                aSessionData(
                    sessionId = A_USER_ID.value,
                    userDisplayName = null,
                    userAvatarUrl = null,
                )
            ),
            updateUserProfileResult = updateUserProfileResult,
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                getProfileResult = { userId -> aRustUserProfile(userId = userId, displayName = A_USER_NAME, avatarUrl = AN_AVATAR_URL) },
                getMediaThumbnailResult = getMediaThumbnailResult,
            ),
            sessionStore = sessionStore,
        )
        profilePersisted.await()
        getMediaThumbnailResult.assertions().isCalledOnce()
            .with(any(), value(240uL), value(240uL))
        updateUserProfileResult.assertions().isCalledOnce()
            .with(
                value(A_USER_ID.value),
                value(A_USER_NAME),
                value(AN_AVATAR_URL),
                value("AQID"),
            )
        client.destroy()
    }

    @Test
    fun `retrieving the UserProfile does not download the avatar again if it has not changed`() = runTest {
        val profilePersisted = CompletableDeferred<Unit>()
        val updateUserProfileResult = lambdaRecorder<String, String?, String?, String?, Unit> { _, _, _, _ -> profilePersisted.complete(Unit) }
        val getMediaThumbnailResult = lambdaRecorder<MediaSource, ULong, ULong, ByteArray> { _, _, _ -> byteArrayOf(1, 2, 3) }
        val sessionStore = InMemorySessionStore(
            initialList = listOf(
                aSessionData(
                    sessionId = A_USER_ID.value,
                    userDisplayName = A_USER_NAME,
                    userAvatarUrl = AN_AVATAR_URL,
                    userAvatarData = "storedData",
                )
            ),
            updateUserProfileResult = updateUserProfileResult,
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                getProfileResult = { userId -> aRustUserProfile(userId = userId, displayName = A_USER_NAME, avatarUrl = AN_AVATAR_URL) },
                getMediaThumbnailResult = getMediaThumbnailResult,
            ),
            sessionStore = sessionStore,
        )
        profilePersisted.await()
        getMediaThumbnailResult.assertions().isNeverCalled()
        updateUserProfileResult.assertions().isCalledOnce()
            .with(
                value(A_USER_ID.value),
                value(A_USER_NAME),
                value(AN_AVATAR_URL),
                value("storedData"),
            )
        client.destroy()
    }

    @Test
    fun `retrieving the UserProfile downloads the avatar again if the previous download failed`() = runTest {
        val profilePersisted = CompletableDeferred<Unit>()
        val updateUserProfileResult = lambdaRecorder<String, String?, String?, String?, Unit> { _, _, _, _ -> profilePersisted.complete(Unit) }
        val getMediaThumbnailResult = lambdaRecorder<MediaSource, ULong, ULong, ByteArray> { _, _, _ -> byteArrayOf(1, 2, 3) }
        val sessionStore = InMemorySessionStore(
            initialList = listOf(
                aSessionData(
                    sessionId = A_USER_ID.value,
                    userDisplayName = A_USER_NAME,
                    userAvatarUrl = AN_AVATAR_URL,
                    userAvatarData = null,
                )
            ),
            updateUserProfileResult = updateUserProfileResult,
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                getProfileResult = { userId -> aRustUserProfile(userId = userId, displayName = A_USER_NAME, avatarUrl = AN_AVATAR_URL) },
                getMediaThumbnailResult = getMediaThumbnailResult,
            ),
            sessionStore = sessionStore,
        )
        profilePersisted.await()
        getMediaThumbnailResult.assertions().isCalledOnce()
        updateUserProfileResult.assertions().isCalledOnce()
            .with(
                value(A_USER_ID.value),
                value(A_USER_NAME),
                value(AN_AVATAR_URL),
                value("AQID"),
            )
        client.destroy()
    }

    @Test
    fun `retrieving the UserProfile clears the avatar data if the avatar download fails`() = runTest {
        val profilePersisted = CompletableDeferred<Unit>()
        val updateUserProfileResult = lambdaRecorder<String, String?, String?, String?, Unit> { _, _, _, _ -> profilePersisted.complete(Unit) }
        val getMediaThumbnailResult = lambdaRecorder<MediaSource, ULong, ULong, ByteArray> { _, _, _ -> error("Download failed") }
        val sessionStore = InMemorySessionStore(
            initialList = listOf(
                aSessionData(
                    sessionId = A_USER_ID.value,
                    userDisplayName = A_USER_NAME,
                    userAvatarUrl = "mxc://server.org/previousAvatar",
                    userAvatarData = "previousData",
                )
            ),
            updateUserProfileResult = updateUserProfileResult,
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                getProfileResult = { userId -> aRustUserProfile(userId = userId, displayName = A_USER_NAME, avatarUrl = AN_AVATAR_URL) },
                getMediaThumbnailResult = getMediaThumbnailResult,
            ),
            sessionStore = sessionStore,
        )
        profilePersisted.await()
        getMediaThumbnailResult.assertions().isCalledOnce()
        updateUserProfileResult.assertions().isCalledOnce()
            .with(
                value(A_USER_ID.value),
                value(A_USER_NAME),
                value(AN_AVATAR_URL),
                value(null),
            )
        client.destroy()
    }

    @Test
    fun `retrieving the UserProfile without avatar clears the avatar data`() = runTest {
        val profilePersisted = CompletableDeferred<Unit>()
        val updateUserProfileResult = lambdaRecorder<String, String?, String?, String?, Unit> { _, _, _, _ -> profilePersisted.complete(Unit) }
        val getMediaThumbnailResult = lambdaRecorder<MediaSource, ULong, ULong, ByteArray> { _, _, _ -> byteArrayOf(1, 2, 3) }
        val sessionStore = InMemorySessionStore(
            initialList = listOf(
                aSessionData(
                    sessionId = A_USER_ID.value,
                    userDisplayName = A_USER_NAME,
                    userAvatarUrl = AN_AVATAR_URL,
                    userAvatarData = "storedData",
                )
            ),
            updateUserProfileResult = updateUserProfileResult,
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                getProfileResult = { userId -> aRustUserProfile(userId = userId, displayName = A_USER_NAME, avatarUrl = null) },
                getMediaThumbnailResult = getMediaThumbnailResult,
            ),
            sessionStore = sessionStore,
        )
        profilePersisted.await()
        getMediaThumbnailResult.assertions().isNeverCalled()
        updateUserProfileResult.assertions().isCalledOnce()
            .with(
                value(A_USER_ID.value),
                value(A_USER_NAME),
                value(null),
                value(null),
            )
        client.destroy()
    }

    @Test
    fun `getDatabaseSizes returns the database sizes`() = runTest {
        val client = createRustMatrixClient(
            client = FakeFfiClient(getStoreSizesResult = {
                StoreSizes(
                    cryptoStore = null,
                    stateStore = 10uL,
                    eventCacheStore = 11uL,
                    mediaStore = 12uL,
                    searchIndex = 13uL,
                )
            })
        )

        client.getDatabaseSizes().getOrThrow().run {
            assertThat(cryptoStore).isNull()
            assertThat(stateStore).isEqualTo(10.bytes)
            assertThat(eventCacheStore).isEqualTo(11.bytes)
            assertThat(mediaStore).isEqualTo(12.bytes)
            assertThat(searchIndex).isEqualTo(13.bytes)
        }
    }

    @Test
    fun `createDM overrides room history visibility to invited`() = runTest {
        var createParameters: CreateRoomParameters? = null
        val createRoomLambda = lambdaRecorder<CreateRoomParameters, String> {
            createParameters = it
            A_ROOM_ID.value
        }
        val client = createRustMatrixClient(
            client = FakeFfiClient(createRoomResult = createRoomLambda)
        )

        client.createDM(userId = A_USER_ID, isEncrypted = true)

        createRoomLambda.assertions().isCalledOnce()
        assertThat(createParameters?.historyVisibilityOverride).isEqualTo(RoomHistoryVisibility.Invited)
    }

    @Test
    fun `getAccountData returns the raw content provided by the client`() = runTest {
        val accountDataResult = lambdaRecorder<String, String?> { AN_ACCOUNT_DATA_CONTENT }
        val client = createRustMatrixClient(
            client = FakeFfiClient(accountDataResult = accountDataResult)
        )

        assertThat(client.getAccountData(AN_ACCOUNT_DATA_EVENT_TYPE).getOrThrow()).isEqualTo(AN_ACCOUNT_DATA_CONTENT)
        accountDataResult.assertions().isCalledOnce().with(value(AN_ACCOUNT_DATA_EVENT_TYPE))
        client.destroy()
    }

    @Test
    fun `setAccountData forwards the event type and the raw content to the client`() = runTest {
        val setAccountDataResult = lambdaRecorder<String, String, Unit> { _, _ -> }
        val client = createRustMatrixClient(
            client = FakeFfiClient(setAccountDataResult = setAccountDataResult)
        )

        assertThat(client.setAccountData(AN_ACCOUNT_DATA_EVENT_TYPE, AN_ACCOUNT_DATA_CONTENT).isSuccess).isTrue()
        setAccountDataResult.assertions().isCalledOnce().with(value(AN_ACCOUNT_DATA_EVENT_TYPE), value(AN_ACCOUNT_DATA_CONTENT))
        client.destroy()
    }

    @Test
    fun `ignoredUsersFlow uses the value from the server even if the SDK first emits an empty list`() = runTest {
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                ignoredUsersResult = { listOf(A_USER_ID.value, A_USER_ID_2.value) },
                // The SDK emits its in-memory value immediately, which is empty until the account data is received by the sync
                subscribeToIgnoredUsersResult = { listener -> listener.call(emptyList()) },
            )
        )
        runInitialIgnoredUsersFetch()
        assertThat(client.ignoredUsersFlow.value).containsExactly(A_USER_ID, A_USER_ID_2).inOrder()
        client.destroy()
    }

    @Test
    fun `ignoredUsersFlow emits the values received from the SDK listener`() = runTest {
        var ignoredUsersListener: IgnoredUsersListener? = null
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                subscribeToIgnoredUsersResult = { listener -> ignoredUsersListener = listener },
            )
        )
        runInitialIgnoredUsersFetch()
        assertThat(client.ignoredUsersFlow.value).isEmpty()
        ignoredUsersListener!!.call(listOf(A_USER_ID.value))
        assertThat(client.ignoredUsersFlow.value).containsExactly(A_USER_ID)
        client.destroy()
    }

    @Test
    fun `ignoredUsersFlow still emits the values received from the SDK listener if the initial fetch fails`() = runTest {
        var ignoredUsersListener: IgnoredUsersListener? = null
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                ignoredUsersResult = { error("Network error") },
                subscribeToIgnoredUsersResult = { listener -> ignoredUsersListener = listener },
            )
        )
        runInitialIgnoredUsersFetch()
        assertThat(client.ignoredUsersFlow.value).isEmpty()
        ignoredUsersListener!!.call(listOf(A_USER_ID.value))
        assertThat(client.ignoredUsersFlow.value).containsExactly(A_USER_ID)
        client.destroy()
    }

    // The initial fetch of the ignored users runs in the background scope, with a simulated delay
    // AGENT-PLATFORM: a refused sign-out leaves a session that still works (ANDROID-PLAN A16, sub-box)
    @Test
    fun `a sign-out the server refuses leaves the session working and throws the server's error`() = runTest {
        val refusal = ClientException.Generic("The revocation address isn't https", null)
        val setDelegate = lambdaRecorder<ClientDelegate?, Unit> { }
        var delegates = 0
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                logoutResult = { throw refusal },
                // As the SDK's: a client takes one delegate
                setDelegateResult = {
                    setDelegate(it)
                    if (++delegates > 1) throw ClientException.Generic("Delegate already initialized", null)
                },
            ),
            sessionStore = sessionStore,
        )

        val failure = runCatchingExceptions { client.logout(userInitiated = true, ignoreSdkError = false) }.exceptionOrNull()

        assertThat(failure).isSameInstanceAs(refusal)
        assertThat(client.sessionCoroutineScope.isActive).isTrue()
        assertThat(client.isShuttingDown).isFalse()
        setDelegate.assertions().isCalledOnce()
        assertThat(sessionStore.getAllSessions().map { it.userId }).containsExactly(A_USER_ID.value)
        client.destroy()
    }

    @Test
    fun `an auth error while the server is asked is held, and acted on once the server refused`() = runTest {
        var delegate: ClientDelegate? = null
        var tokenValidWhileAsked: Boolean? = null
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value, isTokenValid = true)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                setDelegateResult = { delegate = it },
                logoutResult = {
                    // The token fails a sync in flight
                    delegate!!.didReceiveAuthError(isSoftLogout = false)
                    tokenValidWhileAsked = runBlocking { sessionStore.getSession(A_USER_ID.value)!!.isTokenValid }
                    throw ClientException.Generic("offline", null)
                },
            ),
            sessionStore = sessionStore,
        )

        runCatchingExceptions { client.logout(userInitiated = true, ignoreSdkError = false) }
        // Replayed off the caller's thread, which may be the main one: its handling blocks on the store
        assertThat(sessionStore.getSession(A_USER_ID.value)!!.isTokenValid).isTrue()
        runCurrent()

        assertThat(tokenValidWhileAsked).isTrue()
        assertThat(sessionStore.getSession(A_USER_ID.value)!!.isTokenValid).isFalse()
        assertThat(client.sessionCoroutineScope.isActive).isFalse()
    }

    @Test
    fun `a sign-out whose caller goes away once the server is asked still takes the session apart`() = runTest {
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(client = FakeFfiClient(logoutResult = {}), sessionStore = sessionStore)
        val signOut = launch { client.logout(userInitiated = true, ignoreSdkError = false) }
        runCurrent()

        // A recreated screen cancels the presenter's scope while the server is asked
        signOut.cancel()
        advanceUntilIdle()

        assertThat(client.sessionCoroutineScope.isActive).isFalse()
        assertThat(sessionStore.getAllSessions()).isEmpty()
    }

    @Test
    fun `a sign-out while another teardown holds the session is an error, and leaves locally when asked to`() = runTest {
        var delegate: ClientDelegate? = null
        val logout = lambdaRecorder<Unit> { }
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(setDelegateResult = { delegate = it }, logoutResult = logout),
            sessionStore = sessionStore,
        )
        runInitialIgnoredUsersFetch()
        (delegate as RustClientSessionDelegate).holdAuthErrors()

        val failure = runCatchingExceptions { client.logout(userInitiated = true, ignoreSdkError = false) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        assertThat(sessionStore.getAllSessions()).isNotEmpty()

        client.logout(userInitiated = true, ignoreSdkError = true)

        logout.assertions().isNeverCalled()
        assertThat(sessionStore.getAllSessions()).isEmpty()
        assertThat(client.sessionCoroutineScope.isActive).isFalse()
    }

    @Test
    fun `an auth error that fails to be handled doesn't block the person's sign-out`() = runTest {
        var delegate: ClientDelegate? = null
        val logout = lambdaRecorder<Unit> { }
        val store = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        var isLocked = false
        val sessionStore = object : SessionStore by store {
            override suspend fun getSession(sessionId: String) = if (isLocked) error("The database is locked") else store.getSession(sessionId)
        }
        val client = createRustMatrixClient(
            client = FakeFfiClient(setDelegateResult = { delegate = it }, logoutResult = logout),
            sessionStore = sessionStore,
        )
        runInitialIgnoredUsersFetch()
        isLocked = true
        delegate!!.didReceiveAuthError(isSoftLogout = false)
        isLocked = false

        client.logout(userInitiated = true, ignoreSdkError = false)

        logout.assertions().isCalledOnce()
        assertThat(store.getAllSessions()).isEmpty()
    }

    @Test
    fun `a sign-out the server refused can be retried, and then leaves without the server`() = runTest {
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(logoutResult = { throw ClientException.Generic("offline", null) }),
            sessionStore = sessionStore,
        )
        runCatchingExceptions { client.logout(userInitiated = true, ignoreSdkError = false) }

        client.logout(userInitiated = true, ignoreSdkError = true)

        assertThat(client.sessionCoroutineScope.isActive).isFalse()
        assertThat(sessionStore.getAllSessions()).isEmpty()
    }

    @Test
    fun `a sign-out the server accepts ends the session's scope and removes it`() = runTest {
        val logout = lambdaRecorder<Unit> { }
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(client = FakeFfiClient(logoutResult = logout), sessionStore = sessionStore)

        client.logout(userInitiated = true, ignoreSdkError = false)

        logout.assertions().isCalledOnce()
        assertThat(client.sessionCoroutineScope.isActive).isFalse()
        assertThat(client.isShuttingDown).isTrue()
        assertThat(sessionStore.getAllSessions()).isEmpty()
    }

    @Test
    fun `a sign-out the server started asks the server nothing and keeps the session's entry`() = runTest {
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(client = FakeFfiClient(), sessionStore = sessionStore)
        runInitialIgnoredUsersFetch()

        client.logout(userInitiated = false, ignoreSdkError = true)

        assertThat(client.sessionCoroutineScope.isActive).isFalse()
        assertThat(sessionStore.getAllSessions().map { it.userId }).containsExactly(A_USER_ID.value)
    }

    // AGENT-PLATFORM: Spiral's account deletion (A16-5)
    @Test
    fun `an account ended elsewhere takes the session apart and removes it, without asking the homeserver`() = runTest {
        val logout = lambdaRecorder<Unit> { }
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(client = FakeFfiClient(logoutResult = logout), sessionStore = sessionStore)
        runInitialIgnoredUsersFetch()

        val end = client.logoutAfter(endAccount = {}, checkCredentials = { error("not asked") })

        assertThat(end).isEqualTo(AccountEnd.Confirmed)
        logout.assertions().isNeverCalled()
        assertThat(client.sessionCoroutineScope.isActive).isFalse()
        assertThat(sessionStore.getAllSessions()).isEmpty()
    }

    @Test
    fun `an account the other server didn't end leaves the session working and throws its failure`() = runTest {
        val refusal = IllegalStateException("HTTP 503")
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(sessionStore = sessionStore)
        runInitialIgnoredUsersFetch()

        var checks = 0
        val failure = runCatchingExceptions {
            client.logoutAfter(endAccount = { throw refusal }, checkCredentials = { checks++ })
        }.exceptionOrNull()

        // Coroutines may hand on a copy of it, with the caller's stack
        assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        assertThat(failure).hasMessageThat().isEqualTo(refusal.message)
        assertThat(client.sessionCoroutineScope.isActive).isTrue()
        assertThat(client.isShuttingDown).isFalse()
        assertThat(sessionStore.getAllSessions().map { it.userId }).containsExactly(A_USER_ID.value)
        // The credentials were checked, they work, and it can be asked again
        assertThat(checks).isEqualTo(1)
        client.logoutAfter(endAccount = {}, checkCredentials = {})
        assertThat(sessionStore.getAllSessions()).isEmpty()
    }

    @Test
    fun `an auth error while the account is ended elsewhere is held, and the session removed once the account is gone`() = runTest {
        var delegate: ClientDelegate? = null
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value, isTokenValid = true)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(client = FakeFfiClient(setDelegateResult = { delegate = it }), sessionStore = sessionStore)
        runInitialIgnoredUsersFetch()

        var tokenValidWhileAsked: Boolean? = null
        var scopeActiveWhileAsked: Boolean? = null
        client.logoutAfter(checkCredentials = {}, endAccount = {
            // The account's token dies on the server: a sync in flight is refused
            delegate!!.didReceiveAuthError(isSoftLogout = false)
            delay(1)
            tokenValidWhileAsked = sessionStore.getSession(A_USER_ID.value)!!.isTokenValid
            scopeActiveWhileAsked = client.sessionCoroutineScope.isActive
        })
        advanceUntilIdle()

        assertThat(tokenValidWhileAsked).isTrue()
        assertThat(scopeActiveWhileAsked).isTrue()

        // Not a server's sign-out that keeps an entry behind a "signed out" page
        assertThat(sessionStore.getAllSessions()).isEmpty()
        assertThat(client.sessionCoroutineScope.isActive).isFalse()
    }

    @Test
    fun `a failure with an auth error that came meanwhile ends the session as the server's sign-out, entry kept for its page`() = runTest {
        var delegate: ClientDelegate? = null
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value, isTokenValid = true)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(client = FakeFfiClient(setDelegateResult = { delegate = it }), sessionStore = sessionStore)
        runInitialIgnoredUsersFetch()

        val end = client.logoutAfter(
            endAccount = {
                delegate!!.didReceiveAuthError(isSoftLogout = false)
                throw IllegalStateException("HTTP 500")
            },
            checkCredentials = {},
        )
        runCurrent()

        assertThat(end).isEqualTo(AccountEnd.CredentialsGone)
        assertThat(sessionStore.getSession(A_USER_ID.value)!!.isTokenValid).isFalse()
        assertThat(client.sessionCoroutineScope.isActive).isFalse()
    }

    @Test
    fun `a failure whose check makes the SDK find the refresh token dead ends the session as the server's sign-out`() = runTest {
        var delegate: ClientDelegate? = null
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value, isTokenValid = true)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(client = FakeFfiClient(setDelegateResult = { delegate = it }), sessionStore = sessionStore)
        runInitialIgnoredUsersFetch()

        val end = client.logoutAfter(
            endAccount = { throw IllegalStateException("timeout") },
            // The check's request makes the SDK refresh, and the refresh token is gone with the account
            checkCredentials = { delegate!!.didReceiveAuthError(isSoftLogout = false) },
        )
        runCurrent()

        assertThat(end).isEqualTo(AccountEnd.CredentialsGone)
        assertThat(sessionStore.getSession(A_USER_ID.value)!!.isTokenValid).isFalse()
        assertThat(client.sessionCoroutineScope.isActive).isFalse()
    }

    @Test
    fun `the SDK's word that comes from its own task after the check returned still counts, within its time`() = runTest {
        for ((after, gone) in listOf(AUTH_ERROR_SETTLE_TIME - 1.milliseconds to true, AUTH_ERROR_SETTLE_TIME + 1.milliseconds to false)) {
            var delegate: ClientDelegate? = null
            val sessionStore = InMemorySessionStore(
                initialList = listOf(aSessionData(sessionId = A_USER_ID.value, isTokenValid = true)),
                updateUserProfileResult = { _, _, _, _ -> },
            )
            val client = createRustMatrixClient(client = FakeFfiClient(setDelegateResult = { delegate = it }), sessionStore = sessionStore)
            runInitialIgnoredUsersFetch()

            val end = runCatchingExceptions {
                client.logoutAfter(
                    endAccount = { throw IllegalStateException("HTTP 500") },
                    checkCredentials = {
                        // The refused request returns at once; the SDK says why later, from a task of its own
                        backgroundScope.launch {
                            delay(after)
                            delegate!!.didReceiveAuthError(isSoftLogout = false)
                        }
                    },
                )
            }.getOrNull()
            runCurrent()

            assertThat(end == AccountEnd.CredentialsGone).isEqualTo(gone)
        }
    }

    @Test
    fun `a request that never left the phone fails at once, without a check or a wait`() = runTest {
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value, isTokenValid = true)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(sessionStore = sessionStore)
        runInitialIgnoredUsersFetch()
        val before = testScheduler.currentTime

        val failure = runCatchingExceptions {
            client.logoutAfter(
                endAccount = { throw IllegalStateException("offline") },
                checkCredentials = { error("not asked") },
                wasSent = { false },
            )
        }.exceptionOrNull()

        assertThat(failure).hasMessageThat().isEqualTo("offline")
        assertThat(testScheduler.currentTime - before).isLessThan(AUTH_ERROR_SETTLE_TIME.inWholeMilliseconds)
        assertThat(client.sessionCoroutineScope.isActive).isTrue()
    }

    @Test
    fun `a failure whose check fails or is refused without the SDK's auth error keeps the session working`() = runTest {
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value, isTokenValid = true)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(sessionStore = sessionStore)
        runInitialIgnoredUsersFetch()

        // A 401 for an expired token whose refresh couldn't run, a 5xx, no network: the check returns or throws, the SDK says nothing
        for (check in listOf<suspend () -> Unit>({}, { throw IllegalStateException("HTTP 401") }, { throw IllegalStateException("offline") })) {
            val failure = runCatchingExceptions {
                client.logoutAfter(endAccount = { throw IllegalStateException("HTTP 500") }, checkCredentials = check)
            }.exceptionOrNull()
            runCurrent()
            assertThat(failure).hasMessageThat().isEqualTo("HTTP 500")
        }

        assertThat(client.sessionCoroutineScope.isActive).isTrue()
        assertThat(sessionStore.getSession(A_USER_ID.value)!!.isTokenValid).isTrue()
    }

    @Test
    fun `an account's end runs on when its caller goes away, and the session is removed`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(sessionStore = sessionStore)
        runInitialIgnoredUsersFetch()
        val deletion = launch { client.logoutAfter(endAccount = { answer.await() }, checkCredentials = {}) }
        runCurrent()

        // A recreated screen cancels the presenter's scope while the server is asked
        deletion.cancel()
        answer.complete(Unit)
        advanceUntilIdle()

        assertThat(sessionStore.getAllSessions()).isEmpty()
        assertThat(client.sessionCoroutineScope.isActive).isFalse()
    }

    // AGENT-PLATFORM: R1's hard requirement, the platform sync stops before every request that ends the session

    @Test
    fun `a sign-out stops the platform sync before its request, and one the server refused starts it again`() = runTest {
        val calls = mutableListOf<String>()
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        var refuse = true
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                spiralPlatformSyncResult = { _, _, _ -> FakeFfiSpiralPlatformSync(calls) },
                logoutResult = {
                    calls += "logout"
                    if (refuse) throw ClientException.Generic("offline", null)
                },
            ),
            sessionStore = sessionStore,
        )
        client.spiralPlatform.open("https://spiral.md/").start(inBackground = false)

        runCatchingExceptions { client.logout(userInitiated = true, ignoreSdkError = false) }
        assertThat(calls).containsExactly("start", "stop", "logout", "start").inOrder()

        refuse = false
        calls.clear()
        client.logout(userInitiated = true, ignoreSdkError = false)
        assertThat(calls).containsExactly("stop", "logout", "stop", "destroy").inOrder()
    }

    @Test
    fun `nothing reopens the platform sync while the sign-out is asked`() = runTest {
        val calls = mutableListOf<String>()
        lateinit var sync: RustSpiralPlatform.RustPlatformSync
        val client = createRustMatrixClient(
            client = FakeFfiClient(
                spiralPlatformSyncResult = { _, _, _ -> FakeFfiSpiralPlatformSync(calls) },
                logoutResult = {
                    // Screens made anew while the server is asked
                    sync.stop()
                    sync.start(inBackground = false)
                    sync.setForeground(true)
                    calls += "logout"
                },
            ),
        )
        sync = client.spiralPlatform.open("https://spiral.md/")
        sync.start(inBackground = true)

        client.logout(userInitiated = true, ignoreSdkError = false)

        assertThat(calls).containsExactly("start(background)", "stop", "stop", "logout", "stop", "destroy").inOrder()
    }

    @Test
    fun `an account deletion stops the platform sync before its request, and an account still there starts it again`() = runTest {
        val calls = mutableListOf<String>()
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(spiralPlatformSyncResult = { _, _, _ -> FakeFfiSpiralPlatformSync(calls) }),
            sessionStore = sessionStore,
        )
        runInitialIgnoredUsersFetch()
        client.spiralPlatform.open("https://spiral.md/").start(inBackground = false)

        runCatchingExceptions {
            client.logoutAfter(endAccount = {
                calls += "delete"
                throw IllegalStateException("HTTP 503")
            }, checkCredentials = {})
        }
        assertThat(calls).containsExactly("start", "stop", "delete", "start").inOrder()

        calls.clear()
        client.logoutAfter(endAccount = { calls += "delete" }, checkCredentials = {})
        assertThat(calls).containsExactly("stop", "delete", "stop", "destroy").inOrder()
    }

    @Test
    fun `a sign-out the server started stops the platform sync too`() = runTest {
        val calls = mutableListOf<String>()
        val client = createRustMatrixClient(client = FakeFfiClient(spiralPlatformSyncResult = { _, _, _ -> FakeFfiSpiralPlatformSync(calls) }))
        runInitialIgnoredUsersFetch()
        client.spiralPlatform.open("https://spiral.md/").start(inBackground = false)

        client.logout(userInitiated = false, ignoreSdkError = true)

        assertThat(calls).containsExactly("start", "stop", "stop", "destroy").inOrder()
    }

    @Test
    fun `an account deletion that ends the session for want of credentials does not start the platform sync again`() = runTest {
        val calls = mutableListOf<String>()
        var delegate: ClientDelegate? = null
        val sessionStore = InMemorySessionStore(
            initialList = listOf(aSessionData(sessionId = A_USER_ID.value, isTokenValid = true)),
            updateUserProfileResult = { _, _, _, _ -> },
        )
        val client = createRustMatrixClient(
            client = FakeFfiClient(setDelegateResult = { delegate = it }, spiralPlatformSyncResult = { _, _, _ -> FakeFfiSpiralPlatformSync(calls) }),
            sessionStore = sessionStore,
        )
        runInitialIgnoredUsersFetch()
        client.spiralPlatform.open("https://spiral.md/").start(inBackground = false)

        val end = client.logoutAfter(
            endAccount = {
                delegate!!.didReceiveAuthError(isSoftLogout = false)
                throw IllegalStateException("HTTP 500")
            },
            checkCredentials = {},
        )
        runCurrent()

        assertThat(end).isEqualTo(AccountEnd.CredentialsGone)
        assertThat(calls).doesNotContain("start(background)")
        assertThat(calls.filter { it == "start" }).hasSize(1)
        assertThat(calls.first()).isEqualTo("start")
        assertThat(calls[1]).isEqualTo("stop")
    }

    private fun TestScope.runInitialIgnoredUsersFetch() {
        advanceTimeBy(1)
        runCurrent()
    }

    private fun TestScope.createRustMatrixClient(
        client: Client = FakeFfiClient(),
        sessionStore: SessionStore = InMemorySessionStore(
            updateUserProfileResult = { _, _, _, _ -> },
        ),
    ) = RustMatrixClient(
        innerClient = client,
        sessionPaths = SessionPaths(fileDirectory = File("files"), cacheDirectory = File("cache")),
        sessionStore = sessionStore,
        appCoroutineScope = backgroundScope,
        sessionDelegate = aRustClientSessionDelegate(
            sessionStore = sessionStore,
        ),
        innerSyncService = FakeFfiSyncService(),
        dispatchers = testCoroutineDispatchers(),
        baseCacheDirectory = File(""),
        clock = FakeSystemClock(),
        timelineEventFilterFactory = FakeTimelineEventFilterFactory(),
        featureFlagService = FakeFeatureFlagService(),
        analyticsService = FakeAnalyticsService(),
        workManagerScheduler = FakeWorkManagerScheduler(submitLambda = {}, cancelLambda = { _, _ -> }),
        contentScanner = FakeContentScanner(),
        isMessageSearchAvailable = false,
        spiralStringsLanguage = { "en" }, // AGENT-PLATFORM
        searchBackfillServiceFactory = object : RustSearchBackfillService.Factory {
            override fun create(innerClient: Client) = RustSearchBackfillService(
                innerClient = innerClient,
                searchBackfillRequestBuilderFactory = {
                    object : SearchBackfillRequestBuilder {
                        override suspend fun build(): Result<List<WorkManagerRequestWrapper>> = Result.success(emptyList())
                    }
                },
                workManagerScheduler = FakeWorkManagerScheduler(submitLambda = {}, cancelLambda = { _, _ -> }),
            )
        },
    )
}
