/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.timeline.item.event

import io.element.android.libraries.matrix.api.media.MediaSource

/**
 * A message only Spiral's SDK fork types. [body] is what a client that can't show it shows.
 */
sealed interface SpiralMessageType : MessageType {
    val body: String
}

/**
 * An interactive post, `com.spiral.app`. Everything is the sender's claim: nothing has been fetched.
 *
 * @property body the fallback text.
 * @property appId the app, `tpl-<id>` for one of the catalogue.
 * @property runtime the runtime version it was written for.
 * @property title the post's title.
 * @property aspect `w:h`.
 * @property stateChannel the channel its shared state is kept under.
 * @property sha256 of the plaintext artifact, lowercase hex.
 * @property source where the artifact is, encrypted or not.
 */
data class InteractivePostMessageType(
    override val body: String,
    val appId: String,
    val runtime: String,
    val title: String,
    val aspect: String,
    val stateChannel: String,
    val sha256: String,
    val source: MediaSource,
) : SpiralMessageType

/**
 * A post an agent made and nobody has published yet, `com.spiral.app.draft`.
 *
 * @property body the fallback text.
 * @property title the post's title.
 * @property aspect `w:h`.
 * @property code where the post's code is: in the event (drafts written before 1.0.5) or in an encrypted file (Rust decides which).
 * @property sha256 the digest the agent claims for the packed container, as written.
 * @property version 1 for the first draft of a thread.
 * @property generatedByAgentId the agent that made it, by its own word.
 * @property targetRoomId the room the post is for, unchecked: only a local agent's word counts, and a bad id must fail, not mean "here".
 */
data class InteractiveDraftMessageType(
    override val body: String,
    val title: String,
    val aspect: String,
    val code: InteractiveDraftCode,
    val sha256: String,
    val version: Long,
    val generatedByAgentId: String?,
    val targetRoomId: String?,
) : SpiralMessageType

/**
 * Where a draft's code is, as the SDK reads the event (`InteractiveDraftSource`, 1.0.5 large posts). Neither is logged: one holds the
 * agent's code, the other the file's key.
 */
sealed interface InteractiveDraftCode {
    /**
     * In the event itself, as agents wrote it before 1.0.5; the threads made then keep such drafts.
     *
     * @property manifestJson the manifest's exact text, packed as given so the digest is the agent's.
     * @property source the code.
     */
    data class Inline(val manifestJson: String, val source: String) : InteractiveDraftCode {
        override fun toString(): String = "Inline"
    }

    /**
     * In an encrypted file the agent uploaded: the packed container, its manifest inside. Read only through the SDK's bounded fetch
     * (`SpiralClient.fetchPostArtifact`), which also refuses a file on another server.
     *
     * @property source the file, as the SDK reads an encrypted media.
     */
    data class File(val source: MediaSource) : InteractiveDraftCode {
        override fun toString(): String = "File"
    }
}
