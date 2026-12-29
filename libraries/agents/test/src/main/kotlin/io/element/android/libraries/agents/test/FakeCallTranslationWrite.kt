/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.CallTranslationArm
import io.element.android.libraries.agents.api.tools.CallTranslationStep
import io.element.android.libraries.agents.api.tools.CallTranslationWrite

/** A store that goes through [steps], whatever it is answered, and keeps the answers; past the last one it failed. */
class FakeCallTranslationWrite(steps: List<CallTranslationStep>) : CallTranslationWrite {
    private val left = ArrayDeque(steps)

    /** Each room read ([RoomToolsRead] or null, and the phone's language), arm and turn-off, in order. */
    val answers = mutableListOf<Any?>()
    var isClosed = false
        private set

    private fun next(): CallTranslationStep {
        check(!isClosed) { "a step was asked for after the close" }
        return left.removeFirstOrNull() ?: CallTranslationStep.Failed(remembersNotNow = false)
    }

    override fun start() = next()

    override fun roomRead(room: RoomToolsRead?, listenLanguage: String?): CallTranslationStep {
        answers += room to listenLanguage
        return next()
    }

    override fun armed(arm: CallTranslationArm): CallTranslationStep {
        answers += arm
        return next()
    }

    override fun disabled(status: Int, body: String): CallTranslationStep {
        answers += status to body
        return next()
    }

    override fun close() {
        isClosed = true
    }
}
