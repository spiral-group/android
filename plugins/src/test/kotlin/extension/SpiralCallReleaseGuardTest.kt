/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package extension

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpiralCallReleaseGuardTest {
    @Test
    fun `LiveKit and Spiral's call modules may ship`() {
        val components = listOf(
            "project :app",
            "project :features:spiralcall:impl",
            "project :features:spiralcall:core",
            "io.livekit:livekit-android:2.32.0-spiral.3",
            "com.github.davidliu:audioswitch:039a35aefab7747c557242fa216c9ea11743b604",
            "io.element.android:compound-android:26.11.0",
        )
        assertThat(strayCallComponents(components)).isEmpty()
    }

    @Test
    fun `element-call, its RTC core, the spike and callnative may not`() {
        val stray = listOf(
            "io.element.android:element-call:0.1.1",
            "io.element.android:element-call-embedded:0.28.2",
            "io.element.android:matrix-rtc-android:0.1.1",
            "project :features:spiralcall:spike",
            "project :features:callnative:impl",
        )
        assertThat(strayCallComponents(stray + "project :app")).containsExactlyElementsIn(stray)
    }

    @Test
    fun `LiveKit's screen capture and its service type are refused in the manifest`() {
        val manifest = """
            <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION" />
            <service android:name="io.livekit.android.room.track.screencapture.ScreenCaptureService"
                android:foregroundServiceType="mediaProjection" />
        """.trimIndent()
        assertThat(strayCallManifestEntries(manifest)).containsExactly(
            "io.livekit.android.room.track.screencapture.ScreenCaptureService",
            "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION",
            "mediaProjection",
        )
    }

    @Test
    fun `Spiral's call service passes`() {
        val manifest = """
            <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />
            <service android:name="io.element.android.features.spiralcall.impl.service.SpiralCallService"
                android:foregroundServiceType="microphone|camera|phoneCall" />
        """.trimIndent()
        assertThat(strayCallManifestEntries(manifest)).isEmpty()
    }

    // K3-6: the release ships exactly the calls' parts
    @Test
    fun `the calls' parts as K3-6 ships them pass`() {
        assertThat(callManifestProblems(shipped)).isEmpty()
    }

    @Test
    fun `another service with a call's type is refused, as is the push fetch's on it`() {
        val more = shipped.replace(
            "</manifest>",
            """<service android:name="a.Other" android:exported="false" android:foregroundServiceType="phoneCall|shortService" /></manifest>""",
        )
        assertThat(callManifestProblems(more)).containsExactly("service type phoneCall", "service type shortService")
    }

    @Test
    fun `another foreground-service permission or type is refused, the push fetch's own isn't`() {
        val more = shipped.replace(
            "</manifest>",
            """<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
            <service android:name="a.Sync" android:exported="false" android:foregroundServiceType="dataSync" /></manifest>""",
        )
        assertThat(callManifestProblems(more)).containsExactly("permission FOREGROUND_SERVICE_DATA_SYNC", "service type dataSync")
    }

    @Test
    fun `the call service without its camera type, an exported call screen, a missing receiver are refused`() {
        val screen = "io.element.android.features.spiralcall.impl.ui.SpiralCallActivity"
        val broken = shipped
            .replace("microphone|camera|phoneCall", "microphone|phoneCall")
            .replace("""android:name="$screen" android:exported="false"""", """android:name="$screen" android:exported="true"""")
            .replace("""<receiver android:name="io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver" android:exported="false" />""", "")
        assertThat(callManifestProblems(broken)).containsExactly(
            "io.element.android.features.spiralcall.impl.service.SpiralCallService without exactly microphone|camera|phoneCall",
            "$screen exported",
            "missing io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver",
        )
    }

    @Test
    fun `a ring without the full-screen permission, or the camera's service permission, is refused`() {
        val broken = shipped.replace("""<uses-permission android:name="android.permission.USE_FULL_SCREEN_INTENT" />""", "")
            .replace("""<uses-permission android:name="android.permission.FOREGROUND_SERVICE_CAMERA" />""", "")
        assertThat(callManifestProblems(broken)).containsExactly("no permission FOREGROUND_SERVICE_CAMERA", "no permission USE_FULL_SCREEN_INTENT")
    }

    @Test
    fun `a call service that Telecom couldn't run as a phone call is refused`() {
        val broken = shipped.replace("""<uses-permission android:name="android.permission.MANAGE_OWN_CALLS" />""", "")
            .replace("""<uses-permission android:name="android.permission.FOREGROUND_SERVICE_PHONE_CALL" />""", "")
        assertThat(callManifestProblems(broken)).containsExactly("no permission FOREGROUND_SERVICE_PHONE_CALL", "no permission MANAGE_OWN_CALLS")
    }

    private val shipped = """
        <manifest>
        <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
        <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />
        <uses-permission android:name="android.permission.FOREGROUND_SERVICE_CAMERA" />
        <uses-permission android:name="android.permission.FOREGROUND_SERVICE_PHONE_CALL" />
        <uses-permission android:name="android.permission.MANAGE_OWN_CALLS" />
        <uses-permission android:name="android.permission.USE_FULL_SCREEN_INTENT" />
        <service android:name="io.element.android.libraries.push.impl.push.FetchPushForegroundService" android:exported="false" android:foregroundServiceType="shortService" />
        <service android:name="io.element.android.features.spiralcall.impl.service.SpiralCallService" android:exported="false" android:foregroundServiceType="microphone|camera|phoneCall" />
        <receiver android:name="io.element.android.features.spiralcall.impl.service.SpiralCallActionReceiver" android:exported="false" />
        <activity android:name="io.element.android.features.spiralcall.impl.ui.SpiralCallActivity" android:exported="false" android:launchMode="singleTask" />
        <activity android:name="io.element.android.features.spiralcall.impl.ui.EndCurrentCallActivity" android:exported="false" android:launchMode="singleTask" />
        <activity android:name="io.element.android.features.call.impl.ui.IncomingCallActivity" android:exported="false" />
        <receiver android:name="io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver" android:exported="false" />
        </manifest>
    """.trimIndent()
}
