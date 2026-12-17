/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.mediaviewer.impl.viewer.spiral

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** A control that needs the downloaded file: drawn at 40 % and disabled in its place until then. */
enum class ControlState { Enabled, Waiting }

/** What ⋯ offers, in this order. */
enum class MoreAction { ViewInChat, Save, Delete }

/**
 * Which of the viewer's controls exist for the page on screen, and which are enabled (W10 § 6.1).
 *
 * @param share Share, always there; waiting until the file is downloaded.
 * @param reply Reply, only where a composer stands behind the viewer and a message may be sent.
 * @param forward Forward, for a message that has an event id.
 * @param info Info, everywhere but on an avatar.
 * @param more what ⋯ offers; empty leaves its place empty.
 * @param canSave whether Save in ⋯ is enabled (it waits for the download).
 */
data class MediaViewerControls(
    val share: ControlState,
    val reply: Boolean,
    val forward: Boolean,
    val info: Boolean,
    val more: ImmutableList<MoreAction>,
    val canSave: Boolean,
) {
    companion object {
        /** A loading or failed page: nothing to act on. */
        val NONE = MediaViewerControls(
            share = ControlState.Waiting,
            reply = false,
            forward = false,
            info = false,
            more = persistentListOf(),
            canSave = false,
        )

        /**
         * @param isAvatar the viewer shows an avatar: close, share and save only.
         * @param hasEventId the message has been sent (a local echo has no id yet).
         * @param isDownloaded the file is on the device.
         * @param canReply a composer stands behind the viewer and the person may send there.
         * @param senderIsMe whether the person sent it; null when the sender isn't known.
         * @param canRedactOwn the person may remove their own messages in the room.
         * @param canRedactOther the person may remove other people's.
         */
        @Suppress("LongParameterList")
        fun of(
            isAvatar: Boolean,
            hasEventId: Boolean,
            isDownloaded: Boolean,
            canReply: Boolean,
            senderIsMe: Boolean?,
            canRedactOwn: Boolean,
            canRedactOther: Boolean,
        ): MediaViewerControls {
            val share = if (isDownloaded) ControlState.Enabled else ControlState.Waiting
            if (isAvatar) {
                return MediaViewerControls(
                    share = share,
                    reply = false,
                    forward = false,
                    info = false,
                    more = persistentListOf(MoreAction.Save),
                    canSave = isDownloaded,
                )
            }
            val canDelete = hasEventId && when (senderIsMe) {
                null -> false
                true -> canRedactOwn
                false -> canRedactOther
            }
            val more = buildList {
                if (hasEventId) add(MoreAction.ViewInChat)
                add(MoreAction.Save)
                if (canDelete) add(MoreAction.Delete)
            }
            return MediaViewerControls(
                share = share,
                reply = canReply && hasEventId,
                forward = hasEventId,
                info = true,
                more = more.toImmutableList(),
                canSave = isDownloaded,
            )
        }
    }
}
