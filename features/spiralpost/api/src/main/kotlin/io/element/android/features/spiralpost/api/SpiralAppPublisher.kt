/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditRefusal

/**
 * Puts a post into a room (W9 § 5, iOS `SpiralAppPublisher`), from whatever it came from: a draft an agent wrote, or a catalogue template.
 *
 * The packed bytes are encrypted with a fresh attachment key and uploaded; the post carries the `EncryptedFile`, also in a room without
 * encryption, so it can be forwarded anywhere: a reader decrypts with the key in the event, not the room's. It goes out raw, for its
 * event id, which a timeline send doesn't give.
 */
interface SpiralAppPublisher {
    /**
     * Publishes [packed] into [room]; the new event's id. [packed] is checked first: it may be no larger than every reader opens (the
     * SDK's `spiralPostArtifactOpens`), and it must open under [post]'s `sha256` (the SDK's open). Fails with a [SpiralAppPublishException],
     * a failure of the SDK itself included, and never throws one; a cancellation
     * stays one. [send] puts the content out instead of the room's raw send, when the caller wants a say (the resolve sheet on an
     * encryption refusal, W9 § 3.3); the upload is done by then and is never repeated.
     */
    suspend fun publish(packed: ByteArray, post: SpiralPostContent, room: BaseRoom, send: SpiralPostRawSend? = null): Result<EventId>

    /**
     * Packs a template's [manifestJson] as given, never re-serialised, and its [module] under the manifest's `entry`, and publishes them
     * as [title]: the digest is this phone's own, as no agent claims one. `app_id`, `runtime` and `aspect` are the manifest's. Fails as
     * [publish] does: with a [SpiralAppPublishException], never thrown; a cancellation stays one.
     */
    suspend fun publishTemplate(manifestJson: String, module: String, title: String, room: BaseRoom, send: SpiralPostRawSend? = null): Result<EventId>

    /**
     * Replaces the person's post [eventId] in [room] with [packed] (I6 § 2.7, «Update the post»): checked and uploaded as [publish] does,
     * then the edit (`m.replace`) the SDK builds after reading the post ([SpiralAppPublishException.EditRefused] when it won't), sent raw
     * through [send] as [publish] sends, so an encryption refusal reaches the person and success means the server has it. The event keeps
     * every vote and move made on it. The edit's id on success; fails as [publish] does.
     */
    suspend fun update(packed: ByteArray, post: SpiralPostContent, room: BaseRoom, eventId: EventId, send: SpiralPostRawSend? = null): Result<EventId>
}

/**
 * Sends a post's `m.room.message` content, given as JSON: the new event's id, or a
 * [io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException].
 */
fun interface SpiralPostRawSend {
    suspend fun send(contentJson: String): Result<EventId>
}

/** Why a post wasn't published. */
sealed class SpiralAppPublishException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The bytes couldn't be encrypted or uploaded. Nothing was sent. */
    class Upload(cause: Throwable) : SpiralAppPublishException("The post's artifact couldn't be uploaded", cause)

    /** Past what every reader opens (the SDK's `spiralPostArtifactOpens`): no reader would open it. Nothing was uploaded. */
    class TooLarge(val byteCount: Int) : SpiralAppPublishException("The post's artifact is larger than any reader opens")

    /**
     * The packed post doesn't open under its `sha256` (the SDK's open refused it: another digest, a malformed container or manifest):
     * every reader would refuse it. Nothing was uploaded.
     */
    class Unopenable : SpiralAppPublishException("The packed post doesn't open under its digest")

    /** The SDK itself failed while the post was checked or packed: no answer about the post. Nothing was uploaded. */
    class SdkFailed(cause: Throwable) : SpiralAppPublishException("The SDK failed to prepare the post", cause)

    /**
     * The SDK didn't pack a template. Nothing was sent.
     */
    class Content : SpiralAppPublishException("The post's content couldn't be built")

    /** The SDK built no content for a first publish (it decides the size: the encrypted send budget, Rust's rule). Nothing was sent. */
    class ContentTooLarge : SpiralAppPublishException("The post's content is past what can be sent")

    /** The SDK built no edit of the post: [refusal] says why (gone, someone else's, too large, not read now). Nothing was sent. */
    class EditRefused(val refusal: SpiralPostEditRefusal) : SpiralAppPublishException("The post's edit was refused: $refusal")

    /** The send failed or was refused; [cause] says why (a refusal for devices or an identity the user didn't resolve, among others). */
    class Send(cause: Throwable) : SpiralAppPublishException("The post couldn't be sent", cause)
}
