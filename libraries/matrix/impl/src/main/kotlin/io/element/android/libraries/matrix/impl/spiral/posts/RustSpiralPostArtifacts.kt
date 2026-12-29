/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppManifest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppOrigin
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralDraftPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountVerdict
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedSeed
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContentException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContentRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostOriginCheck
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRequestMember
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedRefusedException
import org.matrix.rustcomponents.sdk.InteractivePostContent
import org.matrix.rustcomponents.sdk.SpiralArtifactRefusal
import org.matrix.rustcomponents.sdk.SpiralPostArtifact
import org.matrix.rustcomponents.sdk.SpiralPostCapability
import org.matrix.rustcomponents.sdk.SpiralPostManifest
import org.matrix.rustcomponents.sdk.SpiralPostMountRefusal
import org.matrix.rustcomponents.sdk.SpiralPostMountVerdict
import org.matrix.rustcomponents.sdk.SpiralPostOrigin
import org.matrix.rustcomponents.sdk.spiralLivePostMarker
import org.matrix.rustcomponents.sdk.spiralLivePostMarkerBodyPrefix
import org.matrix.rustcomponents.sdk.spiralLivePostMarkerContent
import org.matrix.rustcomponents.sdk.spiralPostCapabilityName
import org.matrix.rustcomponents.sdk.spiralPostContentCheck
import org.matrix.rustcomponents.sdk.spiralPostContentJson
import org.matrix.rustcomponents.sdk.spiralPostDigest
import org.matrix.rustcomponents.sdk.spiralPostDisplayAspect
import org.matrix.rustcomponents.sdk.spiralPostFromDraft
import org.matrix.rustcomponents.sdk.spiralPostMountVerdict
import org.matrix.rustcomponents.sdk.spiralPostOpen
import org.matrix.rustcomponents.sdk.spiralPostOpening
import org.matrix.rustcomponents.sdk.spiralPostOriginCheck
import org.matrix.rustcomponents.sdk.spiralPostPackTemplate
import org.matrix.rustcomponents.sdk.spiralPostPublishDestination
import org.matrix.rustcomponents.sdk.spiralPostRequestContent
import org.matrix.rustcomponents.sdk.spiralPostRequestRoomName
import org.matrix.rustcomponents.sdk.spiralPostRuntimeSupported
import org.matrix.rustcomponents.sdk.spiralPostSeedBodyPrefix
import org.matrix.rustcomponents.sdk.spiralPostSeedCheck
import org.matrix.rustcomponents.sdk.spiralPostSeedContent
import org.matrix.rustcomponents.sdk.spiralPostSeedFileCheck
import org.matrix.rustcomponents.sdk.spiralPostSeedPack
import org.matrix.rustcomponents.sdk.spiralPostThreadText
import uniffi.matrix_sdk_base.EncryptionState
import org.matrix.rustcomponents.sdk.SpiralLivePostAction as RustSpiralLivePostAction
import org.matrix.rustcomponents.sdk.SpiralLivePostMarker as RustSpiralLivePostMarker
import org.matrix.rustcomponents.sdk.SpiralPackRefusal as RustSpiralPackRefusal
import org.matrix.rustcomponents.sdk.SpiralPostAgentDm as RustSpiralPostAgentDm
import org.matrix.rustcomponents.sdk.SpiralPostContentRefusal as RustSpiralPostContentRefusal
import org.matrix.rustcomponents.sdk.SpiralPostOpening as RustSpiralPostOpening
import org.matrix.rustcomponents.sdk.SpiralPostOriginCheck as RustSpiralPostOriginCheck
import org.matrix.rustcomponents.sdk.SpiralRequestMember as RustSpiralRequestMember
import org.matrix.rustcomponents.sdk.SpiralSeedRefusal as RustSpiralSeedRefusal

/**
 * The SDK's posts crate (`spiral_post`), mapped: every answer is the SDK's, nothing is added or checked again here. A refusal the SDK
 * throws is mapped to its answer; any other failure (a panic in the SDK) stays a failure.
 */
@ContributesBinding(AppScope::class)
class RustSpiralPostArtifacts : SpiralPostArtifacts {
    override fun digest(packed: ByteArray): String = spiralPostDigest(packed)

    override fun open(packed: ByteArray, claimedSha256: String): SpiralArtifactOpening = try {
        SpiralArtifactOpening.Opened(spiralPostOpen(packed, claimedSha256).map())
    } catch (refusal: SpiralArtifactRefusal) {
        when (refusal) {
            is SpiralArtifactRefusal.TooLarge -> SpiralArtifactOpening.TooLarge(refusal.byteCount.toLong())
            is SpiralArtifactRefusal.DigestMismatch -> SpiralArtifactOpening.Refused("digest_mismatch")
            is SpiralArtifactRefusal.NotAContainer -> SpiralArtifactOpening.Refused("not_a_container:${refusal.reason.name.lowercase()}")
            is SpiralArtifactRefusal.ManifestUnreadable -> SpiralArtifactOpening.Refused("manifest_unreadable")
        }
    }

    override fun mountVerdict(eventRuntime: String, manifest: SpiralAppManifest): SpiralMountVerdict =
        when (val verdict = spiralPostMountVerdict(eventRuntime, manifest.toFfi())) {
            is SpiralPostMountVerdict.Mount -> SpiralMountVerdict.Mount(
                granted = verdict.granted.associateTo(LinkedHashMap()) { spiralPostCapabilityName(it) to it.map() },
                runtime = verdict.runtime,
            )
            SpiralPostMountVerdict.NeedsNewerApp -> SpiralMountVerdict.NeedsNewerApp
            is SpiralPostMountVerdict.Refused -> SpiralMountVerdict.Refused(verdict.reason.map())
        }

    override fun isRuntimeSupported(runtime: String): Boolean = spiralPostRuntimeSupported(runtime)

    override fun displayAspect(aspect: String): Double = spiralPostDisplayAspect(aspect)

    // The six cases of the rule are Rust's (spiral-app-state `encryption.rs`); the two mappings around it are tested here
    override fun opening(cameInClear: Boolean, isEncrypted: Boolean?): SpiralPostOpening =
        spiralPostOpening(cameInClear, isEncrypted.toEncryptionState()).map()

    override fun packTemplate(manifestJson: String, module: String, title: String): Result<SpiralPackedPost> = try {
        val packed = spiralPostPackTemplate(manifestJson, module, title)
        Result.success(SpiralPackedPost(packed.packed, packed.post.map()))
    } catch (refusal: RustSpiralPackRefusal) {
        Result.failure(SpiralPackRefusedException(refusal.map()))
    }

    override fun postContent(post: SpiralPostContent, fileJson: String): Result<String> = contentOf { spiralPostContentJson(post.toFfi(), fileJson) }

    override fun postContentCheck(post: SpiralPostContent): Result<Unit> = contentOf { spiralPostContentCheck(post.toFfi()) }

    private fun <T> contentOf(build: () -> T): Result<T> = try {
        Result.success(build())
    } catch (refusal: RustSpiralPostContentRefusal) {
        Result.failure(SpiralPostContentException(refusal.map()))
    }

    override fun livePostMarker(rawEvent: String, ownUserId: UserId): SpiralLivePostMarker? =
        spiralLivePostMarker(rawEvent, ownUserId.value)?.map()

    override fun livePostMarkerContent(marker: SpiralLivePostMarker, action: SpiralLivePostAction, body: String, threadRoot: String): String =
        spiralLivePostMarkerContent(marker.toFfi(), action.toFfi(), body, threadRoot)

    override fun livePostMarkerBodyPrefix(): String = spiralLivePostMarkerBodyPrefix()

    override fun publishDestination(
        hereRoomId: String,
        livePost: SpiralLivePostMarker?,
        publishRoomId: String?,
        draftTargetRoomId: String?,
        draftSender: String,
        ownUserId: String,
    ): SpiralPublishDestination = spiralPostPublishDestination(
        hereRoomId = hereRoomId,
        livePost = livePost?.toFfi(),
        publishRoomId = publishRoomId,
        draftTargetRoomId = draftTargetRoomId,
        draftSender = draftSender,
        ownUserId = ownUserId,
    ).let { SpiralPublishDestination(update = it.update?.map(), publishRoomId = it.publishRoomId) }

    override fun originCheck(
        origin: SpiralAppOrigin,
        agentDms: List<SpiralPostAgentDm>,
        rootEvent: String?,
        ownUserId: String,
    ): SpiralPostOriginCheck = when (
        spiralPostOriginCheck(
            origin = SpiralPostOrigin(roomId = origin.roomId, threadRoot = origin.threadRootEventId),
            agentDms = agentDms.map { RustSpiralPostAgentDm(agentUserId = it.agentUserId, ownerDmRoomId = it.ownerDmRoomId) },
            rootEvent = rootEvent,
            ownUserId = ownUserId,
        )
    ) {
        RustSpiralPostOriginCheck.THREAD -> SpiralPostOriginCheck.Thread
        RustSpiralPostOriginCheck.NOT_THREAD -> SpiralPostOriginCheck.NotThread
        RustSpiralPostOriginCheck.ROOT_NOT_AT_HAND -> SpiralPostOriginCheck.RootNotAtHand
    }

    override fun requestContent(
        body: String,
        targetRoomId: String,
        targetRoomName: String,
        members: List<SpiralRequestMember>,
        language: String,
        ownUserId: String,
    ): String? = spiralPostRequestContent(
        body = body,
        targetRoomId = targetRoomId,
        targetRoomName = targetRoomName,
        members = members.map { RustSpiralRequestMember(userId = it.userId, name = it.name) },
        language = language,
        ownUserId = ownUserId,
    )

    override fun seedPack(source: String): Result<SpiralPackedSeed> = try {
        val packed = spiralPostSeedPack(source)
        Result.success(SpiralPackedSeed(packed = packed.packed, sha256 = packed.sha256))
    } catch (refusal: RustSpiralSeedRefusal) {
        Result.failure(SpiralSeedRefusedException(refusal.map()))
    }

    override fun seedCheck(body: String, title: String, aspect: String, asks: String?): SpiralSeedRefusal? = refusalOf {
        spiralPostSeedCheck(body, title, aspect, asks)
    }

    override fun seedFileCheck(fileJson: String, ownServer: String): SpiralSeedRefusal? = refusalOf { spiralPostSeedFileCheck(fileJson, ownServer) }

    private fun refusalOf(check: () -> Unit): SpiralSeedRefusal? = try {
        check()
        null
    } catch (refusal: RustSpiralSeedRefusal) {
        refusal.map()
    }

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
    ): String? = spiralPostSeedContent(threadRoot, inReplyTo, body, title, aspect, sha256, fileJson, ownServer, asks)

    override fun postFromDraft(packed: ByteArray, claimedSha256: String, title: String, aspect: String): SpiralDraftPost = try {
        SpiralDraftPost.Post(spiralPostFromDraft(packed, claimedSha256, title, aspect).map())
    } catch (refusal: SpiralArtifactRefusal) {
        when (refusal) {
            is SpiralArtifactRefusal.TooLarge -> SpiralDraftPost.TooLarge(refusal.byteCount.toLong())
            is SpiralArtifactRefusal.DigestMismatch -> SpiralDraftPost.Refused("digest_mismatch")
            is SpiralArtifactRefusal.NotAContainer -> SpiralDraftPost.Refused("not_a_container:${refusal.reason.name.lowercase()}")
            is SpiralArtifactRefusal.ManifestUnreadable -> SpiralDraftPost.Refused("manifest_unreadable")
        }
    }

    override fun seedBodyPrefix(): String = spiralPostSeedBodyPrefix()

    override fun threadText(threadRoot: String, inReplyTo: String, text: String): String? = spiralPostThreadText(threadRoot, inReplyTo, text)

    override fun requestRoomName(rootText: String, formats: List<String>): String? = spiralPostRequestRoomName(rootText, formats)
}

private fun RustSpiralLivePostMarker.map() = SpiralLivePostMarker(roomId, eventId, roomName)

private fun SpiralLivePostMarker.toFfi() = RustSpiralLivePostMarker(roomId, eventId, roomName)

private fun SpiralPostArtifact.map() = SpiralAppArtifact(digest = digest, manifest = manifest.map(), source = source, isCompiled = isCompiled)

private fun SpiralPostManifest.map() = SpiralAppManifest(
    json = json,
    entry = entry,
    appId = appId,
    runtime = runtime,
    capabilities = capabilities,
    aspect = aspect,
    stateChannel = stateChannel,
    maxStateBytes = maxStateBytes.toLong(),
    origin = origin?.let { SpiralAppOrigin(roomId = it.roomId, threadRootEventId = it.threadRoot) },
)

private fun SpiralAppManifest.toFfi() = SpiralPostManifest(
    json = json,
    entry = entry,
    appId = appId,
    runtime = runtime,
    capabilities = capabilities,
    aspect = aspect,
    stateChannel = stateChannel,
    maxStateBytes = maxStateBytes.toULong(),
    origin = origin?.let { SpiralPostOrigin(roomId = it.roomId, threadRoot = it.threadRootEventId) },
)

private fun SpiralPostCapability.map() = when (this) {
    SpiralPostCapability.APP_CONTEXT_READ -> SpiralAppCapability.AppContextRead
    SpiralPostCapability.MEMBERS_BASIC_READ -> SpiralAppCapability.MembersBasicRead
    SpiralPostCapability.STATE_SHARED_READ -> SpiralAppCapability.StateSharedRead
    SpiralPostCapability.STATE_SHARED_WRITE -> SpiralAppCapability.StateSharedWrite
    SpiralPostCapability.STATE_PRIVATE_READ -> SpiralAppCapability.StatePrivateRead
    SpiralPostCapability.STATE_PRIVATE_WRITE -> SpiralAppCapability.StatePrivateWrite
    SpiralPostCapability.TIME_READ -> SpiralAppCapability.TimeRead
    SpiralPostCapability.UI_HAPTIC -> SpiralAppCapability.UiHaptic
    SpiralPostCapability.UI_EXPAND -> SpiralAppCapability.UiExpand
}

private fun SpiralPostMountRefusal.map() = when (this) {
    SpiralPostMountRefusal.NO_RUNTIME -> SpiralMountRefusal.NoRuntime
    SpiralPostMountRefusal.NO_APP_ID -> SpiralMountRefusal.NoAppId
    SpiralPostMountRefusal.NO_CAPABILITIES -> SpiralMountRefusal.NoCapabilities
    SpiralPostMountRefusal.NOT_GRANTED -> SpiralMountRefusal.NotGranted
}

private fun RustSpiralPostContentRefusal.map(): SpiralPostContentRefusal = when (this) {
    is RustSpiralPostContentRefusal.TooLarge -> SpiralPostContentRefusal.TooLarge
    is RustSpiralPostContentRefusal.NotAPost -> SpiralPostContentRefusal.NotAPost
}

private fun RustSpiralPackRefusal.map(): SpiralPackRefusal = when (this) {
    is RustSpiralPackRefusal.ManifestTooLarge -> SpiralPackRefusal.ManifestTooLarge
    is RustSpiralPackRefusal.ManifestUnreadable -> SpiralPackRefusal.ManifestUnreadable
    is RustSpiralPackRefusal.EntryNotNamed -> SpiralPackRefusal.EntryNotNamed
    is RustSpiralPackRefusal.SourceNotUtf8 -> SpiralPackRefusal.SourceNotUtf8
    is RustSpiralPackRefusal.TooLarge -> SpiralPackRefusal.TooLarge(byteCount.toLong())
}

private fun InteractivePostContent.map() = SpiralPostContent(
    body = body,
    title = title,
    appId = appId,
    runtime = runtime,
    aspect = aspect,
    stateChannel = stateChannel,
    sha256 = sha256,
)

// `url` and `fileJson` are the upload's: `spiralPostContentJson` writes the file it is given and never a url
private fun SpiralPostContent.toFfi() = InteractivePostContent(
    body = body,
    appId = appId,
    runtime = runtime,
    title = title,
    aspect = aspect,
    stateChannel = stateChannel,
    sha256 = sha256,
    url = null,
    fileJson = null,
)

private fun SpiralLivePostAction.toFfi() = when (this) {
    SpiralLivePostAction.Published -> RustSpiralLivePostAction.PUBLISHED
    SpiralLivePostAction.Updated -> RustSpiralLivePostAction.UPDATED
    SpiralLivePostAction.Editing -> RustSpiralLivePostAction.EDITING
}

/** Unknown stays unknown: room info's isEncrypted is null until the server answered (RoomInfoMapper). */
internal fun Boolean?.toEncryptionState(): EncryptionState = when (this) {
    true -> EncryptionState.ENCRYPTED
    false -> EncryptionState.NOT_ENCRYPTED
    null -> EncryptionState.UNKNOWN
}

internal fun RustSpiralPostOpening.map(): SpiralPostOpening = when (this) {
    RustSpiralPostOpening.OPENS -> SpiralPostOpening.Opens
    RustSpiralPostOpening.ROOM_NOT_KNOWN -> SpiralPostOpening.RoomNotKnown
    RustSpiralPostOpening.SENT_IN_CLEAR -> SpiralPostOpening.SentInClear
}

private fun RustSpiralSeedRefusal.map(): SpiralSeedRefusal = when (this) {
    is RustSpiralSeedRefusal.NoCode -> SpiralSeedRefusal.NoCode
    is RustSpiralSeedRefusal.SourceTooLarge -> SpiralSeedRefusal.SourceTooLarge(byteCount.coerceAtMost(Long.MAX_VALUE.toULong()).toLong())
    is RustSpiralSeedRefusal.TooLarge -> SpiralSeedRefusal.TooLarge
    is RustSpiralSeedRefusal.BadFile -> SpiralSeedRefusal.BadFile
}
