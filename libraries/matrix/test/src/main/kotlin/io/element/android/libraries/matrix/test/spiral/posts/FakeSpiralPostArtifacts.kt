/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.posts

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppManifest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppOrigin
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralDraftPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountVerdict
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedSeed
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOriginCheck
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRequestMember
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedRefusal
import io.element.android.tests.testutils.lambda.lambdaError

/** Every answer is the test's; none is the SDK's rule. */
class FakeSpiralPostArtifacts(
    private val digestResult: (ByteArray) -> String = { lambdaError() },
    private val openResult: (ByteArray, String) -> SpiralArtifactOpening = { _, _ -> lambdaError() },
    private val mountVerdictResult: (String, SpiralAppManifest) -> SpiralMountVerdict = { _, _ -> lambdaError() },
    private val isRuntimeSupportedResult: (String) -> Boolean = { lambdaError() },
    private val displayAspectResult: (String) -> Double = { lambdaError() },
    private val openingResult: (Boolean, Boolean?) -> SpiralPostOpening = { _, _ -> SpiralPostOpening.Opens },
    private val packTemplateResult: (String, String, String) -> Result<SpiralPackedPost> = { _, _, _ -> lambdaError() },
    private val postContentResult: (SpiralPostContent, String) -> Result<String> = { _, _ -> lambdaError() },
    private val postContentCheckResult: (SpiralPostContent) -> Result<Unit> = { Result.success(Unit) },
    private val livePostMarkerResult: (String, UserId) -> SpiralLivePostMarker? = { _, _ -> lambdaError() },
    private val livePostMarkerContentResult: (SpiralLivePostMarker, SpiralLivePostAction, String, String) -> String = { _, _, _, _ -> lambdaError() },
    private val livePostMarkerBodyPrefixResult: () -> String = { lambdaError() },
    private val publishDestinationResult: (PublishDestinationCall) -> SpiralPublishDestination = { lambdaError() },
    private val originCheckResult: (OriginCheckCall) -> SpiralPostOriginCheck = { lambdaError() },
    private val requestContentResult: (RequestContentCall) -> String? = { lambdaError() },
    private val seedContentResult: (SeedContentCall) -> String? = { lambdaError() },
    private val seedBodyPrefixResult: () -> String = { lambdaError() },
    private val seedCheckResult: (SeedCheckCall) -> SpiralSeedRefusal? = { lambdaError() },
    private val seedPackResult: (String) -> Result<SpiralPackedSeed> = { lambdaError() },
    private val seedFileCheckResult: (String, String) -> SpiralSeedRefusal? = { _, _ -> lambdaError() },
    private val postFromDraftResult: (ByteArray, String, String, String) -> SpiralDraftPost = { _, _, _, _ -> lambdaError() },
    private val threadTextResult: (String, String, String) -> String? = { _, _, _ -> lambdaError() },
    private val requestRoomNameResult: (String, List<String>) -> String? = { _, _ -> lambdaError() },
) : SpiralPostArtifacts {
    override fun digest(packed: ByteArray) = digestResult(packed)

    override fun open(packed: ByteArray, claimedSha256: String) = openResult(packed, claimedSha256)

    override fun mountVerdict(eventRuntime: String, manifest: SpiralAppManifest) = mountVerdictResult(eventRuntime, manifest)

    override fun isRuntimeSupported(runtime: String) = isRuntimeSupportedResult(runtime)

    override fun displayAspect(aspect: String) = displayAspectResult(aspect)

    override fun opening(cameInClear: Boolean, isEncrypted: Boolean?) = openingResult(cameInClear, isEncrypted)

    override fun packTemplate(manifestJson: String, module: String, title: String) = packTemplateResult(manifestJson, module, title)

    override fun postContent(post: SpiralPostContent, fileJson: String) = postContentResult(post, fileJson)

    override fun postContentCheck(post: SpiralPostContent) = postContentCheckResult(post)

    override fun livePostMarker(rawEvent: String, ownUserId: UserId): SpiralLivePostMarker? = livePostMarkerResult(rawEvent, ownUserId)

    override fun livePostMarkerContent(marker: SpiralLivePostMarker, action: SpiralLivePostAction, body: String, threadRoot: String): String =
        livePostMarkerContentResult(marker, action, body, threadRoot)

    override fun livePostMarkerBodyPrefix(): String = livePostMarkerBodyPrefixResult()

    override fun publishDestination(
        hereRoomId: String,
        livePost: SpiralLivePostMarker?,
        publishRoomId: String?,
        draftTargetRoomId: String?,
        draftSender: String,
        ownUserId: String,
    ) = publishDestinationResult(PublishDestinationCall(hereRoomId, livePost, publishRoomId, draftTargetRoomId, draftSender, ownUserId))

    override fun originCheck(origin: SpiralAppOrigin, agentDms: List<SpiralPostAgentDm>, rootEvent: String?, ownUserId: String) =
        originCheckResult(OriginCheckCall(origin, agentDms, rootEvent, ownUserId))

    override fun requestContent(
        body: String,
        targetRoomId: String,
        targetRoomName: String,
        members: List<SpiralRequestMember>,
        language: String,
        ownUserId: String,
    ) = requestContentResult(RequestContentCall(body, targetRoomId, targetRoomName, members, language, ownUserId))

    override fun seedPack(source: String) = seedPackResult(source)

    override fun seedCheck(body: String, title: String, aspect: String, asks: String?) = seedCheckResult(SeedCheckCall(body, title, aspect, asks))

    override fun seedFileCheck(fileJson: String, ownServer: String) = seedFileCheckResult(fileJson, ownServer)

    override fun seedContent(
        threadRoot: String,
        inReplyTo: String,
        body: String,
        title: String,
        aspect: String,
        sha256: String,
        fileJson: String,
        ownServer: String,
        asks: String?,
    ) = seedContentResult(SeedContentCall(threadRoot, inReplyTo, body, title, aspect, sha256, fileJson, ownServer, asks))

    override fun postFromDraft(packed: ByteArray, claimedSha256: String, title: String, aspect: String) =
        postFromDraftResult(packed, claimedSha256, title, aspect)

    override fun seedBodyPrefix(): String = seedBodyPrefixResult()

    override fun threadText(threadRoot: String, inReplyTo: String, text: String) = threadTextResult(threadRoot, inReplyTo, text)

    override fun requestRoomName(rootText: String, formats: List<String>) = requestRoomNameResult(rootText, formats)
}

data class PublishDestinationCall(
    val hereRoomId: String,
    val livePost: SpiralLivePostMarker?,
    val publishRoomId: String?,
    val draftTargetRoomId: String?,
    val draftSender: String,
    val ownUserId: String,
)

data class OriginCheckCall(
    val origin: SpiralAppOrigin,
    val agentDms: List<SpiralPostAgentDm>,
    val rootEvent: String?,
    val ownUserId: String,
)

data class RequestContentCall(
    val body: String,
    val targetRoomId: String,
    val targetRoomName: String,
    val members: List<SpiralRequestMember>,
    val language: String,
    val ownUserId: String,
)

data class SeedContentCall(
    val threadRoot: String,
    val inReplyTo: String,
    val body: String,
    val title: String,
    val aspect: String,
    val sha256: String,
    val fileJson: String,
    val ownServer: String,
    val asks: String?,
)

data class SeedCheckCall(
    val body: String,
    val title: String,
    val aspect: String,
    val asks: String?,
)

/** A mount granted [granted] (by their wire names) on [runtime]. */
fun aMount(
    granted: Map<String, SpiralAppCapability> = mapOf("state.shared.read" to SpiralAppCapability.StateSharedRead),
    runtime: String = "1",
) = SpiralMountVerdict.Mount(granted, runtime)

fun aSpiralAppManifest(
    runtime: String? = "1",
    entry: String = "app.jsx",
    capabilities: List<String>? = listOf("state.shared.read"),
    appId: String? = "tpl-x",
) = SpiralAppManifest(
    json = "{}",
    entry = entry,
    appId = appId,
    runtime = runtime,
    capabilities = capabilities,
    aspect = "1:1",
    stateChannel = "matrix",
    maxStateBytes = 16_384,
    origin = null,
)
