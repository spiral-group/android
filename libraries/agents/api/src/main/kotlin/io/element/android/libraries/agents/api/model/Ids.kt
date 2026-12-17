/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import java.io.Serializable

// The platform's ids are UUIDs in either case; as the sync names them they are lower-case.

@JvmInline
value class AgentId private constructor(val value: String) : Serializable {
    override fun toString(): String = value

    companion object {
        fun of(value: String) = AgentId(value.lowercase())
    }
}

@JvmInline
value class ApprovalId private constructor(val value: String) : Serializable {
    override fun toString(): String = value

    companion object {
        fun of(value: String) = ApprovalId(value.lowercase())
    }
}

@JvmInline
value class VerificationId private constructor(val value: String) : Serializable {
    override fun toString(): String = value

    companion object {
        fun of(value: String) = VerificationId(value.lowercase())
    }
}

/** `null` when it isn't one: the app's own types refuse it, and stop a debug build. */
fun String.toUserIdOrNull(): UserId? = takeIf { MatrixPatterns.isUserId(it) }?.let(::UserId)

/** As [toUserIdOrNull]. */
fun String.toRoomIdOrNull(): RoomId? = takeIf { MatrixPatterns.isRoomId(it) }?.let(::RoomId)
