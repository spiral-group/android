/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.banner

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.roomtools.api.RoomToolsBannerRenderer
import io.element.android.features.roomtools.api.RoomToolsBannerState
import io.element.android.libraries.di.RoomScope

@ContributesBinding(RoomScope::class)
class DefaultRoomToolsBannerRenderer(private val presenter: RoomToolsBannerPresenter) : RoomToolsBannerRenderer {
    @Composable
    override fun present(): RoomToolsBannerState = presenter.present()

    @Composable
    override fun Banner(state: RoomToolsBannerState, onManage: () -> Unit, modifier: Modifier) = RoomToolsBannerView(state, onManage, modifier)

    @Composable
    override fun Chip(state: RoomToolsBannerState, onManage: () -> Unit, modifier: Modifier) = RoomToolsChipView(state, onManage, modifier)
}
