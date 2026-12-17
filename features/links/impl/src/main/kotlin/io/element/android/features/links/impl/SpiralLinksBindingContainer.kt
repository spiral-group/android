/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.links.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.libraries.spirallinks.SpiralLinks

/** The links of this build's own server, for the whole app: one server per build. */
@BindingContainer
@ContributesTo(AppScope::class)
object SpiralLinksBindingContainer {
    @Provides
    fun providesSpiralLinks(): SpiralLinks = SpiralLinks(
        host = SpiralEnvironment.SERVER_NAME,
        // The App Store's Clip is prod's: a staging invitation it opened would be no invitation (iOS `sharesAppClipLink`)
        appClipBundleId = APP_CLIP_BUNDLE_ID.takeIf { SpiralEnvironment.server == SpiralEnvironment.Server.PROD },
    )

    /** The iPhone app's App Clip (iOS `app.yml`, `APP_CLIP_BUNDLE_IDENTIFIER`). */
    private const val APP_CLIP_BUNDLE_ID = "com.veruslogistics.messenger.Clip"
}
