/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What kind of card an approval is (W5 § 5.1). The MXIDs are as the platform wrote them. */
@Immutable
sealed interface ApprovalContext {
    /** Whom the card is about. */
    val counterpart: String?

    /**
     * Whether Approve is offered. Not for a block request that doesn't say whom it blocks: it is drawn as [Generic], and a tap on that
     * would block someone the owner never saw.
     */
    val allowsApprove: Boolean get() = this != Unknown(BLOCK_SENDER)

    /** Whether the draft can be edited. A block request has none, and the platform refuses it. */
    val allowsEdit: Boolean get() = allowsApprove && this !is BlockRequest

    data class Generic(override val counterpart: String?) : ApprovalContext

    data class FirstContact(override val counterpart: String) : ApprovalContext

    /** Its warnings are the server's tags, which are not shown. */
    data class ColdOutreach(
        override val counterpart: String?,
        val warnings: ImmutableList<String>,
    ) : ApprovalContext

    data class BlockRequest(
        override val counterpart: String,
        val roomId: String,
        val isDirect: Boolean,
        val reason: String,
        val message: String?,
    ) : ApprovalContext

    /** Newer than this build: drawn as [Generic], without a counterpart. */
    data class Unknown(val kind: String) : ApprovalContext {
        override val counterpart: String? = null
    }

    companion object {
        fun of(snapshot: JsonElement, draftBody: String, targetRoomId: String): ApprovalContext {
            val fields = snapshot as? JsonObject ?: JsonObject(emptyMap())
            return when (val kind = fields.string("kind")) {
                null -> {
                    val visitor = fields.string("visitor_mxid")
                    if (visitor.isNullOrEmpty()) Generic(fields.mxid("sender_mxid")) else FirstContact(visitor)
                }
                COLD_OUTREACH -> ColdOutreach(
                    counterpart = fields.string("target_mxid")?.takeIf { it.isNotEmpty() },
                    warnings = (fields["warnings"] as? JsonArray).orEmpty().mapNotNull { it.string() }.toImmutableList(),
                )
                // Without the person it names the card couldn't say whom it blocks.
                BLOCK_SENDER -> fields.mxid("target_mxid")?.let { target ->
                    BlockRequest(
                        counterpart = target,
                        roomId = fields.text("room_id") ?: targetRoomId,
                        isDirect = fields.string("room_kind") == "direct_message",
                        reason = fields.text("reason") ?: draftBody,
                        message = fields.text("user_message"),
                    )
                } ?: Unknown(kind)
                else -> Unknown(kind)
            }
        }

        internal const val COLD_OUTREACH = "cold_outreach"
        internal const val BLOCK_SENDER = "block_sender"

        private fun JsonElement.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun JsonObject.string(key: String): String? = get(key)?.string()

        /** Trimmed; `null` when nothing is left. */
        private fun JsonObject.text(key: String): String? = string(key)?.trim()?.takeIf { it.isNotEmpty() }

        private fun JsonObject.mxid(key: String): String? = text(key)?.takeIf { it.startsWith('@') }
    }
}
