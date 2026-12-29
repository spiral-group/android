/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.profile

import org.matrix.rustcomponents.sdk.UserProfile
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Which of the own-profile subscription's values are the account's profile (1.0.5, Q11, as iOS `ClientProxy`, `e12be8b18e`).
 *
 * The SDK first sends the profile its store holds, and an empty one when it holds none yet (before the first sync,
 * `matrix-sdk/src/client/mod.rs` `subscribe_to_own_profile`). Saving that would wipe the name the session store kept, and a
 * notification's prefix would show the ID. So the first value counts only with a name, an avatar, a status or a call in it (iOS
 * checks the first three; a call alone is the person's own «in a call»); every later value is a sync's and counts, so a name the
 * person removes is cleared.
 */
class SpiralOwnProfileGate {
    private val hasReceivedStoredProfile = AtomicBoolean(false)

    fun isLoaded(profile: UserProfile): Boolean {
        val isFirst = !hasReceivedStoredProfile.getAndSet(true)
        return !isFirst || profile.displayName != null || profile.avatarUrl != null || profile.status != null || profile.call != null
    }
}
