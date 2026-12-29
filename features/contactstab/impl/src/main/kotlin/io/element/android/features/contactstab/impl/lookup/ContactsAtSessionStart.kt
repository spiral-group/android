/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.lookup

import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.binding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import io.element.android.libraries.spiralcontacts.api.OwnPhoneNumber
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * With the session's screens: the matches follow the phone book, and go with a contacts permission that was taken away. The account's number is
 * read each time, as it may have been added, changed or removed on another device: its row is in Settings before the person first looks
 * there, and without a number nobody stays «Already on Spiral».
 */
@ContributesIntoSet(SessionScope::class, binding = binding<SpiralSessionTask>())
class ContactsAtSessionStart(
    private val lookup: ContactsLookup,
    private val ownNumber: OwnPhoneNumber,
) : SpiralSessionTask {
    override suspend fun run() = coroutineScope {
        launch {
            runCatchingExceptions { ownNumber.refresh() }
                .onFailure { Timber.w("The account's own number could not be read: ${it.javaClass.simpleName}") }
        }
        lookup.followBook()
    }
}
