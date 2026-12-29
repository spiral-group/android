/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.impl.RustClientSessionDelegate
import kotlinx.coroutines.withTimeoutOrNull
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientException
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** As iPhone's: how long a sign-out waits for the server before the person is asked. */
internal val SIGN_OUT_ANSWER_TIMEOUT: Duration = 10.seconds

/** As iPhone's: the SDK tells a refused token from a task of its own, right beside the request's failure. */
private val AUTH_ERROR_MOMENT: Duration = 500.milliseconds

/**
 * Whether the server answers at all, asked with one small request of the account's own before a sign-out begins (iOS
 * `ClientProxy.canReachServer`). A refusal is an answer; so is a refused token, which the SDK reports as it does no network, but for the
 * auth error [delegate] holds meanwhile.
 */
internal suspend fun Client.answersBeforeSignOut(delegate: RustClientSessionDelegate): Boolean = withTimeoutOrNull(SIGN_OUT_ANSWER_TIMEOUT) {
    val failure = runCatchingExceptions { getUserPresence(userId()) }.exceptionOrNull()
    if (failure == null || failure is ClientException.MatrixApi) return@withTimeoutOrNull true
    Timber.w("The server didn't answer before the sign-out: %s", failure.javaClass.simpleName)
    delegate.awaitHeldAuthError(AUTH_ERROR_MOMENT)
} ?: false
