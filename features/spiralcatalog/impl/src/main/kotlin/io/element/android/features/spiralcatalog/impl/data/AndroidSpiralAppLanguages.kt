/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.annotations.ApplicationContext

/**
 * The app's languages as its resources resolve them, in the reader's order (the app's own choice, else the phone's), as language tags
 * (`uk-UA`): P4 reads each, skips any the catalogue hasn't, then adds English and Ukrainian itself. A language the app doesn't ship has no
 * catalogue text either, so the list is given whole.
 */
@ContributesBinding(AppScope::class)
class AndroidSpiralAppLanguages(
    @ApplicationContext private val context: Context,
) : SpiralAppLanguages {
    override fun current(): List<String> {
        val locales = context.resources.configuration.locales
        return (0 until locales.size()).map { locales[it].toLanguageTag() }
    }
}
