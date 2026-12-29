/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.timeline.item.event

import io.element.android.libraries.core.data.tryOrNull
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftCode
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InteractivePostMessageType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.matrix.rustcomponents.sdk.InteractiveDraftContent
import org.matrix.rustcomponents.sdk.InteractiveDraftSource
import org.matrix.rustcomponents.sdk.InteractivePostContent
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.TimelineItemContent

internal fun InteractivePostContent.map() = InteractivePostMessageType(
    body = body,
    appId = appId,
    runtime = runtime,
    title = title,
    aspect = aspect,
    stateChannel = stateChannel,
    sha256 = sha256,
    source = artifactSource(),
)

/**
 * The SDK reads an `EncryptedFile` only under `file`: bare, it passes for a plain source, and the ciphertext is what loads.
 * As in the event, `file` wins over `url`.
 */
private fun InteractivePostContent.artifactSource(): MediaSource {
    val file = fileJson ?: return MediaSource(url = url.orEmpty())
    return encryptedFileSource(file)
}

/** An `EncryptedFile` as JSON text, as the SDK reads it for a fetch: under `file`, its `url` beside it. */
private fun encryptedFileSource(file: String): MediaSource {
    val fileUrl = tryOrNull { Json.parseToJsonElement(file).jsonObject["url"]?.jsonPrimitive?.contentOrNull }
    return MediaSource(url = fileUrl.orEmpty(), json = """{"file":$file}""")
}

/**
 * A post or a draft is never edited as text, also while it shows as text. The SDK doesn't offer it today either.
 */
internal fun TimelineItemContent.isSpiralMessage(): Boolean {
    val message = (this as? TimelineItemContent.MsgLike)?.content?.kind as? MsgLikeKind.Message
    return when (message?.content?.msgType) {
        is MessageType.InteractivePost, is MessageType.InteractiveDraft -> true
        else -> false
    }
}

internal fun InteractiveDraftContent.map() = InteractiveDraftMessageType(
    body = body,
    title = title,
    aspect = aspect,
    code = when (val source = source) {
        is InteractiveDraftSource.Inline -> InteractiveDraftCode.Inline(manifestJson = source.manifestJson, source = source.source)
        is InteractiveDraftSource.File -> InteractiveDraftCode.File(encryptedFileSource(source.fileJson))
    },
    sha256 = when (val source = source) {
        is InteractiveDraftSource.Inline -> source.sha256
        is InteractiveDraftSource.File -> source.sha256
    },
    version = version.toLong(),
    generatedByAgentId = generatedByAgentId,
    targetRoomId = targetRoomId,
)
