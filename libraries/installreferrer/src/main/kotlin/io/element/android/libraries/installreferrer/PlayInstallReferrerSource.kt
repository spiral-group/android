/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.installreferrer

import android.content.Context
import android.os.RemoteException
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerClient.InstallReferrerResponse
import com.android.installreferrer.api.InstallReferrerStateListener
import com.android.installreferrer.api.ReferrerDetails
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import io.element.android.features.links.api.InstallReferrerSource
import io.element.android.features.links.api.ReferrerResult
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Asks Google Play once; the caller keeps the flag and the time limit. The connection is closed after the answer, as Google asks. Nothing
 * here logs the referrer: it may hold an invitation's token.
 */
@ContributesIntoSet(AppScope::class)
class PlayInstallReferrerSource internal constructor(
    private val newClient: () -> InstallReferrerClient,
    private val debugReferrer: () -> ReferrerResult?,
) : InstallReferrerSource {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        newClient = { InstallReferrerClient.newBuilder(context).build() },
        debugReferrer = { debugInstallReferrer(context) },
    )

    override suspend fun read(): ReferrerResult {
        debugReferrer()?.let { return it }
        return suspendCancellableCoroutine { continuation ->
            val client = newClient()
            continuation.invokeOnCancellation { client.endConnection() }
            fun answer(result: ReferrerResult) {
                client.endConnection()
                if (continuation.isActive) continuation.resume(result)
            }
            client.startConnection(object : InstallReferrerStateListener {
                override fun onInstallReferrerSetupFinished(responseCode: Int) {
                    answer(referrerResult(responseCode) { client.installReferrer })
                }

                override fun onInstallReferrerServiceDisconnected() {
                    answer(ReferrerResult.TransientFailure)
                }
            })
        }
    }
}

/**
 * What Play's answer means (W2, § 11 rule 3). The reference names five codes; one it doesn't name is no answer either, and the flag is
 * set for it.
 */
internal fun referrerResult(responseCode: Int, details: () -> ReferrerDetails): ReferrerResult = when (responseCode) {
    InstallReferrerResponse.OK -> try {
        details().toResult()
    } catch (_: RemoteException) {
        ReferrerResult.TransientFailure
    }
    InstallReferrerResponse.SERVICE_UNAVAILABLE,
    InstallReferrerResponse.SERVICE_DISCONNECTED -> ReferrerResult.TransientFailure
    else -> ReferrerResult.NotSupported
}

/** The server's times first, which don't depend on the phone's clock; then the phone's; 0 when Play knows neither. */
private fun ReferrerDetails.toResult() = ReferrerResult.Play(
    referrer = installReferrer.orEmpty(),
    clickSeconds = listOf(
        referrerClickTimestampServerSeconds,
        referrerClickTimestampSeconds,
        installBeginTimestampServerSeconds,
        installBeginTimestampSeconds,
    ).firstOrNull { it > 0 } ?: 0,
)
