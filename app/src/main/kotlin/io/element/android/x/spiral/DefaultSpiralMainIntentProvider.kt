/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.deeplink.api.SpiralDeepLinkCreator
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiralpush.api.SpiralMainIntentProvider
import io.element.android.libraries.spiralpush.api.SpiralTarget
import io.element.android.x.MainActivity

/** A direct notification's tap, on the main activity: as upstream's `DefaultIntentProvider` opens a room (A13 § 8). */
@ContributesBinding(AppScope::class)
class DefaultSpiralMainIntentProvider(
    @ApplicationContext private val context: Context,
    private val deepLinkCreator: SpiralDeepLinkCreator,
) : SpiralMainIntentProvider {
    override fun intent(sessionId: SessionId, target: SpiralTarget?): Intent = Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        data = deepLinkCreator.create(sessionId, target).toUri()
    }
}
