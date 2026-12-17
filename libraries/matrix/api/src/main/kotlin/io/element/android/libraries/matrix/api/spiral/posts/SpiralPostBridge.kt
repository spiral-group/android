/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.posts

/**
 * A post's bridge as the SDK's posts crate decides it (P5, W9 § 3.2): how a request is read, every reply's text, the time, the artifact's
 * document and both policies. The same words on every phone; the app adds no rule of its own on top. Pure and fast; any thread.
 *
 * Text from a post reaches the SDK with every lone surrogate replaced by U+FFFD, as Swift's string marshalling does: this side does it
 * before each call, since the bindings would refuse the text.
 */
interface SpiralPostBridge {
    /**
     * What a post's request for [method] with [argsJson] (the JSON text its frame wrote) asks the host to do, from a post granted
     * [granted]; or the reply that refuses it ([SpiralBridgeRequest.Refused]): past 64 KiB, a method not granted (an unknown one too), a
     * write that is no operation, a private state past 8 KiB as the crate measures it.
     */
    fun request(method: String, argsJson: String, granted: Collection<SpiralAppCapability>): SpiralBridgeRequest

    /** `{"ok":true,"data":…}`, [dataJson] as given or `null`; data that is not JSON is answered `unavailable`. */
    fun ok(dataJson: String?): String

    /** `{"ok":false,"code":…,"message":…}`. */
    fun failure(code: SpiralBridgeCode, message: String): String

    /** The whole reply to `time.read`: now, never earlier than [floorMs], the newest `origin_server_ts` the post has seen. */
    fun time(wallMs: Long, floorMs: Long): String

    /**
     * The document of an artifact whose module is [source], served from [origin] inside the shell served from [shellOrigin], and its
     * policy. The host's guard scripts are not in it: they are added on top, at the document's start.
     */
    fun artifactDocument(source: ByteArray, isCompiled: Boolean, origin: String, shellOrigin: String): SpiralPostDocument

    /** The shell's policy, served from [shellOrigin]: an origin of another shape gets a policy that loads nothing. */
    fun shellPolicy(shellOrigin: String): String
}

/** What a post's request asks the host to do (the SDK's `SpiralBridgeRequest`). */
sealed interface SpiralBridgeRequest {
    data object AppContext : SpiralBridgeRequest

    data object Members : SpiralBridgeRequest

    data object SharedRead : SpiralBridgeRequest

    /** [opJson] for `prepareWrite`; [summaryJson] the `summary` object, if there is one. Both compact, keys sorted. */
    data class SharedWrite(val opJson: String, val summaryJson: String?) : SpiralBridgeRequest {
        // What a post wrote: kept out of logs
        override fun toString(): String = "SharedWrite(hasSummary=${summaryJson != null})"
    }

    data object PrivateRead : SpiralBridgeRequest

    /** The state to keep as measured; what is read back. */
    data class PrivateWrite(val stateJson: String) : SpiralBridgeRequest {
        override fun toString(): String = "PrivateWrite"
    }

    data object Time : SpiralBridgeRequest

    /** `ui.haptic`, within the host's own bucket; an unknown strength is light. */
    data class Haptic(val strength: SpiralHapticStrength) : SpiralBridgeRequest

    /** `ui.expand`, if a touch backs it. */
    data object Expand : SpiralBridgeRequest

    /** Refused: [replyJson] goes back as it is. */
    data class Refused(val replyJson: String) : SpiralBridgeRequest
}

/** How a post's haptic feels. */
enum class SpiralHapticStrength {
    Light,
    Medium,
    Heavy,
    Success,
    Warning,
}

/** Why a request failed, as the shell reads it. */
enum class SpiralBridgeCode {
    /** A write lost a race: read again and retry. */
    Conflict,

    /** The post or its mount is gone. */
    Gone,

    /** Well formed and refused. */
    Rejected,

    /** Not now: offline, torn down, not read yet. */
    Unavailable,

    /** The post holds as many actions as a reader keeps. */
    Full,
}

/**
 * @property html the artifact's document, served as `text/html` on its origin.
 * @property csp its `Content-Security-Policy`, for the document and every runtime file served on the artifact's origin.
 */
class SpiralPostDocument(val html: String, val csp: String) {
    override fun toString(): String = "SpiralPostDocument(${html.length} chars)"
}
