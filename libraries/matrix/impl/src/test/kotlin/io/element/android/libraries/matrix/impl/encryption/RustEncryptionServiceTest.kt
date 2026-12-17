/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.encryption

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiClient
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiEncryption
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiSyncService
import io.element.android.libraries.matrix.impl.sync.RustSyncService
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.UserIdentity

/** What the first run's identity gate reads (A12-A14 § 6.2): a missing identity is an answer, not a failure. */
class RustEncryptionServiceTest {
    @Test
    fun `no identity yet answers null`() = runTest {
        val result = createService { null }.getUserIdentity(A_USER_ID, fallbackToServer = true)
        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()).isNull()
    }

    @Test
    fun `an identity answers its state`() = runTest {
        assertThat(createService { FakeUserIdentity(isVerified = true) }.getUserIdentity(A_USER_ID).getOrNull()).isEqualTo(IdentityState.Verified)
        assertThat(createService { FakeUserIdentity(isVerified = false) }.getUserIdentity(A_USER_ID).getOrNull()).isEqualTo(IdentityState.Pinned)
        assertThat(createService { FakeUserIdentity(isVerified = false, hasViolation = true) }.getUserIdentity(A_USER_ID).getOrNull())
            .isEqualTo(IdentityState.VerificationViolation)
    }

    @Test
    fun `a failed lookup is a failure`() = runTest {
        val result = createService { error("offline") }.getUserIdentity(A_USER_ID)
        assertThat(result.isFailure).isTrue()
    }

    private fun TestScope.createService(userIdentity: (String) -> UserIdentity?) = RustEncryptionService(
        client = FakeFfiClient(encryption = FakeFfiEncryption(userIdentityResult = userIdentity)),
        syncService = RustSyncService(FakeFfiSyncService(), testCoroutineDispatchers().io, backgroundScope),
        sessionCoroutineScope = backgroundScope,
        dispatchers = testCoroutineDispatchers(),
    )

    private class FakeUserIdentity(private val isVerified: Boolean, private val hasViolation: Boolean = false) : UserIdentity(NoHandle) {
        override fun isVerified() = isVerified
        override fun hasVerificationViolation() = hasViolation
    }
}
