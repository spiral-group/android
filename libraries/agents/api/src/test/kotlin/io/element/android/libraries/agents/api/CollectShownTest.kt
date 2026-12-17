/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.aNeedsAction
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.withFakeLifecycleOwner
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CollectShownTest {
    private val store = FakeAgentsStore()
    private val owner = FakeLifecycleOwner(Lifecycle.State.RESUMED)

    @Test
    fun `a resource is shown while the screen is started`() = runTest {
        moleculeFlow(RecompositionMode.Immediate) {
            withFakeLifecycleOwner(owner) { store.collectShown(AgentsResource.Spaces).value }
        }.distinctUntilChanged().test {
            assertThat(awaitItem()).isEqualTo(AgentsRead.Loading)
            assertThat(store.shown).containsExactly(AgentsResource.Spaces)

            store.givenLoaded(AgentsResource.Spaces, someAgentSpaces())
            assertThat(awaitItem().valueOrNull()).isEqualTo(someAgentSpaces())

            // Under another screen, or the app in the background.
            owner.givenState(Lifecycle.State.CREATED)
            assertThat(store.shown).isEmpty()
            owner.givenState(Lifecycle.State.STARTED)
            assertThat(store.shown).containsExactly(AgentsResource.Spaces)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(store.shown).isEmpty()
    }

    @Test
    fun `what isn't visible is read and not shown, and another resource takes the place of the first`() = runTest {
        val isVisible = mutableStateOf(false)
        val resource = mutableStateOf<AgentsResource<out Any>>(AgentsResource.NeedsAction)
        moleculeFlow(RecompositionMode.Immediate) {
            withFakeLifecycleOwner(owner) {
                val current by resource
                store.collectShown(current, isVisible = isVisible.value).value
            }
        }.distinctUntilChanged().test {
            awaitItem()
            assertThat(store.shown).isEmpty()
            store.givenLoaded(AgentsResource.NeedsAction, aNeedsAction())
            assertThat(awaitItem().valueOrNull()).isEqualTo(aNeedsAction())

            isVisible.value = true
            testScheduler.runCurrent()
            assertThat(store.shown).containsExactly(AgentsResource.NeedsAction)

            resource.value = AgentsResource.Usage(AN_AGENT_ID)
            assertThat(awaitItem()).isEqualTo(AgentsRead.Loading)
            assertThat(store.shown).containsExactly(AgentsResource.Usage(AN_AGENT_ID))
            cancelAndIgnoreRemainingEvents()
        }
    }
}
