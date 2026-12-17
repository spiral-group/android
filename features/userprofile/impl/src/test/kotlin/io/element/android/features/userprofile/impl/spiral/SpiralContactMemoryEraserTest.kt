/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.model.ContactErasureCountsBody
import io.element.android.libraries.agentplatform.api.model.DeleteMemoryResponse
import io.element.android.libraries.agentplatform.api.rest.MeApi
import io.element.android.libraries.agentplatform.test.FakeAgentPlatformClient
import io.element.android.libraries.agentplatform.test.rest.FakeMeApi
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralContactMemoryEraserTest {
    private val bob = UserId("@bob:spiral.md")
    private val erased = AgentPlatformResult.Success(
        DeleteMemoryResponse(bob.value, 1, ContactErasureCountsBody(0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0), "purged"),
    )

    private class Rig(
        scope: TestScope,
        sessionScope: CoroutineScope = scope.backgroundScope,
        answer: suspend () -> AgentPlatformResult<DeleteMemoryResponse>,
    ) {
        var resyncs = 0
        val snackbars = SnackbarDispatcher()
        val eraser = SpiralContactMemoryEraser(
            sessionScope = sessionScope,
            platform = FakeAgentPlatformClient(
                me = object : MeApi by FakeMeApi() {
                    override suspend fun deleteMeMemory(contactMxid: String) = answer()
                },
            ),
            ownerBlocksResync = { resyncs++ },
            snackbarDispatcher = snackbars,
        )
    }

    @Test
    fun `the blocks are sent again whenever the erase may have landed`() = runTest {
        val cases = listOf(
            erased to 1,
            AgentPlatformResult.Failure(AgentPlatformError.Decoding("SerializationException")) to 1,
            AgentPlatformResult.Failure(AgentPlatformError.Network("IOException", mayHaveBeenSent = true)) to 1,
            AgentPlatformResult.Failure(AgentPlatformError.Http(502)) to 1,
            AgentPlatformResult.Failure(AgentPlatformError.Network("UnknownHostException", mayHaveBeenSent = false)) to 0,
            AgentPlatformResult.Failure(AgentPlatformError.Http(403)) to 0,
            AgentPlatformResult.Failure(AgentPlatformError.Http(400)) to 0,
        )
        for ((answer, resyncs) in cases) {
            val rig = Rig(this) { answer }
            rig.eraser.erase(bob, "Bob")
            assertThat(rig.resyncs).isEqualTo(resyncs)
        }
    }

    @Test
    fun `a success it couldn't read says done`() = runTest {
        val rig = Rig(this) { AgentPlatformResult.Failure(AgentPlatformError.Decoding("SerializationException")) }
        rig.eraser.erase(bob, "Bob")
        val text = rig.snackbars.snackbarMessage.first()?.spiralText as SpiralSnackbarText.Text
        assertThat(text.resId).isEqualTo(SpiralStrings.screen_room_member_details_erase_assistant_memory_done)
    }

    @Test
    fun `the page going away mid-request ends neither the erase nor the resync`() = runTest {
        val answer = CompletableDeferred<AgentPlatformResult<DeleteMemoryResponse>>()
        val rig = Rig(this) { answer.await() }
        val page = launch { rig.eraser.erase(bob, "Bob") }
        runCurrent()
        page.cancel()
        answer.complete(erased)
        runCurrent()
        assertThat(rig.resyncs).isEqualTo(1)
        assertThat(rig.snackbars.snackbarMessage.first()).isNotNull()
    }

    @Test
    fun `a throw neither ends the session's scope nor reaches the page`() = runTest {
        // A plain job, not a supervisor: the erase must be safe whatever the session's scope is made of
        val session = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        val rig = Rig(this, sessionScope = session) { error("unexpected") }
        rig.eraser.erase(bob, "Bob")
        assertThat(session.isActive).isTrue()
        assertThat(rig.resyncs).isEqualTo(1)
        val text = rig.snackbars.snackbarMessage.first()?.spiralText as SpiralSnackbarText.Text
        assertThat(text.resId).isEqualTo(SpiralStrings.screen_room_member_details_erase_assistant_memory_failed)
        session.cancel()
    }
}
