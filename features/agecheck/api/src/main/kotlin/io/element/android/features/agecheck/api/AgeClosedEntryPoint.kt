/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.api

import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import io.element.android.libraries.architecture.FeatureEntryPoint
import io.element.android.libraries.matrix.api.core.SessionId

/** The screen of a closed app: why, how to fix it, «Check again», and what each account on the phone can still do. */
interface AgeClosedEntryPoint : FeatureEntryPoint {
    fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        callback: Callback,
    ): Node

    interface Callback : Plugin {
        /** A page of an account's, which needs its session. */
        fun navigateToAccount(sessionId: SessionId, page: AccountPage)

        /** No account on the phone: in to export or delete, and no further. */
        fun navigateToSignIn()

        /** Not in a store build. */
        fun navigateToDeveloperSettings()
    }

    enum class AccountPage { ExportData, SignOut, DeleteAccount }
}
