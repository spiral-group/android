/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import io.element.android.libraries.matrix.api.core.EventId

/**
 * Hands a waiting request this screen [accepts] to [onReply], once, while the screen is drawn: a screen drawn again later
 * still takes a request made while it wasn't.
 */
@Composable
fun MediaReplyRequestsEffect(
    requests: MediaReplyRequests,
    accepts: (MediaReplyRequest) -> Boolean,
    onReply: (EventId) -> Unit,
) {
    val request by requests.requests.collectAsState()
    val currentOnReply by rememberUpdatedState(onReply)
    val currentAccepts by rememberUpdatedState(accepts)
    LaunchedEffect(request) {
        val waiting = request ?: return@LaunchedEffect
        if (currentAccepts(waiting) && requests.take(waiting)) currentOnReply(waiting.eventId)
    }
}
