/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.push

/**
 * What a push's data is, before anything is shown (W1 § 1.2, A13 § 4.1). A direct push of the platform's carries ids and tags,
 * never text; its `event_id` and `room_id` are never Matrix ids.
 */
sealed interface SpiralPushPayload {
    /** One of the platform's own pushes about a subject: an approval, a verification, the feed's activity. */
    data class Subject(
        val kind: String,
        val id: String,
        val reason: String?,
        val post: String?,
        val group: String?,
        val clientSecret: String?,
    ) : SpiralPushPayload {
        /** The kind only: ids, tags and the secret stay out of every log. */
        override fun toString(): String = "Subject($kind)"
    }

    /** Synapse's badge update: counts only. Nothing to show and nothing wrong with it. */
    data object BadgeOnly : SpiralPushPayload

    /** Ours but unreadable. [keys] are sorted and carry no values, so they can be counted and kept in the push history. */
    data class Invalid(val keys: List<String>) : SpiralPushPayload

    companion object {
        const val KIND = "spiral_kind"
        const val ID = "spiral_id"
        const val REASON = "spiral_reason"
        const val POST = "spiral_post"
        const val GROUP = "spiral_group"
        const val CLIENT_SECRET = "cs"
        private const val EVENT_ID = "event_id"
        private const val ROOM_ID = "room_id"
        private const val UNREAD = "unread"

        /** The made-up server of the platform's direct pushes' room ids (`!spiral-<kind>:spiral.internal`). */
        const val INTERNAL_SERVER_SUFFIX = ":spiral.internal"

        /** Cheap: true also for what is ours and must be dropped. A Matrix push, upstream's loop-back test among them, is not ours. */
        fun claims(data: Map<String, String?>): Boolean = parse(data) != null

        /** `null`: not ours, upstream's Matrix path takes it. */
        fun parse(data: Map<String, String?>): SpiralPushPayload? {
            if (KIND in data) {
                val kind = data[KIND]
                val id = data[ID]
                return if (kind.isNullOrBlank() || id.isNullOrBlank()) {
                    Invalid(data.keys.sorted())
                } else {
                    Subject(
                        kind = kind,
                        id = id,
                        reason = data[REASON].nonBlank(),
                        post = data[POST].nonBlank(),
                        group = data[GROUP].nonBlank(),
                        clientSecret = data[CLIENT_SECRET].nonBlank(),
                    )
                }
            }
            if (data[ROOM_ID]?.endsWith(INTERNAL_SERVER_SUFFIX) == true) return Invalid(data.keys.sorted())
            if (EVENT_ID !in data && ROOM_ID !in data && UNREAD in data) return BadgeOnly
            return null
        }

        private fun String?.nonBlank(): String? = this?.takeIf { it.isNotBlank() }
    }
}
