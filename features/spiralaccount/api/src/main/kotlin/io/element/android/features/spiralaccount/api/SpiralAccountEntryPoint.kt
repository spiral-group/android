/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.api

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import io.element.android.libraries.architecture.FeatureEntryPoint

/** Spiral's own account pages (W10 §§ 8.2, 8.5, 8.9): Security with the two identity flows, Your data, Delete account;
 * and the account's phone number (Brief 0088). */
interface SpiralAccountEntryPoint : FeatureEntryPoint {
    enum class Page {
        Security,
        YourData,
        DeleteAccount,
        PhoneNumber,
    }

    fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        page: Page,
        callback: Callback,
    ): Node

    interface Callback : Plugin {
        /** Element's chat backup and recovery, from Security's Encryption row. */
        fun navigateToSecureBackup()

        /** Element's screen lock settings, from Security's Screen lock row. */
        fun navigateToScreenLock()

        /** The page's Back. */
        fun onDone()
    }
}
