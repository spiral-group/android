/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.test

import io.element.android.libraries.feed.api.FeedAnswerStore
import kotlinx.coroutines.flow.MutableStateFlow

/** The answer in memory; [kept] lists what was written. */
class FakeFeedAnswerStore(var answer: Boolean? = null, isLoaded: Boolean = true) : FeedAnswerStore {
    val kept = mutableListOf<Boolean>()

    override val isLoaded = MutableStateFlow(isLoaded)

    override fun isOn(): Boolean? = if (isLoaded.value) answer else null

    override fun keep(isOn: Boolean) {
        kept += isOn
        answer = isOn
    }
}
