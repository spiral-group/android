/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telecom.DisconnectCause
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlResult
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallEndpointCompat
import androidx.core.telecom.CallException
import androidx.core.telecom.CallsManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralcall.core.TelecomEnd
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import timber.log.Timber

/**
 * [TelecomPlatform] over Core-Telecom's self-managed `CallsManager` (T1). Telecom's constants live here only, where the T0 record
 * found that a wrong one is a synchronous crash: `answer` takes [CallAttributesCompat]'s call types, not `VideoProfile` states, and
 * `disconnect` takes only LOCAL, REMOTE, MISSED and REJECTED ([disconnectCauseOf]).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidTelecomPlatform(
    @ApplicationContext private val context: Context,
) : TelecomPlatform {
    private var manager: Any? = null

    @SuppressLint("NewApi", "InlinedApi") // isSupported is the API 34 check
    override fun register(): Boolean {
        if (!isSupported(Build.VERSION.SDK_INT) { hasTelecom(context) }) return false
        return runCatchingExceptions {
            val calls = CallsManager(context)
            calls.registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE or CallsManager.CAPABILITY_SUPPORTS_VIDEO_CALLING)
            manager = calls
        }.onFailure { Timber.w("Telecom didn't take the app's calls: %s", it.javaClass.simpleName) }.isSuccess
    }

    override suspend fun addCall(call: TelecomCallAttributes, callbacks: TelecomCallbacks, onReady: (TelecomControl) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) error("Our calls use Telecom from API 34")
        val calls = manager as? CallsManager ?: error("Not registered with Telecom")
        add(calls, call, callbacks, onReady)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private suspend fun add(calls: CallsManager, call: TelecomCallAttributes, callbacks: TelecomCallbacks, onReady: (TelecomControl) -> Unit) {
        try {
            calls.addCall(
                attributesOf(call),
                { _ -> callbacks.onAnswer() },
                { cause -> callbacks.onDisconnect(isRejected = isDecline(cause)) },
                { callbacks.onSetActive() },
                { callbacks.onSetInactive() },
            ) {
                onReady(Control(this))
            }
        } catch (e: CallException) {
            // 5, not permitted at present time: another call being added, an emergency call. The call is the app's own
            Timber.w("Telecom didn't take a call: %d", e.code)
            throw e
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private class Control(private val scope: CallControlScope) : TelecomControl {
        override val callId: String = scope.getCallId().toString()

        override suspend fun answer(isVideo: Boolean) = scope.answer(answerCallType(isVideo)).isDone("answer")

        override suspend fun setActive() = scope.setActive().isDone("setActive")

        override suspend fun setInactive() = scope.setInactive().isDone("setInactive")

        override suspend fun disconnect(end: TelecomEnd) = scope.disconnect(disconnectCauseOf(end)).isDone("disconnect")

        override suspend fun requestEndpoint(key: String): Boolean {
            val endpoint = lastEndpoints.firstOrNull { it.identifier.toString() == key } ?: return false
            return scope.requestEndpointChange(endpoint).isDone("requestEndpointChange")
        }

        /** The endpoints as Telecom last gave them: a change is requested with Telecom's own object. */
        @Volatile private var lastEndpoints: List<CallEndpointCompat> = emptyList()

        override val endpoints: Flow<List<TelecomEndpoint>> = scope.availableEndpoints.map { list ->
            lastEndpoints = list
            list.map { it.toEndpoint() }
        }

        override val currentEndpoint: Flow<TelecomEndpoint?> = scope.currentCallEndpoint.map { it.toEndpoint() }
    }

    companion object {
        /** No digits and no MXID: a placeholder that names nothing (T0 row 9), for a call out of the log or logged without a number. */
        val ADDRESS: Uri = CallLogRule.NO_NUMBER.toUri()

        /**
         * A call with a row in the system's call log ([TelecomCallAttributes.log], Android 16.1+) is logged under its row's address and
         * name; every other call stays out of it, as before T3. Core-Telecom 1.1.0 has no way to pass the row's contact URI or its group
         * flag (`CallAttributes.Builder.setContactUri`, `setIsGroupCall`, API 37): its `CallAttributesCompat` gains them after 1.1.0.
         */
        fun attributesOf(call: TelecomCallAttributes): CallAttributesCompat {
            val log = call.log
            return CallAttributesCompat(
                displayName = log?.displayName ?: call.title,
                address = log?.address?.toUri() ?: ADDRESS,
                direction = if (call.isIncoming) CallAttributesCompat.DIRECTION_INCOMING else CallAttributesCompat.DIRECTION_OUTGOING,
                callType = answerCallType(call.isVideo),
                callCapabilities = CallAttributesCompat.SUPPORTS_SET_INACTIVE,
                preferredStartingCallEndpoint = null,
                isLogExcluded = log == null,
            )
        }

        /** `answer` takes these, never a `VideoProfile` state (T0: a wrong value crashes synchronously). */
        fun answerCallType(isVideo: Boolean): Int = if (isVideo) CallAttributesCompat.CALL_TYPE_VIDEO_CALL else CallAttributesCompat.CALL_TYPE_AUDIO_CALL

        /** The four codes `disconnect` takes; Telecom's ANSWERED_ELSEWHERE throws (T0), and the rules never ask for it. */
        fun disconnectCauseOf(end: TelecomEnd): DisconnectCause = DisconnectCause(
            when (end) {
                TelecomEnd.LOCAL -> DisconnectCause.LOCAL
                TelecomEnd.REMOTE -> DisconnectCause.REMOTE
                TelecomEnd.MISSED -> DisconnectCause.MISSED
                TelecomEnd.REJECTED -> DisconnectCause.REJECTED
            }
        )

        /**
         * Telecom has our calls from API 34 only, where Core-Telecom uses the platform's transactional calls. Below it the library's
         * connection-service path ran nowhere, and every call takes the app's own path, as before T1.
         */
        fun isSupported(sdk: Int, hasTelecom: () -> Boolean): Boolean = sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && hasTelecom()

        /** Only a person's REJECTED is a decline sent to the caller; Telecom's own LOCAL end of a ring is a missed call. */
        fun isDecline(cause: DisconnectCause): Boolean = cause.code == DisconnectCause.REJECTED

        @SuppressLint("InlinedApi") // asked from API 34 only
        private fun hasTelecom(context: Context): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELECOM)

        private fun CallControlResult.isDone(what: String): Boolean {
            if (this is CallControlResult.Error) Timber.w("Telecom refused %s: %d", what, errorCode)
            return this is CallControlResult.Success
        }

        @RequiresApi(Build.VERSION_CODES.O)
        private fun CallEndpointCompat.toEndpoint() = TelecomEndpoint(
            key = identifier.toString(),
            kind = when (type) {
                CallEndpointCompat.TYPE_EARPIECE -> TelecomEndpoint.Kind.EARPIECE
                CallEndpointCompat.TYPE_SPEAKER -> TelecomEndpoint.Kind.SPEAKER
                CallEndpointCompat.TYPE_BLUETOOTH -> TelecomEndpoint.Kind.BLUETOOTH
                CallEndpointCompat.TYPE_WIRED_HEADSET -> TelecomEndpoint.Kind.WIRED
                CallEndpointCompat.TYPE_STREAMING -> TelecomEndpoint.Kind.STREAMING
                else -> TelecomEndpoint.Kind.UNKNOWN
            },
            name = name.toString(),
        )
    }
}
