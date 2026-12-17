/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.userprofile.shared

import android.content.Context
import io.element.android.libraries.androidutils.R
import io.element.android.libraries.androidutils.system.startSharePlainTextIntent
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.spirallinks.SpiralLinks // AGENT-PLATFORM
import io.element.android.libraries.ui.strings.CommonStrings

class UserProfileNodeHelper(
    private val userId: UserId,
) {
    interface Callback : NodeInputs {
        fun navigateToAvatarPreview(username: String, avatarUrl: String)
        fun navigateToRoom(roomId: RoomId)
        fun startCall(dmRoomId: RoomId, callIntent: CallIntent)
        fun startVerifyUserFlow(userId: UserId)
    }

    // AGENT-PLATFORM: the person's Spiral link, never matrix.to, which stays the wire format of mentions (W2, § 8). Null for another
    // server's person or an ID no link can carry: then the profile has no Share.
    fun shareLink(spiralLinks: SpiralLinks): String? = spiralLinks.userRoute(userId.value)?.let(spiralLinks::webUrl)

    fun onShareUser(
        context: Context,
        link: String, // AGENT-PLATFORM: shareLink's
    ) {
        context.startSharePlainTextIntent(
            activityResultLauncher = null,
            chooserTitle = context.getString(CommonStrings.action_share),
            text = link,
            noActivityFoundMessage = context.getString(R.string.error_no_compatible_app_found)
        )
    }
}
