/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.posts

import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeCode
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeRequest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostBridge
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostDocument
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A [SpiralPostBridge] for tests on the JVM, where the SDK's library doesn't load: replies in the envelope's shape, and a request read the
 * plain way (the grant, an `op` object and an optional `summary` object, a `state` object, a haptic's name). The crate's own rules (the
 * caps, the encodings, how a state is measured, the policies) run on a device by the W9 post-artifact vectors; [requestResult] answers
 * for a test that needs the crate's word on something else.
 */
class FakeSpiralPostBridge(
    private val requestResult: ((String, String, Collection<SpiralAppCapability>) -> SpiralBridgeRequest?)? = null,
) : SpiralPostBridge {
    /** Every request asked, in order: its method and arguments as they came. */
    val requests: MutableList<Pair<String, String>> = java.util.Collections.synchronizedList(mutableListOf())

    override fun request(method: String, argsJson: String, granted: Collection<SpiralAppCapability>): SpiralBridgeRequest {
        requests += method to argsJson
        requestResult?.invoke(method, argsJson, granted)?.let { return it }
        val capability = CAPABILITIES[method]?.takeIf { it in granted }
            ?: return SpiralBridgeRequest.Refused(failure(SpiralBridgeCode.Rejected, "not granted: $method"))
        val args = runCatchingExceptions { Json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull()
        return when (capability) {
            SpiralAppCapability.AppContextRead -> SpiralBridgeRequest.AppContext
            SpiralAppCapability.MembersBasicRead -> SpiralBridgeRequest.Members
            SpiralAppCapability.StateSharedRead -> SpiralBridgeRequest.SharedRead
            SpiralAppCapability.StateSharedWrite -> (args?.get("op") as? JsonObject)?.let {
                SpiralBridgeRequest.SharedWrite(opJson = it.toString(), summaryJson = (args["summary"] as? JsonObject)?.toString())
            } ?: SpiralBridgeRequest.Refused(failure(SpiralBridgeCode.Rejected, "not an operation this runtime knows"))
            SpiralAppCapability.StatePrivateRead -> SpiralBridgeRequest.PrivateRead
            SpiralAppCapability.StatePrivateWrite -> (args?.get("state") as? JsonObject)?.toString()
                ?.takeIf { it.toByteArray().size <= PRIVATE_STATE_BYTES }
                ?.let { SpiralBridgeRequest.PrivateWrite(it) }
                ?: SpiralBridgeRequest.Refused(failure(SpiralBridgeCode.Rejected, "private state is an object of at most 8192 bytes"))
            SpiralAppCapability.TimeRead -> SpiralBridgeRequest.Time
            SpiralAppCapability.UiHaptic -> SpiralBridgeRequest.Haptic(
                SpiralHapticStrength.entries.firstOrNull { it.name.lowercase() == (args?.get("strength") as? JsonPrimitive)?.content }
                    ?: SpiralHapticStrength.Light
            )
            SpiralAppCapability.UiExpand -> SpiralBridgeRequest.Expand
        }
    }

    override fun ok(dataJson: String?): String = """{"ok":true,"data":${dataJson ?: "null"}}"""

    override fun failure(code: SpiralBridgeCode, message: String): String = buildJsonObject {
        put("ok", false)
        put("code", code.name.lowercase())
        put("message", message)
    }.toString()

    override fun time(wallMs: Long, floorMs: Long): String = """{"ok":true,"data":{"now":${maxOf(wallMs, floorMs)},"floor":$floorMs}}"""

    override fun artifactDocument(source: ByteArray, isCompiled: Boolean, origin: String, shellOrigin: String) =
        SpiralPostDocument(html = "<document of ${source.size} bytes from $origin>", csp = "artifact policy of $origin in $shellOrigin")

    override fun shellPolicy(shellOrigin: String): String = "shell policy of $shellOrigin"

    private companion object {
        const val PRIVATE_STATE_BYTES = 8192

        val CAPABILITIES = mapOf(
            "app.context.read" to SpiralAppCapability.AppContextRead,
            "members.basic.read" to SpiralAppCapability.MembersBasicRead,
            "state.shared.read" to SpiralAppCapability.StateSharedRead,
            "state.shared.write" to SpiralAppCapability.StateSharedWrite,
            "state.private.read" to SpiralAppCapability.StatePrivateRead,
            "state.private.write" to SpiralAppCapability.StatePrivateWrite,
            "time.read" to SpiralAppCapability.TimeRead,
            "ui.haptic" to SpiralAppCapability.UiHaptic,
            "ui.expand" to SpiralAppCapability.UiExpand,
        )
    }
}
