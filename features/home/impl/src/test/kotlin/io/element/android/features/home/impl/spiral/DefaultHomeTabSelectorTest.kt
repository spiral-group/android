/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.api.HomeRootRequest
import io.element.android.features.hometabs.api.HomeTab
import io.element.android.features.hometabs.test.FakeHomeTabContribution
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultHomeTabSelectorTest {
    @Test
    fun `starts on Chats`() {
        assertThat(createSelector().selected.value).isEqualTo(HomeTab.Chats)
    }

    @Test
    fun `selects the tabs that the build has`() {
        val selector = createSelector(HomeTab.Settings)
        selector.select(HomeTab.Settings)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
        selector.select(HomeTab.Chats)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
    }

    @Test
    fun `ignores a tab that the build does not have`() {
        val selector = createSelector(HomeTab.Settings)
        selector.select(HomeTab.Settings)
        selector.select(HomeTab.Feed)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
        selector.onTabClick(HomeTab.Agents)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
    }

    @Test
    fun `ignores a tab that isn't available, also one kept from before`() {
        val selector = DefaultHomeTabSelector(contributions = lazyOf(setOf(FakeHomeTabContribution(HomeTab.Calls, isAvailable = false))))
        selector.select(HomeTab.Calls)
        selector.onTabClick(HomeTab.Calls)
        selector.showRoot(HomeTab.Calls)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
    }

    @Test
    fun `a tap on another tab selects it, a tap on the same one reselects it`() = runTest {
        val selector = createSelector(HomeTab.Settings)
        selector.reselected.test {
            selector.onTabClick(HomeTab.Settings)
            assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
            expectNoEvents()
            selector.onTabClick(HomeTab.Settings)
            assertThat(awaitItem()).isEqualTo(HomeTab.Settings)
            assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
        }
    }

    @Test
    fun `a route from outside selects, and its request waits for Home, the latest one counts, and it counts once`() = runTest {
        val selector = createSelector(HomeTab.Settings)
        selector.showRoot(HomeTab.Chats, isSearchOpen = true)
        selector.showRoot(HomeTab.Settings)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
        selector.showRoot(HomeTab.Chats, isSearchOpen = true)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Chats)
        selector.rootRequests.test {
            assertThat(awaitItem()).isEqualTo(HomeRootRequest(isSearchOpen = true))
            expectNoEvents()
        }
        selector.rootRequests.test { expectNoEvents() }
    }

    @Test
    fun `a tab can ask for the selector while the set is made`() {
        var isSetMade = false
        val selector = DefaultHomeTabSelector(
            contributions = lazy {
                isSetMade = true
                setOf(FakeHomeTabContribution(HomeTab.Settings))
            },
        )
        assertThat(isSetMade).isFalse()
        selector.select(HomeTab.Settings)
        assertThat(selector.selected.value).isEqualTo(HomeTab.Settings)
    }

    private fun createSelector(vararg tabs: HomeTab) = DefaultHomeTabSelector(
        contributions = lazyOf(tabs.map { FakeHomeTabContribution(it) }.toSet()),
    )
}
