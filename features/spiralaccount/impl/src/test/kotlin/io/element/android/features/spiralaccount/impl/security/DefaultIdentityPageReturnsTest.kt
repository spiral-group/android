/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.security

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralaccount.impl.security.ReturnNonceVectors.NONCE_A
import io.element.android.features.spiralaccount.impl.security.ReturnNonceVectors.NONCE_Z
import io.element.android.features.spiralaccount.impl.security.ReturnNonceVectors.TICKET_A
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * W10 § 8.2 with the return nonce (backend `2581e0b2`): a return is accepted only by the open flow, for its own host, with the flow's
 * `return_nonce`, once; any other URL does nothing and leaves the flow open.
 */
class DefaultIdentityPageReturnsTest {
    private val returns = DefaultIdentityPageReturns()

    @Test
    fun `no flow open - a return does nothing`() {
        assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")).isFalse()
    }

    @Test
    fun `the open flow takes its own return with its nonce once, with its result, and a replay does nothing`() = runTest {
        val expected = returns.expect("phrase-changed", NONCE_A)
        assertThat(returns.offer("spiral://phrase-changed?result=changed&other=1&nonce=$NONCE_A")).isTrue()
        assertThat(expected.await()).isEqualTo("changed")
        assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")).isFalse()
    }

    @Test
    fun `a return with no nonce or another one changes nothing, and the flow still takes its own`() = runTest {
        val expected = returns.expect("google-linked", NONCE_A)
        for (url in listOf(
            // The forged «taken» of G6
            "spiral://google-linked?result=taken",
            "spiral://google-linked?result=cancelled",
            "spiral://google-linked?result=linked&nonce=",
            "spiral://google-linked?result=linked&nonce",
            "spiral://google-linked?result=linked&nonce=$NONCE_Z",
            // The ticket is not its nonce
            "spiral://google-linked?result=linked&nonce=$TICKET_A",
            "spiral://google-linked?result=linked&nonce=${NONCE_A.lowercase()}",
            "spiral://google-linked?result=linked&nonce=${NONCE_A}x",
            "spiral://google-linked?result=linked&nonce=${NONCE_A.dropLast(1)}",
            "spiral://google-linked?result=linked&xnonce=$NONCE_A",
        )) {
            assertThat(returns.offer(url)).isFalse()
        }
        assertThat(returns.offer("spiral://google-linked?nonce=$NONCE_A&result=linked")).isTrue()
        assertThat(expected.await()).isEqualTo("linked")
    }

    @Test
    fun `a cancel without a nonce is ignored - a sealed ticket that no longer opens leaves the person to close the sheet`() {
        returns.expect("apple-linked", NONCE_Z)
        assertThat(returns.offer("spiral://apple-linked?result=cancelled")).isFalse()
        assertThat(returns.offer("spiral://apple-linked?result=cancelled&nonce=$NONCE_Z")).isTrue()
    }

    @Test
    fun `another flow's host, another scheme or an https page aren't the open flow's, even with its nonce`() {
        returns.expect("apple-linked", NONCE_A)
        for (url in listOf(
            "spiral://phrase-changed?result=changed&nonce=$NONCE_A",
            "https://apple-linked?result=linked&nonce=$NONCE_A",
            "evil://apple-linked?result=linked&nonce=$NONCE_A",
            "spiral:///apple-linked?result=linked&nonce=$NONCE_A",
            "not a url %%",
        )) {
            assertThat(returns.offer(url)).isFalse()
        }
    }

    @Test
    fun `a return with its nonce and no result is still the flow's, and reads as none`() = runTest {
        val expected = returns.expect("apple-linked", NONCE_A)
        assertThat(returns.offer("spiral://apple-linked?nonce=$NONCE_A")).isTrue()
        assertThat(expected.await()).isNull()
    }

    @Test
    fun `Google's return and Apple's are each only their own flow's`() = runTest {
        val google = returns.expect("google-linked", NONCE_A)
        assertThat(returns.offer("spiral://apple-linked?result=linked&nonce=$NONCE_A")).isFalse()
        assertThat(returns.offer("spiral://google-linked?result=linked&nonce=$NONCE_A")).isTrue()
        assertThat(google.await()).isEqualTo("linked")
        returns.expect("apple-linked", NONCE_Z)
        assertThat(returns.offer("spiral://google-linked?result=linked&nonce=$NONCE_Z")).isFalse()
    }

    @Test
    fun `a new flow's nonce replaces the old one's`() {
        returns.expect("phrase-changed", NONCE_A)
        returns.expect("phrase-changed", NONCE_Z)
        assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")).isFalse()
        assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_Z")).isTrue()
    }

    @Test
    fun `a closed flow takes nothing`() {
        returns.expect("phrase-changed", NONCE_A).close()
        assertThat(returns.offer("spiral://phrase-changed?result=changed&nonce=$NONCE_A")).isFalse()
    }
}
