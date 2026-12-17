/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package extension

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpiralCallReleaseGuardTest {
    // K3b fork review: R8 renaming or dropping these brings back a leaked cryptor observer per call, silently
    @Test
    fun `R8 keeps the FrameCryptor members the fork reaches by reflection`() {
        val kept = listOf(
            "livekit.org.webrtc.FrameCryptor: long nativeFrameCryptor",
            "livekit.org.webrtc.FrameCryptor: long observerPtr",
            "livekit.org.webrtc.FrameCryptor: long nativeSetObserver(long,livekit.org.webrtc.FrameCryptor\$Observer)",
            "livekit.org.webrtc.FrameCryptor: void nativeUnSetObserver(long)",
        ).joinToString("\n")
        assertThat(cryptorKeepProblems(kept)).isEmpty()
        assertThat(cryptorKeepProblems(kept.lines().filterNot { "observerPtr" in it }.joinToString("\n")))
            .containsExactly("livekit.org.webrtc.FrameCryptor: long observerPtr")
    }

    // Check of a fix: a variant that can't be read as minify-capable fails, rather than reading as not minified
    @Test
    fun `whether a variant is minified comes from AGP, and a variant it can't tell fails the build`() {
        val minified = object : com.android.build.api.variant.CanMinifyCode {
            override val isMinifyEnabled = true
        }
        val plain = object : com.android.build.api.variant.CanMinifyCode {
            override val isMinifyEnabled = false
        }
        assertThat(minifyEnabledOf(minified, "GplayRelease")).isTrue()
        assertThat(minifyEnabledOf(plain, "GplayRelease")).isFalse()
        val failure = try {
            minifyEnabledOf(Any(), "GplayRelease")
            null
        } catch (e: org.gradle.api.GradleException) {
            e
        }
        assertThat(failure?.message).contains("can't tell whether GplayRelease is minified")
    }

    // The release build of 2026-12-06: AGP 9.3's `optimization { enable = true }` ran R8 while AGP's variant said it wasn't
    // minified, and the keep check was left out of the build without a word
    @Test
    fun `R8's task in a variant read as not minified fails instead of skipping the keep check`() {
        val problem = cryptorKeepWiringProblem(false, setOf("minifyGplayReleaseWithR8"), "minifyGplayReleaseWithR8", "checkCryptorKeepGplayRelease")
        assertThat(problem).contains("checkCryptorKeepGplayRelease")
        assertThat(problem).contains("not minified")
    }

    @Test
    fun `a minified variant without R8's task, or without its seeds, fails instead of skipping the keep check`() {
        val problem = cryptorKeepWiringProblem(true, setOf("packageGplayRelease"), "minifyGplayReleaseWithR8", "checkCryptorKeepGplayRelease")
        assertThat(problem).contains("minifyGplayReleaseWithR8")
        assertThat(cryptorKeepWiringProblem(true, setOf("minifyGplayReleaseWithR8"), "minifyGplayReleaseWithR8", "check")).isNull()
        assertThat(cryptorKeepWiringProblem(false, emptySet(), "minifyGplayDebugWithR8", "check")).isNull()
        val missing = java.io.File.createTempFile("no-seeds", ".txt").also { it.delete() }
        val failure = try {
            readSeeds(missing)
            null
        } catch (e: org.gradle.api.GradleException) {
            e
        }
        assertThat(failure?.message).contains("No R8 seeds")
    }

    @Test
    fun `LiveKit and Spiral's call modules may ship`() {
        val components = listOf(
            "project :app",
            "project :features:spiralcall:impl",
            "project :features:spiralcall:core",
            "io.livekit:livekit-android:2.31.0-spiral.6",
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
    fun `LiveKit's screen capture and a phone or projection service type are refused in the manifest`() {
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
        assertThat(strayCallManifestEntries("""<service android:foregroundServiceType="phoneCall" />""")).containsExactly("phoneCall")
    }

    @Test
    fun `Spiral's call service with microphone and camera passes`() {
        val manifest = """
            <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />
            <service android:name="io.element.android.features.spiralcall.impl.service.SpiralCallService"
                android:foregroundServiceType="microphone|camera" />
        """.trimIndent()
        assertThat(strayCallManifestEntries(manifest)).isEmpty()
    }

    // K3-6: the release ships exactly the calls' parts
    @Test
    fun `the calls' parts as K3-6 ships them pass`() {
        assertThat(callManifestProblems(shipped)).isEmpty()
    }

    @Test
    fun `another foreground-service permission or type is refused, the push fetch's short service isn't`() {
        val more = shipped.replace(
            "</manifest>",
            """<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
            <service android:name="a.Sync" android:exported="false" android:foregroundServiceType="dataSync|shortService" /></manifest>""",
        )
        assertThat(callManifestProblems(more)).containsExactly("permission FOREGROUND_SERVICE_DATA_SYNC", "service type dataSync")
    }

    @Test
    fun `the call service without its camera type, an exported call screen, a missing receiver are refused`() {
        val screen = "io.element.android.features.spiralcall.impl.ui.SpiralCallActivity"
        val broken = shipped
            .replace("microphone|camera", "microphone")
            .replace("""android:name="$screen" android:exported="false"""", """android:name="$screen" android:exported="true"""")
            .replace("""<receiver android:name="io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver" android:exported="false" />""", "")
        assertThat(callManifestProblems(broken)).containsExactly(
            "io.element.android.features.spiralcall.impl.service.SpiralCallService without exactly microphone|camera",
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

    private val shipped = """
        <manifest>
        <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
        <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE" />
        <uses-permission android:name="android.permission.FOREGROUND_SERVICE_CAMERA" />
        <uses-permission android:name="android.permission.USE_FULL_SCREEN_INTENT" />
        <service android:name="io.element.android.libraries.push.impl.push.FetchPushForegroundService" android:exported="false" android:foregroundServiceType="shortService" />
        <service android:name="io.element.android.features.spiralcall.impl.service.SpiralCallService" android:exported="false" android:foregroundServiceType="microphone|camera" />
        <receiver android:name="io.element.android.features.spiralcall.impl.service.SpiralCallActionReceiver" android:exported="false" />
        <activity android:name="io.element.android.features.spiralcall.impl.ui.SpiralCallActivity" android:exported="false" android:launchMode="singleTask" />
        <activity android:name="io.element.android.features.call.impl.ui.IncomingCallActivity" android:exported="false" />
        <receiver android:name="io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver" android:exported="false" />
        </manifest>
    """.trimIndent()
}
