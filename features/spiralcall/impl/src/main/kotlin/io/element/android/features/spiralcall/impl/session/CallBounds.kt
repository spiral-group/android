/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How long each of a call's steps may take (W7 § 3's table, iOS `NativeCallSession`), in one place so tests pass less. */
data class CallBounds(
    /**
     * The MatrixRTC join's outer ceiling, agreed with iOS: above Rust's own bounds (a failed join answers within 33 s, a good one within
     * 35 s), so it ends only a join the SDK never answers.
     */
    val join: Duration = 40.seconds,
    /** Reading the memberships, reading the ring's event id: each. */
    val read: Duration = 15.seconds,
    val credentials: Duration = 10.seconds,
    val connect: Duration = 15.seconds,
    /** Publishing the microphone, the camera, the intent or a hold message: each. */
    val publish: Duration = 10.seconds,
    val ring: Duration = 30.seconds,
    val reconnecting: Duration = 30.seconds,
    /** An answer, or any joined 1:1: how long media may be up with nobody there. */
    val peerWait: Duration = 10.seconds,
    /** Silencing our microphone and camera at hang-up: each. */
    val silence: Duration = 1.seconds,
    val leave: Duration = 4.seconds,
    val disconnect: Duration = 2.seconds,
    val subscriptionRetryFirst: Duration = 1.seconds,
    val subscriptionRetryMax: Duration = 8.seconds,
    /** A language republish that failed goes again after this, unless a change of the memberships sent it first. */
    val languageRetry: Duration = 5.seconds,
)
