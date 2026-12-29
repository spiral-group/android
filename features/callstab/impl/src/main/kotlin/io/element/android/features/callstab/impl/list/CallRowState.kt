/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import androidx.compose.runtime.Immutable
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTap
import kotlinx.collections.immutable.ImmutableList

/** One of Rust's rows, with the picture the app has for it. */
@Immutable
data class CallRowState(
    /** Rust's for the row, the same when a new call joins it. */
    val id: EventId,
    /** The calls of the row as it is drawn, newest first: what deleting it deletes. */
    val callIds: ImmutableList<EventId>,
    val roomId: RoomId,
    /** What the row says, its newest call. */
    val call: SpiralCall,
    /** Rust's: the direct chat's other side, by their ID when nothing better is known, or the group; null for one without a name. */
    val name: String?,
    val avatar: AvatarData,
    val avatarType: AvatarType,
    /** When it rang, short: the time today, the weekday this week, else the date in figures. */
    val time: String,
    /** The same for a screen reader, in the chat list's words. */
    val spokenTime: String,
    /** What a tap does, by Rust's word. */
    val tap: SpiralCallTap,
    val canDelete: Boolean,
) {
    /** The call the row shows, and whose tile its chat opens at. */
    val newestCallId: EventId get() = callIds.first()

    /** The call goes on. */
    val isRunning: Boolean get() = call.outcome is SpiralCall.Outcome.Running

    /** It says who called whom. */
    override fun toString(): String = "CallRowState(${callIds.size})"
}
