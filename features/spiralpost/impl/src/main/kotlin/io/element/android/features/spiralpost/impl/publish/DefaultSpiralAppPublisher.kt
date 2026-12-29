/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.publish

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralpost.api.SpiralAppPublishException
import io.element.android.features.spiralpost.api.SpiralAppPublisher
import io.element.android.features.spiralpost.api.SpiralPostRawSend
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.sendLogDescription
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPosts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContentException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContentRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * [SpiralAppPublisher] (W9 § 5, iOS `SpiralAppPublisher`): only what stays native. The SDK encrypts and uploads; its posts crate
 * ([artifacts]) packs a template and builds the content; the room's raw send (or the caller's) puts it out. Nothing is kept: a published post is read back
 * like anyone's, through the artifact store.
 *
 * The log names what failed, never the title, the module or the `EncryptedFile`, which holds the key.
 */
@ContributesBinding(SessionScope::class)
class DefaultSpiralAppPublisher(
    private val client: MatrixClient,
    private val artifacts: SpiralPostArtifacts,
    private val dispatchers: CoroutineDispatchers,
    private val posts: SpiralAppPosts,
) : SpiralAppPublisher {
    override suspend fun publish(packed: ByteArray, post: SpiralPostContent, room: BaseRoom, send: SpiralPostRawSend?): Result<EventId> {
        val fileJson = checkAndUpload(packed, post) { artifacts.postContentCheck(post).refusedAsPublish() }
            .getOrElse { return Result.failure(it) }
        // The file is known only now: a post at the very bound passes the check before the upload and is refused here
        val content = artifacts.postContent(post, fileJson).refusedAsPublish().getOrElse { return Result.failure(it) }
        // Once: a refusal for devices or an identity is the caller's `send` to resolve and repeat, with the upload done
        val sent = send?.send(content) ?: room.spiral.events.sendRaw(ROOM_MESSAGE, content)
        return sent.fold(
            onSuccess = { eventId ->
                Timber.i("Published an interactive post: $eventId")
                Result.success(eventId)
            },
            onFailure = {
                if (it is CancellationException) throw it
                Timber.w("An interactive post couldn't be sent: ${it.sendLogDescription}")
                Result.failure(SpiralAppPublishException.Send(it))
            },
        )
    }

    override suspend fun update(packed: ByteArray, post: SpiralPostContent, room: BaseRoom, eventId: EventId, send: SpiralPostRawSend?): Result<EventId> {
        val fileJson = checkAndUpload(packed, post) { room.spiral.events.postEditCheck(eventId, post).refusedAsUpdate() }
            .getOrElse { return Result.failure(it) }
        // The SDK reads the post and builds the edit as `timeline.edit` would; sent raw, a refusal reaches the person instead of a queued
        // edit left wedged
        val content = room.spiral.events.postEditContent(eventId, post, fileJson).refusedAsUpdate().getOrElse { return Result.failure(it) }
        val sent = send?.send(content) ?: room.spiral.events.sendRaw(ROOM_MESSAGE, content)
        return sent.fold(
            onSuccess = { editId ->
                Timber.i("Updated an interactive post: $eventId")
                Result.success(editId)
            },
            onFailure = {
                if (it is CancellationException) throw it
                Timber.w("An interactive post's update couldn't be sent: ${it.sendLogDescription}")
                Result.failure(SpiralAppPublishException.Send(it))
            },
        )
    }

    /** The SDK's refusal of a post's content, as the publish's own failure. The SDK decides; the app adds no size rule of its own. */
    private fun <T> Result<T>.refusedAsPublish(): Result<T> = mapFailure { failure ->
        when ((failure as? SpiralPostContentException)?.refusal) {
            SpiralPostContentRefusal.TooLarge -> SpiralAppPublishException.ContentTooLarge()
            SpiralPostContentRefusal.NotAPost -> SpiralAppPublishException.Content()
            null -> SpiralAppPublishException.SdkFailed(failure)
        }.also { Timber.w("The SDK built no content for an interactive post: ${it.javaClass.simpleName}") }
    }

    /** The SDK's refusal of an edit, as the update's own failure. */
    private fun <T> Result<T>.refusedAsUpdate(): Result<T> = mapFailure { failure ->
        if (failure is CancellationException) throw failure
        val refusal = (failure as? SpiralPostEditException)?.refusal
        if (refusal == null) {
            Timber.w("The SDK failed to build an interactive post's edit: ${failure.javaClass.simpleName}")
            SpiralAppPublishException.SdkFailed(failure)
        } else {
            Timber.w("The SDK built no edit of an interactive post: $refusal")
            SpiralAppPublishException.EditRefused(refusal)
        }
    }

    /**
     * [packed] checked as every reader opens it, and the post by [refusal], the SDK's answer on whether it could be sent at all; then
     * encrypted and uploaded: the upload's `EncryptedFile`, as JSON.
     */
    private suspend fun checkAndUpload(packed: ByteArray, post: SpiralPostContent, refusal: suspend () -> Result<Unit>): Result<String> {
        // Every reader refuses these (W9 § 2): published, they would be a post nobody can open
        if (!posts.artifactOpens(packed.size.toLong())) {
            Timber.w("An interactive post's artifact is past what any reader opens (${packed.size} bytes); nothing was uploaded")
            return Result.failure(SpiralAppPublishException.TooLarge(packed.size))
        }
        // The SDK's open, as every reader's: the post's digest, then a container that opens. A post nobody could open is never sent
        val opening = withContext(dispatchers.computation) { runCatchingExceptions { artifacts.open(packed, post.sha256) } }.getOrElse {
            Timber.w("The SDK failed to open an interactive post's artifact: ${it.javaClass.simpleName}; nothing was uploaded")
            return Result.failure(SpiralAppPublishException.SdkFailed(it))
        }
        when (opening) {
            is SpiralArtifactOpening.Opened -> Unit
            is SpiralArtifactOpening.TooLarge -> return Result.failure(SpiralAppPublishException.TooLarge(packed.size))
            is SpiralArtifactOpening.Refused -> {
                Timber.w("An interactive post's artifact doesn't open under its digest (${opening.reason}); nothing was uploaded")
                return Result.failure(SpiralAppPublishException.Unopenable())
            }
        }
        refusal().onFailure { return Result.failure(it) }
        val upload = client.spiral.uploadEncryptedMedia(packed).getOrElse {
            if (it is CancellationException) throw it
            Timber.w("An interactive post's artifact couldn't be uploaded: ${it.javaClass.simpleName}")
            return Result.failure(SpiralAppPublishException.Upload(it))
        }
        return Result.success(upload.fileJson)
    }

    override suspend fun publishTemplate(manifestJson: String, module: String, title: String, room: BaseRoom, send: SpiralPostRawSend?): Result<EventId> {
        val packed = withContext(dispatchers.computation) {
            runCatchingExceptions { artifacts.packTemplate(manifestJson, module, title).getOrThrow() }
        }.getOrElse {
            if (it is CancellationException) throw it
            val refusal = (it as? SpiralPackRefusedException)?.refusal ?: run {
                Timber.w("The SDK failed to pack a template: ${it.javaClass.simpleName}; nothing was uploaded")
                return Result.failure(SpiralAppPublishException.SdkFailed(it))
            }
            Timber.w("The SDK didn't pack a template: $refusal; nothing was uploaded")
            val failure = when (refusal) {
                is SpiralPackRefusal.TooLarge -> SpiralAppPublishException.TooLarge(refusal.byteCount.toInt())
                else -> SpiralAppPublishException.Content()
            }
            return Result.failure(failure)
        }
        return publish(packed.packed, packed.post, room, send)
    }
}

private const val ROOM_MESSAGE = "m.room.message"
