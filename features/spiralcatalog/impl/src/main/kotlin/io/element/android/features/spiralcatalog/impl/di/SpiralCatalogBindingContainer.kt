/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import io.element.android.features.spiralcatalog.impl.data.DataStoreSpiralCatalogTitles
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles

@BindingContainer
@ContributesTo(AppScope::class)
object SpiralCatalogBindingContainer {
    /** The kept catalogue titles, as a row reads them (I7 § 2.5): one store, its one memory. */
    @Provides
    fun providesTemplateTitles(titles: DataStoreSpiralCatalogTitles): SpiralTemplateTitles = titles.forRows
}
