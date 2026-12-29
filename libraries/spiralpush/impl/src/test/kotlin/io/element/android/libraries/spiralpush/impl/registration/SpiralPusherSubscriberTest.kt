/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.registration

import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.test.FakeEnterpriseService
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.pusher.SetHttpPusherData
import io.element.android.libraries.matrix.api.pusher.UnsetHttpPusherData
import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.libraries.matrix.test.pushers.FakePushersService
import io.element.android.libraries.pushstore.api.clientsecret.PushClientSecret
import io.element.android.libraries.pushstore.api.clientsecret.PushClientSecretFactory
import io.element.android.libraries.pushstore.api.clientsecret.PushClientSecretStore
import io.element.android.libraries.pushstore.impl.clientsecret.DefaultPushClientSecret
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStore
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStoreFactory
import io.element.android.libraries.pushstore.test.userpushstore.clientsecret.FakePushClientSecret
import io.element.android.libraries.pushstore.test.userpushstore.clientsecret.InMemoryPushClientSecretStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.spiralpush.impl.FakeSpiralNotificationsAllowed
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

private const val GATEWAY = "https://spiral.test/_matrix/push/v1/notify"

class SpiralPusherSubscriberTest {
    private val pushKeys = mutableListOf<String?>()
    private val removed = mutableListOf<String>()
    private val set = mutableListOf<SetHttpPusherData>()
    private val unset = mutableListOf<UnsetHttpPusherData>()
    private val userPushStore = FakeUserPushStore()
    private val allowed = FakeSpiralNotificationsAllowed()

    @Test
    fun `a Firebase key at Spiral's gateway goes to the registry after the pusher`() = runTest {
        val result = subscriber().registerPusher(client(), "K1", GATEWAY)
        assertThat(result.isSuccess).isTrue()
        assertThat(set.map { it.pushKey }).containsExactly("K1")
        assertThat(pushKeys).containsExactly("K1")
    }

    @Test
    fun `a UnifiedPush endpoint or another gateway never reaches the platform`() = runTest {
        subscriber().registerPusher(client(), "https://ntfy.example/up/abc", GATEWAY)
        subscriber().registerPusher(client(), "K1", "https://matrix.gateway.unifiedpush.org/_matrix/push/v1/notify")
        assertThat(pushKeys).containsExactly(null, null)
    }

    @Test
    fun `when Matrix refuses, the registry isn't touched`() = runTest {
        val result = subscriber(setResult = Result.failure(AN_EXCEPTION)).registerPusher(client(), "K1", GATEWAY)
        assertThat(result.isFailure).isTrue()
        assertThat(pushKeys).isEmpty()
    }

    @Test
    fun `a rotation drops the old pusher and gives the registry the new key`() = runTest {
        userPushStore.setCurrentRegisteredPushKey("K1")
        subscriber().registerPusher(client(), "K2", GATEWAY)
        assertThat(unset.map { it.pushKey }).containsExactly("K1")
        assertThat(pushKeys).containsExactly("K2")
    }

    @Test
    fun `removing the pusher takes the key from the registry, also when Matrix fails`() = runTest {
        val result = subscriber(unsetResult = Result.failure(AN_EXCEPTION)).unregisterPusher(client(), "K1", GATEWAY)
        assertThat(result.isFailure).isTrue()
        assertThat(removed).containsExactly("K1")
    }

    @Test
    fun `a phone that shows nothing registers no pusher, at a start too, and loses the one it had`() = runTest {
        // The switch off or the permission revoked: upstream would register again at the next start (C3)
        allowed.allowed = false
        userPushStore.setCurrentRegisteredPushKey("K1")
        val result = subscriber().registerPusher(client(), "K1", GATEWAY)
        assertThat(result.isSuccess).isTrue()
        assertThat(set).isEmpty()
        assertThat(unset.map { it.pushKey }).containsExactly("K1")
        assertThat(removed).containsExactly("K1")
        assertThat(pushKeys).containsExactly(null)
        // And the next start, with no pusher left, registers nothing either
        subscriber().registerPusher(client(), "K1", GATEWAY)
        assertThat(set).isEmpty()
    }

    @Test
    fun `two registrations at once, a first sign-in's, send one client secret`() = runTest {
        // The sign-in's own and the new Firebase id's. The secret is read, made and then stored: two that read at once make two, and the
        // app forgets the first. This holds for one subscriber; that there is only one is KonsistSpiralReplacesTest's.
        val slowStore = InMemoryPushClientSecretStore()
        val secrets = DefaultPushClientSecret(
            pushClientSecretFactory = object : PushClientSecretFactory {
                private var made = 0
                override fun create() = "secret-${++made}"
            },
            pushClientSecretStore = object : PushClientSecretStore by slowStore {
                override suspend fun getSecret(userId: SessionId) = slowStore.getSecret(userId).also { delay(100) }
            },
        )
        val sut = subscriber(pushClientSecret = secrets)
        repeat(2) { launch { sut.registerPusher(client(), "K1", GATEWAY) } }
        advanceUntilIdle()
        assertThat(set).hasSize(2)
        assertThat(set.map { it.defaultPayload }.distinct()).hasSize(1)
        assertThat(set.first().defaultPayload).contains("secret-1")
        assertThat(secrets.getUserIdFromSecret("secret-1")).isEqualTo(A_SESSION_ID)
    }

    private fun client() = FakeMatrixClient(
        pushersService = FakePushersService(
            setHttpPusherResult = {
                set += it
                setResult
            },
            unsetHttpPusherResult = {
                unset += it
                unsetResult
            },
        ),
    )

    private var setResult = Result.success(Unit)
    private var unsetResult = Result.success(Unit)

    private fun subscriber(
        setResult: Result<Unit> = Result.success(Unit),
        unsetResult: Result<Unit> = Result.success(Unit),
        pushClientSecret: PushClientSecret = FakePushClientSecret(getSecretForUserResult = { "S" }),
    ): SpiralPusherSubscriber {
        this.setResult = setResult
        this.unsetResult = unsetResult
        return SpiralPusherSubscriber(
            buildMeta = aBuildMeta(),
            pushClientSecret = pushClientSecret,
            userPushStoreFactory = FakeUserPushStoreFactory { userPushStore },
            sessionStore = InMemorySessionStore(),
            enterpriseService = FakeEnterpriseService(firebasePushGatewayResult = { GATEWAY }),
            spiralPushDevices = FakeSpiralPushDevices(setPushKeyResult = { _, key -> pushKeys += key }, removePushKeyResult = { _, key -> removed += key }),
            notificationsAllowed = allowed,
        )
    }
}
