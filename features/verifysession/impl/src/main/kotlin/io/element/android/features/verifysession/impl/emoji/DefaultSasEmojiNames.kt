/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.verifysession.impl.emoji

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.verifysession.api.SasEmojiNames

@ContributesBinding(AppScope::class)
class DefaultSasEmojiNames : SasEmojiNames {
    override fun nameOf(index: Int): Int = index.toEmojiResource().nameRes
}
