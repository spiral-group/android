/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import io.element.android.features.spiralpost.api.SpiralAppPostSession
import io.element.android.features.spiralpost.api.SpiralPostActivation
import io.element.android.features.spiralpost.api.SpiralPostInstance
import io.element.android.features.spiralpost.api.SpiralPostShared
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppManifest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostTouches
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

/** A session that answers every request as a post at rest would see it, and records each; a write to `corpus-report` is the corpus's report. */
class SpiralPostsTestSession : SpiralAppPostSession {
    override val postEventId = EventId("\$test")
    override val shared = MutableStateFlow<SpiralPostShared>(SpiralPostShared.Vouched("""{"n":1}""", 1, true))
    val asked = CopyOnWriteArrayList<Pair<String, String>>()

    @Volatile
    var report: String? = null

    @Volatile
    var lastAnswerAt = 0L

    override suspend fun start() = Unit

    override suspend fun stop() = Unit

    override fun readIfStale() = Unit

    override fun markStale() = Unit

    override fun personAsked() = Unit

    override fun membersChanges(): Flow<String> = emptyFlow()

    override suspend fun answer(method: String, argsJson: String, instance: SpiralPostInstance): String {
        asked += method to argsJson
        lastAnswerAt = System.currentTimeMillis()
        val data = when (method) {
            "app.context.read" -> """{"userId":"@viewer:spiral.test","roomId":"!room:spiral.test","postId":"${'$'}test"}"""
            "members.basic.read" -> """{"members":[{"userId":"@viewer:spiral.test","displayName":"Viewer"}]}"""
            "state.shared.read" -> """{"state":{"n":1},"seq":1}"""
            "state.private.read" -> """{"state":{}}"""
            "time.read" -> """{"now":${System.currentTimeMillis()},"floor":0}"""
            "state.shared.write" -> {
                // The corpus's report: one write to `corpus-report`, its value the report as JSON text
                if (argsJson.contains("\"corpus-report\"")) {
                    report = JSONObject(argsJson).getJSONObject("op").getJSONObject("set").getString("value")
                }
                "null"
            }
            else -> "null"
        }
        return """{"ok":true,"data":$data}"""
    }
}

/** An instance granted everything, and the corpus's report when [withReport]. */
class SpiralPostsTestInstance : SpiralPostInstance {
    // By the wire names the frame is told, each its capability: held to the SDK's nine by SpiralPostWireTest
    override val granted = SpiralPostWire.methods.zip(SpiralAppCapability.entries).toMap()
    override val activation = SpiralPostActivation(nowMillis = { System.currentTimeMillis() }, touches = AlwaysTouched)

    override fun playHaptic(strength: SpiralHapticStrength) = Unit

    override fun requestExpand() = Unit
}

/** Every answer a touch backs: this session answers every request itself. */
private object AlwaysTouched : SpiralPostTouches {
    override fun record(atSeconds: Double) = Unit

    override fun revoke() = Unit

    override fun viewerClosed(atSeconds: Double) = Unit

    override fun isRecent(atSeconds: Double) = true

    override fun consumeForExpand(atSeconds: Double) = true

    override fun allowsHaptic(atSeconds: Double) = true
}

fun testArtifact(source: String): SpiralAppArtifact {
    val digest = MessageDigest.getInstance("SHA-256").digest(source.encodeToByteArray()).joinToString("") { "%02x".format(it) }
    val manifest = SpiralAppManifest("{}", "app.jsx", "test", "1.3", emptyList(), "1:1", "matrix", 16_384, null)
    return SpiralAppArtifact(digest, manifest, source.encodeToByteArray(), isCompiled = false)
}
