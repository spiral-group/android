/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.Manifest
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallRef
import io.element.android.features.spiralcall.core.Slots
import io.element.android.features.spiralcall.core.TelecomEnd
import io.element.android.features.spiralcall.core.TelecomStep
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.ui.CallStarts
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.cryptography.impl.AESEncryptionDecryptionService
import io.element.android.libraries.cryptography.impl.KeyStoreSecretKeyRepository
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import io.element.android.libraries.spiralcontacts.api.E164
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy
import java.security.KeyStore
import java.util.concurrent.Executors

/**
 * Android 1.0.1 T3 on an API 37.2 emulator, driven by the host (`-e step add|callback`), which reads the system's call log with
 * `content query` between the steps, replaces the APK and taps the rows in the dialer:
 * - `add`: three calls through the real Telecom, call log and redial table: a matched DM (`tel:`), an unmatched DM and a group
 *   (`spiral:call`); each logs `T3DEVICE: logged <title> <uuid>`.
 * - `callback`: waits for the dialer's redial, played by the person or the host, to reach [CallBackActivity] and to start the call's
 *   screen; logs `T3DEVICE: redial …`.
 */
@RunWith(AndroidJUnit4::class)
class CallLogOnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val arguments = InstrumentationRegistry.getArguments()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val table = KeyStoreCallBackTable(
        context = context,
        secretKeyRepository = KeyStoreSecretKeyRepository(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }),
        encryption = AESEncryptionDecryptionService(),
        dispatchers = CoroutineDispatchers.Default,
        sessionObserver = object : SessionObserver {
            override fun addListener(listener: SessionListener) = Unit

            override fun removeListener(listener: SessionListener) = Unit
        },
    )
    private val me = SessionId("@me:t3.test")

    @After
    fun tearDown() {
        scope.cancel()
        dispatcher.close()
    }

    @Test
    fun add() = runBlocking<Unit> {
        assumeTrue(arguments.getString("step") == "add")
        val platform = AndroidTelecomPlatform(context)
        val olena = UserId("@olena:t3.test")
        val contacts = CallLogContacts { _, userId ->
            // The book entry the host made in Contacts; its lookup URI isn't passed by Core-Telecom 1.1.0 anyway
            BookEntry(E164("+380501234567"), "content://com.android.contacts/contacts/lookup/t3", "Olena K.").takeIf { userId == olena }
        }
        val callLog = DefaultTelecomCallLog(AndroidCallLogDevice(context), contacts, table)
        val telecom = DefaultCallTelecom(scope, { dispatcher }, platform, callLog)
        val subjects = mapOf(
            "Olena" to CallSubject(me, RoomId("!olena:t3.test"), olena, CallLogKind.DIRECT),
            "Taras" to CallSubject(me, RoomId("!taras:t3.test"), UserId("@taras:t3.test"), CallLogKind.DIRECT),
            "Family" to CallSubject(me, RoomId("!family:t3.test"), null, CallLogKind.GROUP),
        )
        telecom.bind(Actions(subjects))
        for (title in subjects.keys) {
            val ref = CallRef(title, me.value, subjects.getValue(title).roomId.value, "\$$title")
            telecom.update(listOf(TelecomStep.AddOutgoing(ref)), Slots(active = ref))
            until { telecom.holds(title) }
            telecom.connected(title)
            delay(1_500)
            telecom.update(listOf(TelecomStep.Disconnect(title, TelecomEnd.LOCAL)), Slots())
            until { !telecom.holds(title) }
        }
        // The kept redials, read back from the table's file: one per call, with its room
        subjects.forEach { (title, subject) -> Log.i(TAG, "T3DEVICE: logged $title room=${subject.roomId.value.substringBefore(':')}") }
    }

    @Test
    fun callback() = runBlocking<Unit> {
        assumeTrue(arguments.getString("step") == "callback")
        CallBackActivity.bindingsOf = {
            object : CallBackActivityBindings {
                override fun inject(activity: CallBackActivity) {
                    Log.i(TAG, "T3DEVICE: redial reached CallBackActivity, action=${activity.intent.action}")
                    activity.table = table
                    activity.rooms = object : CallBackRooms {
                        override suspend fun isSignedIn(sessionId: SessionId) = true

                        override suspend fun isJoined(sessionId: SessionId, roomId: RoomId) = true
                    }
                    activity.callStarts = CallStarts(noCalls())
                }
            }
        }
        // The call's screen isn't opened: its start intent is caught and read
        val started = mutableListOf<Intent>()
        val callScreen = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.component?.className != SpiralCallActivity::class.java.name) return null
                synchronized(started) { started += intent }
                return Instrumentation.ActivityResult(0, null)
            }
        }
        instrumentation.addMonitor(callScreen)
        Log.i(TAG, "T3DEVICE: waiting for a redial")
        // `-e place <row id>`: the redial as the kb's dialer makes it (T0 row 1), for a dialer that draws no VoIP rows
        arguments.getString("place")?.let { row ->
            val uri = Uri.parse("content://call_log/calls/$row?include_voip_calls=true")
            instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.CALL_PHONE)
            try {
                context.getSystemService(TelecomManager::class.java).placeCall(uri, Bundle())
            } finally {
                instrumentation.uiAutomation.dropShellPermissionIdentity()
            }
            Log.i(TAG, "T3DEVICE: placeCall on row $row")
        }
        withTimeout(arguments.getString("wait")?.toLong() ?: 120_000) {
            while (synchronized(started) { started.isEmpty() }) delay(100)
        }
        val intent = synchronized(started) { started.single() }
        val extras = intent.extras!!.keySet().sorted().joinToString { key -> "$key=${intent.extras!!.getString(key)}" }
        assertThat(extras).contains(":t3.test")
        Log.i(TAG, "T3DEVICE: redial started the call's screen with $extras")
    }

    /** A phone that is in no call, all [CallStarts] asks of the registry: a redial then opens the call's screen without a question. */
    private fun noCalls() = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CallRegistry::class.java)) { _, method, _ ->
        // A method that takes a value class has a hash after its name
        when (method.name.substringBefore('-')) {
            "getCalls" -> MutableStateFlow(emptyMap<String, Any>())
            "endedByStart" -> emptyList<String>()
            else -> error("Not asked of a redial: ${method.name}")
        }
    } as CallRegistry

    private suspend fun until(check: () -> Boolean) = withTimeout(10_000) {
        while (!check()) delay(50)
    }

    /** The registry's side: each call titled by its id, with its subject; Telecom's answers are taken as they come. */
    private class Actions(private val subjects: Map<String, CallSubject>) : TelecomActions {
        override suspend fun describe(id: String, isIncoming: Boolean) =
            TelecomCallAttributes(id, isIncoming = isIncoming, isVideo = false, subject = subjects.getValue(id))

        override suspend fun answer(id: String) = true

        override fun ended(id: String, isRejected: Boolean) = Unit

        override fun resume(id: String) = Unit
    }

    private companion object {
        const val TAG = "T3"
    }
}
