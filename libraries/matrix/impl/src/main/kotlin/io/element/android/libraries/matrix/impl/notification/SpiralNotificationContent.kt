/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.notification

import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.spiral.posts.SPIRAL_ACTION_EVENT_TYPE
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A pushed event read from its raw JSON before upstream's mapping (A13 § 9.3, W1 § 3.1), for what the SDK doesn't type:
 * - `com.spiral.app.action` from an MXID → for the resolver, which asks the SDK's fold whether it pushes (W9 § 4.9: only an action of the
 *   post it names whose mentions name the receiver), with its line in the app's language;
 * - any other `com.spiral.*` event type → nothing;
 * - another custom type (neither `m.*` nor `org.matrix.*`), which upstream's mapping can't read and would make a «new message» of → nothing.
 * Everything else, Spiral's messages included (the SDK types posts and drafts), is upstream's: `null`.
 */
internal object SpiralNotificationContent {
    private const val SPIRAL_PREFIX = "com.spiral."
    private val upstreamPrefixes = listOf("m.", "org.matrix.")

    /**
     * @param rawEvent the decrypted event's JSON, as the SDK gives it.
     */
    fun of(rawEvent: String): NotificationContent? {
        val event = runCatchingExceptions { Json.parseToJsonElement(rawEvent) }.getOrNull() as? JsonObject ?: return null
        val type = event.string("type") ?: return null
        return when {
            type == SPIRAL_ACTION_EVENT_TYPE -> action(event, rawEvent) ?: NotificationContent.Dropped
            type.startsWith(SPIRAL_PREFIX) -> NotificationContent.Dropped
            upstreamPrefixes.none { type.startsWith(it) } -> NotificationContent.Dropped
            else -> null
        }
    }

    private fun action(event: JsonObject, rawEvent: String): NotificationContent? {
        // A sender that isn't an MXID is no one to name
        val sender = event.string("sender")?.let { runCatchingExceptions { UserId(it) }.getOrNull() } ?: return null
        return NotificationContent.MessageLike.SpiralAction(senderId = sender, rawEvent = rawEvent)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
