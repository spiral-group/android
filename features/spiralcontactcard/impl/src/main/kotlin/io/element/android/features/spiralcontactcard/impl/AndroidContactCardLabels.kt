/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.spiral.strings.SpiralStrings

/** The call rows say what iOS's incoming call says; the message row is Android's own. */
@ContributesBinding(AppScope::class)
class AndroidContactCardLabels(@ApplicationContext private val context: Context) : ContactCardLabels {
    override fun current() = CardLabels(
        call = context.getString(SpiralStrings.screen_native_call_incoming_voice),
        video = context.getString(SpiralStrings.screen_native_call_incoming_video),
        message = context.getString(SpiralStrings.screen_contact_card_message),
    )
}
