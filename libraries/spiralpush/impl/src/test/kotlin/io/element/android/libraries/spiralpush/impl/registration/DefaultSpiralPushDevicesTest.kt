/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.spiralpush.impl.registration

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.features.logout.api.BeforeSignOut
import io.element.android.features.logout.api.around
import io.element.android.features.logout.impl.spiral.DefaultBeforeSignOutSteps
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.RegisterPushDeviceRequest
import io.element.android.libraries.agentplatform.api.model.RemovePushDeviceRequest
import io.element.android.libraries.agentplatform.api.rest.NotificationsApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeNotificationsApi
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.push.impl.BuildConfig
import io.element.android.libraries.pushstore.test.userpushstore.clientsecret.FakePushClientSecret
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import io.element.android.libraries.spiralpush.impl.FakeSpiralNotificationsAllowed
import io.element.android.libraries.workmanager.api.WorkManagerRequestBuilder
import io.element.android.libraries.workmanager.api.WorkManagerRequestType
import io.element.android.libraries.workmanager.api.WorkManagerRequestWrapper
import io.element.android.libraries.workmanager.test.FakeWorkManagerScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class DefaultSpiralPushDevicesTest {
    @get:Rule
    val expect: Expect = Expect.create()

    /** A13 § 12 F, one run per row: the steps, the platform's answers in order, the requests sent and the state after. */
    @Test
    fun `the registry vectors`() {
        for (row in registryVectors()) {
            runTest {
            val harness = Harness(row.getValue("answers").jsonArray.toMutableList(), scope = backgroundScope)
            for (step in row.getValue("steps").jsonArray.map { it.jsonPrimitive.content }) harness.run(step)
            val name = row["note"]?.jsonPrimitive?.content ?: row.getValue("steps").toString()
            expect.withMessage("requests of $name").that(harness.requests).isEqualTo(row.getValue("requests").jsonArray.map { it.jsonPrimitive.content })
            val state = harness.store.current
            val desired = state.pushKey?.takeIf { harness.signedIn }
            expect.withMessage("desired of $name").that(desired).isEqualTo((row["desired"] as? JsonPrimitive)?.contentOrNull)
            expect.withMessage("stale of $name").that(state.onServer - setOfNotNull(desired))
                .isEqualTo(row.getValue("stale").jsonArray.map { it.jsonPrimitive.content }.toSet())
            expect.withMessage("work of $name").that(harness.workPending).isEqualTo(row.getValue("work").jsonPrimitive.boolean)
        }
        }
    }

    @Test
    fun `a registration carries the app's id, the key and the session's secret`() = runTest {
        val sent = mutableListOf<RegisterPushDeviceRequest>()
        val harness = Harness(mutableListOf(JsonPrimitive(204)), onRegister = { sent += it })
        harness.run("reg K1")
        assertThat(sent).containsExactly(RegisterPushDeviceRequest(appId = BuildConfig.PUSHER_APP_ID, pushkey = "K1", clientSecret = "S"))
        assertThat(BuildConfig.PUSHER_APP_ID).isEqualTo("md.spiral.messenger.android")
    }

    @Test
    fun `a refused sign-out registers the phone again, so the session that stays keeps its pushes`() = runTest {
        val harness = Harness(mutableListOf(JsonPrimitive(204), JsonPrimitive(204), JsonPrimitive(204)), scope = backgroundScope)
        harness.run("reg K1")
        harness.run("end")
        assertThat(harness.requests).containsExactly("R K1 S", "D K1").inOrder()
        harness.run("refused")
        runCurrent()
        // In the background, once there is a network
        assertThat(harness.workPending).isTrue()
        harness.run("work")
        assertThat(harness.requests).containsExactly("R K1 S", "D K1", "R K1 S").inOrder()
        assertThat(harness.workPending).isFalse()
    }

    @Test
    fun `a refused sign-out whose removal hangs past the steps' bound still registers the session again`() = runTest {
        val harness = Harness(mutableListOf(JsonPrimitive(204), JsonPrimitive("slow 10s"), JsonPrimitive(204)), scope = backgroundScope)
        harness.run("reg K1")
        val steps = DefaultBeforeSignOutSteps(
            steps = emptySet(),
            sessionSteps = setOf(SpiralPushSignOutStep(harness.devices)),
            matrixClient = FakeMatrixClient(sessionId = A_SESSION_ID),
        )
        // The server refuses, and the person taps Cancel: the session stays
        runCatchingExceptions { steps.around { error("refused") } }
        runCurrent()
        assertThat(harness.workPending).isTrue()
        harness.run("work")
        assertThat(harness.requests).containsExactly("R K1 S", "D K1", "R K1 S").inOrder()
        assertThat(harness.workPending).isFalse()
    }

    @Test
    fun `a sign-out cut short during its removal leaves the record true, so the session that stays registers again`() = runTest {
        // The steps' own bound, or the screen going: the removal is cancelled before it ends (review of A13 commit 5)
        val harness = Harness(mutableListOf(JsonPrimitive(204), JsonPrimitive("slow 10s"), JsonPrimitive(204)), scope = backgroundScope)
        harness.run("reg K1")
        val steps = DefaultBeforeSignOutSteps(
            steps = emptySet(),
            sessionSteps = setOf(SpiralPushSignOutStep(harness.devices)),
            matrixClient = FakeMatrixClient(sessionId = A_SESSION_ID),
        )
        val signOut = launch { steps.around { error("never asked") } }
        advanceTimeBy(1.seconds)
        // Written before the removal was sent, not on its way out
        assertThat(harness.store.current.registered).isNull()
        signOut.cancel()
        runCurrent()
        assertThat(harness.store.current.registered).isNull()
        assertThat(harness.store.current.onServer).containsExactly("K1")
        harness.run("work")
        assertThat(harness.requests).containsExactly("R K1 S", "D K1", "R K1 S").inOrder()
    }

    @Test
    fun `a registration that lands while the session signs out doesn't stop the session that stays from registering again`() = runTest {
        val harness = Harness(mutableListOf(JsonPrimitive(204), JsonPrimitive(204), JsonPrimitive(204)), scope = backgroundScope)
        harness.run("reg K1")
        harness.run("end")
        // A watcher's or a new id's registration, sent before the sign-out began, answered after it began
        harness.store.current = harness.store.current.copy(registered = "K1", onServer = setOf("K1"))
        harness.run("refused")
        runCurrent()
        harness.run("work")
        assertThat(harness.requests).containsExactly("R K1 S", "D K1", "R K1 S").inOrder()
    }

    @Test
    fun `the removal's bound ends inside the bound of the steps before a sign-out`() = runTest {
        // The steps' bound, measured: a step that never ends is cut at it
        createStepsBound()
        val outer = currentTime
        assertThat(outer).isGreaterThan(0)
        assertThat(SpiralPushDevices.END_BOUND.inWholeMilliseconds).isLessThan(outer)
    }

    private suspend fun createStepsBound() = DefaultBeforeSignOutSteps(
        steps = setOf(BeforeSignOut { awaitCancellation() }),
        sessionSteps = emptySet(),
        matrixClient = FakeMatrixClient(sessionId = A_SESSION_ID),
    ).runAll()

    @Test
    fun `a refusal without a sign-out under way changes nothing`() = runTest {
        val harness = Harness(mutableListOf(JsonPrimitive(204)), scope = backgroundScope)
        harness.run("reg K1")
        harness.run("refused")
        runCurrent()
        assertThat(harness.workPending).isFalse()
    }

    @Test
    fun `a sign-out offline holds nothing up for longer than the bound`() = runTest {
        val harness = Harness(mutableListOf(JsonPrimitive(204), JsonPrimitive("slow 10s")), scope = backgroundScope)
        harness.run("reg K1")
        val start = currentTime
        harness.run("end")
        assertThat(currentTime - start).isEqualTo(SpiralPushDevices.END_BOUND.inWholeMilliseconds)
    }

    @Test
    fun `nothing is asked of the platform when there is nothing to do`() = runTest {
        val harness = Harness(mutableListOf())
        harness.run("rem K1")
        assertThat(harness.requests).isEmpty()
        assertThat(harness.workPending).isFalse()
    }

    @Test
    fun `a phone that can't show the platform's pushes isn't registered, and is taken off when that changes`() = runTest {
        val harness = Harness(mutableListOf(JsonPrimitive(204), JsonPrimitive(204), JsonPrimitive(204)))
        harness.run("reg K1")
        // Revoked, the switch, or the approvals and feed channels off
        harness.allowed.direct = false
        harness.devices.reconcile(FakeMatrixClient(sessionId = A_SESSION_ID))
        assertThat(harness.requests).containsExactly("R K1 S", "D K1").inOrder()
        // The key stays known: allowed again, the rule registers it
        harness.allowed.direct = true
        harness.devices.reconcile(FakeMatrixClient(sessionId = A_SESSION_ID))
        assertThat(harness.requests).containsExactly("R K1 S", "D K1", "R K1 S").inOrder()
    }

    @Test
    fun `a signed-out session registers nothing`() = runTest {
        val harness = Harness(mutableListOf(), sessionStore = InMemorySessionStore())
        harness.run("reg K1")
        assertThat(harness.requests).isEmpty()
    }

    @Test
    fun `a session signs out from the removal's start until it is gone or stays`() = runTest {
        val harness = Harness(mutableListOf(JsonPrimitive(204), JsonPrimitive(204), JsonPrimitive(204), JsonPrimitive(204)), scope = backgroundScope)
        harness.run("reg K1")
        assertThat(harness.devices.isSigningOut(A_SESSION_ID)).isFalse()
        harness.run("end")
        assertThat(harness.devices.isSigningOut(A_SESSION_ID)).isTrue()
        harness.run("refused")
        assertThat(harness.devices.isSigningOut(A_SESSION_ID)).isFalse()
        harness.run("end")
        harness.sessionObserver.onSessionDeleted(A_SESSION_ID.value)
        assertThat(harness.devices.isSigningOut(A_SESSION_ID)).isFalse()
    }

    @Test
    fun `the session's deletion forgets its state`() = runTest {
        val harness = Harness(mutableListOf(JsonPrimitive(204)))
        harness.run("reg K1")
        harness.sessionObserver.onSessionDeleted(A_SESSION_ID.value)
        assertThat(harness.store.current).isEqualTo(SpiralPushDeviceRecord())
    }

    private fun registryVectors(): List<JsonObject> {
        val stream = checkNotNull(javaClass.getResourceAsStream("/vectors/push_registry.json"))
        return Json.parseToJsonElement(stream.use { it.reader().readText() }).jsonArray.map { it.jsonObject }
    }

    private class Harness(
        private val answers: MutableList<JsonElement>,
        private val onRegister: (RegisterPushDeviceRequest) -> Unit = {},
        sessionStore: SessionStore = InMemorySessionStore(listOf(aSessionData(sessionId = A_SESSION_ID.value))),
        scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
    ) {
        val requests = mutableListOf<String>()
        val store = InMemorySpiralPushDeviceStore()
        val sessionObserver = FakeSessionObserver()
        var workPending = false
        var signedIn = true
        val allowed = FakeSpiralNotificationsAllowed()
        private val client = FakeMatrixClient(sessionId = A_SESSION_ID)
        private val notifications = object : NotificationsApi by FakeNotificationsApi() {
            override suspend fun registerPushDevice(body: RegisterPushDeviceRequest): AgentPlatformResult<Unit> {
                onRegister(body)
                requests += "R ${body.pushkey} ${body.clientSecret}"
                return answer()
            }

            override suspend fun removePushDevice(body: RemovePushDeviceRequest): AgentPlatformResult<Unit> {
                requests += "D ${body.pushkey}"
                return answer()
            }
        }
        val devices = DefaultSpiralPushDevices(
            storeFactory = { store },
            sessionStore = sessionStore,
            notificationsAllowed = allowed,
            agentPlatformClientFactory = { FakeAgentPlatformClient(notifications = notifications) },
            pushClientSecret = FakePushClientSecret(getSecretForUserResult = { "S" }),
            workManagerScheduler = FakeWorkManagerScheduler(
                submitLambda = { workPending = true },
                cancelLambda = { _, type -> if (type == WorkManagerRequestType.SPIRAL_PUSH_DEVICE) workPending = false },
            ),
            requestBuilderFactory = { NoWork },
            sessionObserver = sessionObserver,
            appCoroutineScope = scope,
        )

        private suspend fun answer(): AgentPlatformResult<Unit> {
            val status = (answers.removeAt(0) as JsonPrimitive).content
            return when {
                status == "offline" -> AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false))
                status.startsWith("slow") -> {
                    delay(10.seconds)
                    AgentPlatformResult.Success(Unit, 204)
                }
                status == "204" -> AgentPlatformResult.Success(Unit, 204)
                else -> AgentPlatformResult.Failure(AgentPlatformError.Http(status.toInt()))
            }
        }

        suspend fun run(step: String) {
            val parts = step.split(" ")
            when (parts[0]) {
                "reg" -> devices.setPushKey(client, parts[1].takeUnless { step.endsWith("at unifiedpush") })
                "rem" -> devices.removePushKey(client, parts[1])
                "work" -> if (devices.reconcileOnce(client) != SpiralPushDevices.Outcome.Retry) workPending = false
                "end" -> devices.endSession(client).also { signedIn = false }
                "refused" -> devices.sessionStays(A_SESSION_ID).also { signedIn = true }
                else -> error("Unknown step $step")
            }
        }
    }
}

/** The fake scheduler never builds it. */
private object NoWork : WorkManagerRequestBuilder {
    override suspend fun build(): Result<List<WorkManagerRequestWrapper>> = Result.success(emptyList())
}
