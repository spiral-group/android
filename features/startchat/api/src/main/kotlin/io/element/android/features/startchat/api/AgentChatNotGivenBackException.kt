/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.startchat.api

import androidx.annotation.StringRes

/**
 * The platform didn't give the person their own agent's chat back; [messageResId] says why, in the words iOS shows, and [canRetry] is
 * false where a retry now can't help (iOS offers none there).
 */
class AgentChatNotGivenBackException(
    @StringRes val messageResId: Int,
    val canRetry: Boolean,
) : IllegalStateException("The agent's chat wasn't given back")
