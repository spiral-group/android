/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import io.element.android.features.spiralpost.api.SpiralPostInstance
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeCode
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostBridge
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralWriteRefusedException
import timber.log.Timber

/**
 * What a post's session and a draft's preview session answer alike (W9 § 3.2, I6 § 2.9): the feel and the whole screen, which are the
 * host's and not the post's, and the words for a write the fold refused. Whether a touch backs them is the crate's
 * ([SpiralPostInstance.activation]).
 */
internal object SpiralPostUiAnswers {
    /** `ui.haptic`: feel, not data, so over the bucket it still answers ok. */
    fun haptic(strength: SpiralHapticStrength, instance: SpiralPostInstance, bridge: SpiralPostBridge): String {
        if (instance.activation.allowsHaptic()) instance.playHaptic(strength)
        return bridge.ok(null)
    }

    /** `ui.expand`: only after a tap on the post. */
    fun expand(instance: SpiralPostInstance, bridge: SpiralPostBridge): String = if (instance.activation.consumeForExpand()) {
        instance.requestExpand()
        bridge.ok(null)
    } else {
        // iOS's words; the window itself is the crate's
        bridge.failure(SpiralBridgeCode.Rejected, "needs a tap on the post in the last 5 s")
    }

    /** The code and message for a write the fold, or the action's builder, refused. */
    fun refusal(cause: Throwable): Pair<SpiralBridgeCode, String> = when {
        // The one refusal a post tells its reader about (W9 § 3.3b): the post holds as many actions as a reader keeps, or was cut
        cause is SpiralWriteRefusedException && cause.refusal == SpiralWriteRefusal.TooManyActions -> SpiralBridgeCode.Full to "this post is full"
        cause is SpiralWriteRefusedException -> SpiralBridgeCode.Rejected to cause.refusal.name
        else -> {
            Timber.w("A post's fold failed on a write: ${cause.javaClass.simpleName}")
            SpiralBridgeCode.Unavailable to "this post's state could not be read"
        }
    }
}
