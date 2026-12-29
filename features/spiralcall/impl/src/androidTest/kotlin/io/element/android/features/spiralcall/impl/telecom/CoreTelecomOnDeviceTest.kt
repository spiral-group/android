/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallTone
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TelecomEnd
import io.element.android.features.spiralcall.core.TelecomStep
import io.element.android.features.spiralcall.impl.audio.AndroidCallAudio
import io.element.android.features.spiralcall.impl.audio.CallTonePlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Android 1.0.1 T1 on the emulator, through the platform's Telecom: the real [AndroidTelecomPlatform] and [DefaultCallTelecom], the
 * registry played by [Actions]. Each step Telecom refused would fail here, as a refused [TelecomControl] call or a crash (T0 row 5).
 * The SIM call and the process death need the host (`adb emu gsm`, a kill): they run only with `-e host true`, driven by the lane's
 * script, which reads the `T1DEVICE` lines. Skipped before Android 14, where our calls don't go through Telecom.
 */
@RunWith(AndroidJUnit4::class)
class CoreTelecomOnDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val arguments = InstrumentationRegistry.getArguments()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val platform = Recording(AndroidTelecomPlatform(context))
    private val telecom = DefaultCallTelecom(scope, { dispatcher }, platform, NoCallLog)
    private val actions = Actions()

    init {
        telecom.bind(actions)
    }

    @Before
    fun setUp() {
        assumeTrue(AndroidTelecomPlatform.isSupported(Build.VERSION.SDK_INT) { true })
    }

    @After
    fun tearDown() {
        scope.cancel()
        dispatcher.close()
    }

    private fun ref(id: String) = CallRef(id, "@me:t1", "!$id:t1", "\$$id")

    private fun step(slots: Slots, vararg steps: TelecomStep) = telecom.update(steps.toList(), slots)

    private suspend fun until(what: String, check: () -> Boolean) = withTimeout(10_000) {
        while (!check()) delay(50)
        Log.i(TAG, "T1DEVICE: $what")
    }

    private suspend fun ringAndAnswer(id: String, isVideo: Boolean = false, slots: Slots = Slots()) {
        actions.isVideo = isVideo
        step(slots.copy(ringing = ref(id)), TelecomStep.AddIncoming(ref(id)))
        until("$id added") { platform.controls[id] != null }
        step(slots.copy(active = ref(id)), TelecomStep.Answer(id))
        until("$id answered") { platform.results.contains("$id answer:${if (isVideo) "video" else "audio"}=true") }
    }

    private suspend fun end(id: String, end: TelecomEnd, slots: Slots = Slots()) {
        step(slots, TelecomStep.Disconnect(id, end))
        until("$id gone") { !telecom.holds(id) }
    }

    @Test
    fun answerTakesBothCallTypesAndEveryEndIsTakenByTelecom() = runBlocking {
        // Answered audio and video calls, ended LOCAL and REMOTE; rings ended MISSED and REJECTED
        ringAndAnswer("audio")
        end("audio", TelecomEnd.LOCAL)
        ringAndAnswer("video", isVideo = true)
        end("video", TelecomEnd.REMOTE)
        for ((id, why) in listOf("missed" to TelecomEnd.MISSED, "rejected" to TelecomEnd.REJECTED)) {
            step(Slots(ringing = ref(id)), TelecomStep.AddIncoming(ref(id)))
            until("$id added") { platform.controls[id] != null }
            end(id, why)
        }
        assertThat(platform.results).containsAtLeast(
            "audio disconnect:LOCAL=true",
            "video disconnect:REMOTE=true",
            "missed disconnect:MISSED=true",
            "rejected disconnect:REJECTED=true",
        )
        assertThat(platform.results.filter { it.endsWith("=false") }).isEmpty()
    }

    @Test
    fun anOutgoingCallIsActiveOnceConnected() = runBlocking {
        step(Slots(active = ref("out")), TelecomStep.AddOutgoing(ref("out")))
        until("out added") { platform.controls["out"] != null }
        telecom.connected("out")
        until("out active") { platform.results.contains("out setActive=true") }
        end("out", TelecomEnd.LOCAL)
    }

    @Test
    fun aRingDuringACallLeavesItActiveAndADeclineNeedsNothing() = runBlocking {
        ringAndAnswer("first")
        step(Slots(active = ref("first"), ringing = ref("second")), TelecomStep.AddIncoming(ref("second")))
        until("second added") { platform.controls["second"] != null }
        delay(1_000)
        // On this image Telecom holds nothing for a ring
        assertThat(platform.inactive).doesNotContain("first")
        end("second", TelecomEnd.REJECTED, Slots(active = ref("first")))
        delay(500)
        assertThat(platform.inactive).doesNotContain("first")
        end("first", TelecomEnd.LOCAL)
        assertThat(platform.results.filter { it.endsWith("=false") }).isEmpty()
    }

    @Test
    fun aSecondCallTelecomHoldsTheFirstForIsFollowedByItsResume() = runBlocking {
        ringAndAnswer("first")
        // A second call of ours made active with no hold step: Telecom holds the first itself (T0 row 5)
        step(Slots(active = ref("first")), TelecomStep.AddOutgoing(ref("second")))
        until("second added") { platform.controls["second"] != null }
        telecom.connected("second")
        until("first held by Telecom") { platform.inactive.contains("first") }
        // The second ends: nothing in Telecom resumes the first, DefaultCallTelecom does
        end("second", TelecomEnd.LOCAL, Slots(active = ref("first")))
        until("first active again") { platform.results.contains("first setActive=true") }
        end("first", TelecomEnd.LOCAL)
        assertThat(platform.results.filter { it.endsWith("=false") }).isEmpty()
    }

    @Test
    fun aSwapHoldsAndResumesInTelecom() = runBlocking {
        ringAndAnswer("first")
        step(Slots(active = ref("first"), ringing = ref("second")), TelecomStep.AddIncoming(ref("second")))
        until("second added") { platform.controls["second"] != null }
        // The registry's answer of the second: the first held, the second answered
        step(Slots(active = ref("second"), held = ref("first")), TelecomStep.Hold("first"), TelecomStep.Answer("second"))
        until("second answered") { platform.results.contains("second answer:audio=true") }
        step(Slots(active = ref("first"), held = ref("second")), TelecomStep.Hold("second"), TelecomStep.Resume("first"))
        until("swapped") { platform.results.contains("first setActive=true") }
        end("second", TelecomEnd.LOCAL, Slots(active = ref("first")))
        end("first", TelecomEnd.LOCAL)
        assertThat(platform.results).containsAtLeast("first setInactive=true", "second setInactive=true", "first setActive=true")
        assertThat(platform.results.filter { it.endsWith("=false") }).isEmpty()
    }

    /** With the host: a SIM call (`adb emu gsm call`, answered, cancelled) holds our call and gives it back. */
    @Test
    fun aSimCallHoldsOurCallAndItIsActiveAgainAfter() = runBlocking {
        assumeTrue(arguments.getString("host") == "true")
        val audio = AndroidCallAudio(context, Silent, telecom)
        ringAndAnswer("sim")
        audio.claim("sim", CallMedia.AUDIO, CallScope.DIRECT)
        // Telecom sets the mode itself, a moment after the answer (T0 row 4)
        val audioManager = context.getSystemService(AudioManager::class.java)
        until("Telecom's mode") { audioManager.mode == AudioManager.MODE_IN_COMMUNICATION }
        Log.i(TAG, "T1DEVICE: ready for the SIM call")
        withTimeout(90_000) { while (!audio.isPhoneCallActive.value) delay(100) }
        Log.i(TAG, "T1DEVICE: held by the SIM call")
        withTimeout(90_000) { while (audio.isPhoneCallActive.value) delay(100) }
        Log.i(TAG, "T1DEVICE: the SIM call is over")
        until("sim active again") { platform.results.count { it == "sim setActive=true" } >= 1 || platform.active.contains("sim") }
        audio.release("sim")
        end("sim", TelecomEnd.LOCAL)
    }

    /** With the host: a call up when the process is killed; the host reads Telecom's calls before and after. */
    @Test
    fun aCallUpWhenTheProcessDies() = runBlocking {
        assumeTrue(arguments.getString("host") == "true")
        ringAndAnswer("death")
        // The call is up in Telecom when the host kills the process; the host reads Telecom's calls before and after the kill
        assertThat(telecom.holds("death")).isTrue()
        assertThat(platform.results).contains("death answer:audio=true")
        Log.i(TAG, "T1DEVICE: call up, kill me")
        delay(60_000)
    }

    private object Silent : CallTonePlayer {
        override fun play(tone: CallTone) = Unit

        override fun stop() = Unit
    }

    private class Actions : TelecomActions {
        var isVideo = false
        val ended: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override suspend fun describe(id: String, isIncoming: Boolean) = TelecomCallAttributes("T1 $id", isIncoming, isVideo)

        override suspend fun answer(id: String) = true

        override fun ended(id: String, isRejected: Boolean) {
            ended += id
        }

        override fun resume(id: String) = Unit
    }

    /** The real platform, recording each control call's result by the call's id (the title's last word). */
    private class Recording(private val real: TelecomPlatform) : TelecomPlatform {
        val controls: MutableMap<String, TelecomControl> = Collections.synchronizedMap(mutableMapOf())
        val results: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val inactive: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
        val active: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

        override fun register() = real.register()

        override suspend fun addCall(call: TelecomCallAttributes, callbacks: TelecomCallbacks, onReady: (TelecomControl) -> Unit) {
            val id = call.title.substringAfterLast(' ')
            val watched = object : TelecomCallbacks {
                override suspend fun onAnswer() = callbacks.onAnswer()

                override suspend fun onDisconnect(isRejected: Boolean) = callbacks.onDisconnect(isRejected)

                override suspend fun onSetActive() {
                    Log.i(TAG, "T1DEVICE: Telecom set $id active")
                    active += id
                    inactive -= id
                    callbacks.onSetActive()
                }

                override suspend fun onSetInactive() {
                    Log.i(TAG, "T1DEVICE: Telecom set $id inactive")
                    inactive += id
                    active -= id
                    callbacks.onSetInactive()
                }
            }
            real.addCall(call, watched) { control ->
                val recorded = Recorded(id, control, results)
                controls[id] = recorded
                onReady(recorded)
            }
        }
    }

    private class Recorded(private val id: String, private val real: TelecomControl, private val results: MutableList<String>) : TelecomControl by real {
        private fun note(what: String, result: Boolean) = result.also {
            Log.i(TAG, "T1DEVICE: $id $what=$it")
            results += "$id $what=$it"
        }

        override suspend fun answer(isVideo: Boolean) = note("answer:${if (isVideo) "video" else "audio"}", real.answer(isVideo))

        override suspend fun setActive() = note("setActive", real.setActive())

        override suspend fun setInactive() = note("setInactive", real.setInactive())

        override suspend fun disconnect(end: TelecomEnd) = note("disconnect:$end", real.disconnect(end))

        override suspend fun requestEndpoint(key: String) = note("endpoint", real.requestEndpoint(key))
    }

    private companion object {
        const val TAG = "T1"
    }
}
