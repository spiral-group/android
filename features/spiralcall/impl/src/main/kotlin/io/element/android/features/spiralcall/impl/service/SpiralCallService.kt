/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.service

import android.Manifest
import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import io.element.android.features.spiralcall.impl.telecom.CallTelecom
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.push.api.notifications.ForegroundServiceType
import io.element.android.libraries.push.api.notifications.NotificationIdProvider
import timber.log.Timber

@ContributesTo(AppScope::class)
interface SpiralCallBindings {
    fun callForeground(): CallForeground
    fun ongoingCallNotification(): OngoingCallNotification
    fun callTelecom(): CallTelecom
}

/**
 * The calls' foreground service (K1–K3 § 6.5): types `microphone`, `camera` while the camera is on with its permission, and
 * `phoneCall` while Telecom has the call (Android 1.0.1 T1, § 2: Telecom asks it of the service hosting a call); never the
 * media-projection type. `startForeground` comes first thing, as Android asks of
 * a service started with `startForegroundService`. A restarted service has no call ([START_NOT_STICKY]). Swiping the app
 * away doesn't stop it (`stopWithTask=false`): the registry hangs up there (W7 § 10.4, K3-5), see [onTaskRemoved].
 */
class SpiralCallService : Service() {
    private lateinit var foreground: CallForeground
    private lateinit var notification: OngoingCallNotification
    private lateinit var telecom: CallTelecom

    /** Android refused the camera's type while the camera is on; asked again once it has been off or the app is in front. */
    private var isCameraTypeRefused = false

    override fun onCreate() {
        super.onCreate()
        val bindings = bindings<SpiralCallBindings>()
        foreground = bindings.callForeground()
        notification = bindings.ongoingCallNotification()
        telecom = bindings.callTelecom()
        foreground.service = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val call = foreground.onStartCommand()
        if (call == null) {
            // Every call ended before Android ran this. startForeground still comes first, or Android kills the app
            runCatchingExceptions { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification.placeholder(), microphoneType()) }
            stopSelf()
            return START_NOT_STICKY
        }
        forgetARefusedCameraType(call)
        if (!show(call, typesFor(call))) {
            foreground.onRefused()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /**
     * Draws [CallForeground.shown] again, with the camera's type added or dropped (§ 6.5). The service is already in the
     * foreground, so a refusal here never stops the call: Android 14+ refuses a while-in-use type added from the background
     * (`SecurityException`), and then the service stays a microphone service until the camera turns off.
     */
    internal fun redraw() {
        val call = foreground.shown.value ?: return
        forgetARefusedCameraType(call)
        val types = typesFor(call)
        if (show(call, types)) return
        if (types and cameraType() != 0) {
            // Not asked again while it can't be had; the call's camera stops, and its screen says why
            isCameraTypeRefused = true
            show(call, typesFor(call))
            foreground.onCameraTypeRefused(call.callId)
        }
    }

    /** A refused camera type is asked for again once the camera has been off, or an activity of ours is in front. */
    private fun forgetARefusedCameraType(call: OngoingCall) {
        if (!call.isCameraOn || foreground.isAppVisible) isCameraTypeRefused = false
    }

    private fun show(call: OngoingCall, types: Int): Boolean {
        val drawn: Notification = notification.build(call)
        return runCatchingExceptions {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, drawn, types)
        }.onFailure {
            // ForegroundServiceStartNotAllowedException, or a SecurityException: no microphone permission, or a while-in-use
            // type from the background (Android 14+)
            Timber.w("The call's foreground service was refused types %d: %s", types, it.javaClass.simpleName)
        }.isSuccess
    }

    /** The camera's type follows the camera, with its permission: added when it turns on, dropped when it turns off. */
    private fun typesFor(call: OngoingCall): Int {
        val camera = call.isCameraOn && !isCameraTypeRefused &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val phoneCall = if (telecom.holds(call.callId)) phoneCallType() else 0
        return microphoneType() or (if (camera) cameraType() else 0) or phoneCall
    }

    private fun phoneCallType() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL else 0

    private fun microphoneType() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0

    private fun cameraType() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0

    /**
     * Only the app's own card, the task of the launcher's activity, is a person closing the app. The call's window (and the ring's, and
     * the question before a second call) is in a task without a card, which Android removes by itself once the person opens another app.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val main = packageManager.getLaunchIntentForPackage(packageName)?.component
        if (main != null && rootIntent?.component == main) foreground.onTaskRemoved()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (foreground.service === this) foreground.service = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        val NOTIFICATION_ID = NotificationIdProvider.getForegroundServiceNotificationId(ForegroundServiceType.ONGOING_CALL)
    }
}
