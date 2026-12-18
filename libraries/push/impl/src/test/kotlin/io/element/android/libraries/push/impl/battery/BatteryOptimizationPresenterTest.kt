/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.battery

import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.push.api.battery.BatteryOptimizationEvent
import io.element.android.libraries.push.impl.push.FakeMutableBatteryOptimizationStore
import io.element.android.libraries.push.impl.push.MutableBatteryOptimizationStore
import io.element.android.libraries.push.impl.store.InMemoryPushDataStore
import io.element.android.libraries.push.impl.store.PushDataStore
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class BatteryOptimizationPresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `present - initial state`() = runTest {
        val presenter = createPresenter(
            pushDataStore = InMemoryPushDataStore(
                initialShouldDisplayBatteryOptimizationBanner = false,
            ),
            batteryOptimization = FakeBatteryOptimization(
                isIgnoringBatteryOptimizationsResult = false,
            ),
        )
        val lifeCycleOwner = FakeLifecycleOwner()
        presenter.testWithLifecycleOwner(lifeCycleOwner) {
            val initialState = awaitItem()
            assertThat(initialState.shouldDisplayBanner).isFalse()
            lifeCycleOwner.givenState(Lifecycle.State.RESUMED)
        }
    }

    @Test
    fun `present - should display banner`() = runTest {
        val presenter = createPresenter(
            pushDataStore = InMemoryPushDataStore(
                initialShouldDisplayBatteryOptimizationBanner = true,
            ),
            batteryOptimization = FakeBatteryOptimization(
                isIgnoringBatteryOptimizationsResult = false,
            ),
        )
        presenter.testWithLifecycleOwner {
            val initialState = awaitItem()
            assertThat(initialState.shouldDisplayBanner).isFalse()
            assertThat(awaitItem().shouldDisplayBanner).isTrue()
        }
    }

    @Test
    fun `present - should display banner, but setting already performed`() = runTest {
        val presenter = createPresenter(
            pushDataStore = InMemoryPushDataStore(
                initialShouldDisplayBatteryOptimizationBanner = true,
            ),
            batteryOptimization = FakeBatteryOptimization(
                isIgnoringBatteryOptimizationsResult = true,
            ),
        )
        presenter.testWithLifecycleOwner {
            val initialState = awaitItem()
            assertThat(initialState.shouldDisplayBanner).isFalse()
            assertThat(awaitItem().shouldDisplayBanner).isFalse()
        }
    }

    @Test
    fun `present - should display banner, user dismisses`() = runTest {
        val onOptimizationBannerDismissedResult = lambdaRecorder<Unit> { }
        val presenter = createPresenter(
            pushDataStore = InMemoryPushDataStore(
                initialShouldDisplayBatteryOptimizationBanner = true,
            ),
            batteryOptimization = FakeBatteryOptimization(
                isIgnoringBatteryOptimizationsResult = false,
            ),
            mutableBatteryOptimizationStore = FakeMutableBatteryOptimizationStore(
                onOptimizationBannerDismissedResult = onOptimizationBannerDismissedResult,
            ),
        )
        presenter.testWithLifecycleOwner {
            val initialState = awaitItem()
            assertThat(initialState.shouldDisplayBanner).isFalse()
            val displayedItem = awaitItem()
            assertThat(displayedItem.shouldDisplayBanner).isTrue()
            displayedItem.eventSink(BatteryOptimizationEvent.Dismiss)
            onOptimizationBannerDismissedResult.assertions().isCalledOnce()
        }
    }

    @Test
    fun `present - should display banner, user continue, error case`() = runTest {
        val onOptimizationBannerDismissedResult = lambdaRecorder<Unit> { }
        // AGENT-PLATFORM: direct battery request only for UnifiedPush
        val requestDisablingBatteryOptimizationResult = lambdaRecorder<Boolean, Boolean> { _ -> false }
        val presenter = createPresenter(
            pushDataStore = InMemoryPushDataStore(
                initialShouldDisplayBatteryOptimizationBanner = true,
            ),
            batteryOptimization = FakeBatteryOptimization(
                isIgnoringBatteryOptimizationsResult = false,
                requestDisablingBatteryOptimizationResult = requestDisablingBatteryOptimizationResult
            ),
            mutableBatteryOptimizationStore = FakeMutableBatteryOptimizationStore(
                onOptimizationBannerDismissedResult = onOptimizationBannerDismissedResult,
            ),
        )
        presenter.testWithLifecycleOwner {
            val initialState = awaitItem()
            assertThat(initialState.shouldDisplayBanner).isFalse()
            val displayedItem = awaitItem()
            assertThat(displayedItem.shouldDisplayBanner).isTrue()
            displayedItem.eventSink(BatteryOptimizationEvent.RequestDisableOptimizations)
            requestDisablingBatteryOptimizationResult.assertions().isCalledOnce()
            onOptimizationBannerDismissedResult.assertions().isCalledOnce()
        }
    }

    @Test
    fun `present - should display banner, user continue, nominal case`() = runTest {
        // AGENT-PLATFORM: direct battery request only for UnifiedPush
        val requestDisablingBatteryOptimizationResult = lambdaRecorder<Boolean, Boolean> { _ -> true }
        val batteryOptimization = FakeBatteryOptimization(
            isIgnoringBatteryOptimizationsResult = false,
            requestDisablingBatteryOptimizationResult = requestDisablingBatteryOptimizationResult
        )
        val presenter = createPresenter(
            pushDataStore = InMemoryPushDataStore(
                initialShouldDisplayBatteryOptimizationBanner = true,
            ),
            batteryOptimization = batteryOptimization,
            mutableBatteryOptimizationStore = FakeMutableBatteryOptimizationStore(),
        )
        val lifeCycleOwner = FakeLifecycleOwner()
        presenter.testWithLifecycleOwner(lifeCycleOwner) {
            val initialState = awaitItem()
            assertThat(initialState.shouldDisplayBanner).isFalse()
            val displayedItem = awaitItem()
            assertThat(displayedItem.shouldDisplayBanner).isTrue()
            displayedItem.eventSink(BatteryOptimizationEvent.RequestDisableOptimizations)
            requestDisablingBatteryOptimizationResult.assertions().isCalledOnce()
            batteryOptimization.isIgnoringBatteryOptimizationsResult = true
            lifeCycleOwner.givenState(Lifecycle.State.RESUMED)
            assertThat(awaitItem().shouldDisplayBanner).isFalse()
            assertThat(awaitItem().shouldDisplayBanner).isFalse()
        }
    }

    // AGENT-PLATFORM: direct battery request only for UnifiedPush
    @Test
    fun `present - the direct request is asked only when DirectBatteryRequest allows it`() = runTest {
        for (allowed in listOf(false, true)) {
            val requestDisablingBatteryOptimizationResult = lambdaRecorder<Boolean, Boolean> { _ -> true }
            val presenter = createPresenter(
                pushDataStore = InMemoryPushDataStore(
                    initialShouldDisplayBatteryOptimizationBanner = true,
                ),
                batteryOptimization = FakeBatteryOptimization(
                    isIgnoringBatteryOptimizationsResult = false,
                    requestDisablingBatteryOptimizationResult = requestDisablingBatteryOptimizationResult,
                ),
                directBatteryRequest = FakeDirectBatteryRequest(allowed = allowed),
            )
            presenter.testWithLifecycleOwner {
                skipItems(1)
                awaitItem().eventSink(BatteryOptimizationEvent.RequestDisableOptimizations)
                requestDisablingBatteryOptimizationResult.assertions().isCalledOnce().with(value(allowed))
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    private fun createPresenter(
        pushDataStore: PushDataStore = InMemoryPushDataStore(),
        mutableBatteryOptimizationStore: MutableBatteryOptimizationStore = FakeMutableBatteryOptimizationStore(),
        batteryOptimization: BatteryOptimization = FakeBatteryOptimization(),
        // AGENT-PLATFORM: direct battery request only for UnifiedPush
        directBatteryRequest: DirectBatteryRequest = FakeDirectBatteryRequest(),
    ) = BatteryOptimizationPresenter(
        pushDataStore = pushDataStore,
        mutableBatteryOptimizationStore = mutableBatteryOptimizationStore,
        // AGENT-PLATFORM: direct battery request only for UnifiedPush
        batteryOptimization = batteryOptimization,
        directBatteryRequest = directBatteryRequest,
    )
}
