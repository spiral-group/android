/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.polls

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.messages.impl.spiral.drafts.SpiralRefusalPrompts
import io.element.android.features.messages.impl.spiral.drafts.SpiralRefusalSheet
import io.element.android.features.poll.api.spiral.SpiralPollListOverlays
import io.element.android.libraries.di.RoomScope

/**
 * [SpiralPollListOverlays]: the room's one sheet ([SpiralRefusalPrompts]) on the polls list, a screen of the room while it shows, as the
 * room's own screen's (`SpiralPostHosts.Overlays`) and its pinned list's are. The room's screen is not composed under Room info; were it,
 * only the screen in front takes a question ([SpiralRefusalSheet]), so a vote from the list never waits on a sheet nobody sees.
 */
@ContributesBinding(RoomScope::class)
class DefaultSpiralPollListOverlays(private val prompts: SpiralRefusalPrompts) : SpiralPollListOverlays {
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Composable
    override fun Show() {
        SpiralRefusalSheet(prompts)
        val activity = LocalActivity.current
        DisposableEffect(prompts) {
            prompts.screenCame()
            onDispose {
                val isRecreated = activity?.isChangingConfigurations == true
                // After this frame, as the room's screens do: a screen of the room taking this one's place has come by then
                mainHandler.post { prompts.screenWent(isRecreated) }
            }
        }
    }
}
