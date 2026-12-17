/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.http

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Request
import okhttp3.Response
import java.net.HttpURLConnection

/** How far a call got. One per call, carried as the request's tag. */
internal class SendTracker {
    /** Whether the request may have reached the server without an answer that settles it. */
    @Volatile
    var mayHaveBeenSent: Boolean = false
        private set

    /** Whether the last attempt was answered. */
    @Volatile
    var isAnswered: Boolean = false
        private set

    /** Keeps the [SendTracker] of each call. A `401` settles the attempt it answers: the server refused to do anything. */
    object Listener : EventListener() {
        override fun requestHeadersStart(call: Call) {
            val tracker = call.request().sendTracker ?: return
            tracker.mayHaveBeenSent = true
            tracker.isAnswered = false
        }

        override fun responseHeadersEnd(call: Call, response: Response) {
            val tracker = call.request().sendTracker ?: return
            tracker.isAnswered = true
            if (response.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                tracker.mayHaveBeenSent = false
            }
        }
    }
}

internal val Request.sendTracker: SendTracker? get() = tag(SendTracker::class.java)
