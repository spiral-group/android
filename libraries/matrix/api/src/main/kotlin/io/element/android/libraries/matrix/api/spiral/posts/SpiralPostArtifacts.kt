/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.posts

import io.element.android.libraries.matrix.api.core.UserId

/**
 * An interactive post's artifact and content, as the SDK's posts crate decides them (W9 § 2, § 5; `spiral_post`): the container, the
 * mount verdict, a post's shape and claim, template packing, the post's content and the live-post marker. One implementation for both
 * apps; the app maps types and draws, and adds no rule of its own. Pure and without I/O; [open] and [packTemplate] hash up to 2 MiB, so
 * they run off the main thread.
 */
interface SpiralPostArtifacts {
    /** The lowercase hex SHA-256 of [packed]: what a post names in its `sha256`. */
    fun digest(packed: ByteArray): String

    /** [packed], whose post claims [claimedSha256]: its size first, then its digest, only then its contents. */
    fun open(packed: ByteArray, claimedSha256: String): SpiralArtifactOpening

    /** Whether a post whose event names [eventRuntime] and whose artifact opened with [manifest] runs here, and with what. */
    fun mountVerdict(eventRuntime: String, manifest: SpiralAppManifest): SpiralMountVerdict

    /** Whether this build plays a post written for [runtime], a blank one read as `1`: the event's half of [mountVerdict]. */
    fun isRuntimeSupported(runtime: String): Boolean

    /** The shape of a post's row, width over height, from its `aspect`: clamped to 0.5…4, and 1 when it says nothing usable. */
    fun displayAspect(aspect: String): Double

    /**
     * A catalogue template's [manifestJson] (as given, never re-serialised) and [module], packed, with the post that publishes them as
     * [title]. Fails with a [SpiralPackRefusedException], before anything is uploaded.
     */
    fun packTemplate(manifestJson: String, module: String, title: String): Result<SpiralPackedPost>

    /**
     * [post]'s `m.room.message` content as JSON text, carrying [fileJson], the upload's `EncryptedFile`, as `file` and no `url`. Fails with
     * a [SpiralPostContentException] for the SDK's refusals ([SpiralPostContentRefusal]).
     */
    fun postContent(post: SpiralPostContent, fileJson: String): Result<String>

    /**
     * Whether [postContent] would refuse [post], asked before its artifact is uploaded: the same refusal, or a success. The upload's file
     * isn't known yet, so a post within the last few hundred bytes of the bound passes here and may still be refused by [postContent].
     */
    fun postContentCheck(post: SpiralPostContent): Result<Unit>

    /** The live-post marker in [rawEvent], an event as JSON text, when [ownUserId] sent it. */
    fun livePostMarker(rawEvent: String, ownUserId: UserId): SpiralLivePostMarker?

    /** The `m.text` content, as JSON text, that writes [marker] with [action] into the thread whose root is [threadRoot]. */
    fun livePostMarkerContent(marker: SpiralLivePostMarker, action: SpiralLivePostAction, body: String, threadRoot: String): String

    /** What a marker's body starts with, so a timeline asks only for the raw JSON of texts that can be one. */
    fun livePostMarkerBodyPrefix(): String

    /**
     * Where a draft in a generation thread goes: the post «Update the post» edits ([livePost], the thread's newest marker as the room's
     * read answered it, unless [publishRoomId] names another room) and the room a new post goes into. A room the person isn't in is the
     * app's to refuse, never here. Ids go as the events carry them, unparsed: a malformed one is Rust's to read.
     */
    fun publishDestination(
        hereRoomId: String,
        livePost: SpiralLivePostMarker?,
        publishRoomId: String?,
        draftTargetRoomId: String?,
        draftSender: String,
        ownUserId: String,
    ): SpiralPublishDestination

    /**
     * Whether a published post's manifest [origin] is that post's generation thread, asked on «Change» before anything goes into the
     * origin's room (`spiral_post_origin_check`, spiral.27; by agent DMs since spiral.28). A manifest is written by whoever made the post,
     * so its origin alone is never trusted. [agentDms] are the person's own agents and the DM each has with them, as the backend lists them
     * (`AgentPage.detail.ownerDmRoomId`); [rootEvent] the SDK's raw event read from the origin's room by its thread root, or none when that
     * read got no answer. Never an event assembled from a timeline item and the manifest's fields.
     */
    fun originCheck(
        origin: SpiralAppOrigin,
        agentDms: List<SpiralPostAgentDm>,
        rootEvent: String?,
        ownUserId: String,
    ): SpiralPostOriginCheck

    /**
     * A generation thread's root, as `m.room.message` content in JSON text, sent raw into the DM with the agent: [body] with
     * `com.spiral.interactive` naming the room the post is for, its [members] (less this server's agents) and [language]. None when
     * [targetRoomId] is blank: nothing is sent.
     */
    fun requestContent(
        body: String,
        targetRoomId: String,
        targetRoomName: String,
        members: List<SpiralRequestMember>,
        language: String,
        ownUserId: String,
    ): String?

    /**
     * A seed in the thread whose root is [threadRoot], as `m.room.message` content in JSON text: [body] after [seedBodyPrefix], with
     * `com.spiral.seed`. None when the source or a root is blank, or past the SDK's `spiralPostContentMaxBytes()`: the post part wasn't
     * sent. [seedCheck] says both before the thread's root goes; a seed it passed is not refused here.
     */
    fun seedContent(threadRoot: String, inReplyTo: String, body: String, title: String, aspect: String, source: String, asks: String?): String?

    /**
     * Whether [seedContent] will write this seed on any root (`spiral_post_seed_check`, spiral.29), asked before the generation thread's
     * root is sent, so a seed that can't go leaves no root behind in the DM. The arguments are exactly the seed's.
     */
    fun seedCheck(body: String, title: String, aspect: String, source: String, asks: String?): SpiralSeedCheck

    /** What a seed's body starts with. */
    fun seedBodyPrefix(): String

    /** The person's own [text] in the thread whose root is [threadRoot], as `m.room.message` content in JSON text; none when nothing is left. */
    fun threadText(threadRoot: String, inReplyTo: String, text: String): String?

    /** The room's name in a thread root's [rootText], read by [formats] (every shipped language's request body, its hole `%1$s`). */
    fun requestRoomName(rootText: String, formats: List<String>): String?
}

/**
 * @property update the published post «Update the post» replaces in place; none when there is nothing to update.
 * @property publishRoomId the room a new post goes into: «Send», or «Publish as new».
 */
data class SpiralPublishDestination(val update: SpiralLivePostMarker?, val publishRoomId: String)

/** A person of the room a post is for, as a thread's root names them. */
data class SpiralRequestMember(val userId: String, val name: String) {
    // A name is what people wrote: kept out of logs
    override fun toString(): String = "SpiralRequestMember($userId)"
}

/** What [SpiralPostArtifacts.open] makes of a post's packed bytes. Every refusal is final; "unavailable" is the fetcher's word. */
sealed interface SpiralArtifactOpening {
    class Opened(val artifact: SpiralAppArtifact) : SpiralArtifactOpening

    /** Larger than any reader opens. */
    data class TooLarge(val byteCount: Long) : SpiralArtifactOpening

    /** Not the artifact the post names, or no container a reader opens; [reason] the SDK's, for logs and tests. */
    data class Refused(val reason: String) : SpiralArtifactOpening
}

/**
 * @property digest the packed container's SHA-256, lowercase hex.
 * @property manifest as the container carries it.
 * @property source the entry's bytes.
 * @property isCompiled the module is compiled (`app.js`): a claim that spares the compiler, not trust.
 */
class SpiralAppArtifact(
    val digest: String,
    val manifest: SpiralAppManifest,
    val source: ByteArray,
    val isCompiled: Boolean,
) {
    override fun toString(): String = "SpiralAppArtifact($digest, ${source.size} bytes)"
}

/**
 * A container's `manifest.json`, as the SDK reads it (W9 § 2). What may run is [SpiralPostArtifacts.mountVerdict]'s to say.
 *
 * @property json the manifest's text as packed, never re-serialised.
 * @property entry the second entry's name.
 * @property appId none when missing or blank.
 * @property runtime as written; none when missing or not a string.
 * @property capabilities as asked for; none when missing or not a list of strings.
 * @property aspect `w:h`, `1:1` when missing.
 * @property stateChannel `matrix` when missing.
 * @property maxStateBytes 16,384 when missing; not used by the host.
 * @property origin where a draft was made, if it says.
 */
data class SpiralAppManifest(
    val json: String,
    val entry: String,
    val appId: String?,
    val runtime: String?,
    val capabilities: List<String>?,
    val aspect: String,
    val stateChannel: String,
    val maxStateBytes: Long,
    val origin: SpiralAppOrigin?,
) {
    override fun toString(): String = "SpiralAppManifest($appId, runtime=$runtime)"
}

data class SpiralAppOrigin(val roomId: String, val threadRootEventId: String)

/** One of the person's own agents and the DM they have with it, as the backend's agent read model names it (the SDK's `SpiralPostAgentDm`). */
data class SpiralPostAgentDm(val agentUserId: String, val ownerDmRoomId: String)

/** [SpiralPostArtifacts.seedCheck]'s answer, the SDK's `Ok` and `SpiralSeedRefusal` one for one. */
enum class SpiralSeedCheck {
    /** The seed is written on any root. */
    Ok,

    /** The source is blank: the backend reads no seed without code. */
    NoCode,

    /** The seed would not fit a homeserver's event once encrypted: nothing may be sent, the root neither. */
    TooLarge,
}

/** [SpiralPostArtifacts.originCheck]'s answer, the SDK's `SpiralPostOriginCheck` one for one. */
enum class SpiralPostOriginCheck {
    /** The person's own generation thread with their agent: «Change» opens it with the Editing marker. */
    Thread,

    /** Not one: «Change» takes the path of a post without an origin. Neither the origin's room nor a marker. */
    NotThread,

    /** The origin's room is a DM with one of the person's agents, but its root wasn't at hand: it opens with no marker. */
    RootNotAtHand,
}

/** What a post may be granted (W9 § 3.2): the SDK's `SpiralPostCapability`, one for one. Its name on the wire is the SDK's. */
enum class SpiralAppCapability {
    AppContextRead,
    MembersBasicRead,
    StateSharedRead,
    StateSharedWrite,
    StatePrivateRead,
    StatePrivateWrite,
    TimeRead,
    UiHaptic,
    UiExpand,
}

/** Whether this build runs a post. */
sealed interface SpiralMountVerdict {
    /**
     * Run it, granted all it asked for, on [runtime] (the manifest's, a blank one already `1`): what the frame is told it runs on.
     *
     * @property granted by the SDK's wire name, in the order first asked.
     * @property runtime the runtime the frame is told it runs on.
     */
    data class Mount(val granted: Map<String, SpiralAppCapability>, val runtime: String) : SpiralMountVerdict

    /** The event or the manifest was written for a runtime this build doesn't carry. */
    data object NeedsNewerApp : SpiralMountVerdict

    /** The manifest can't run as it asks. */
    data class Refused(val reason: SpiralMountRefusal) : SpiralMountVerdict
}

enum class SpiralMountRefusal {
    NoRuntime,
    NoAppId,
    NoCapabilities,
    NotGranted,
}

/**
 * What a post says besides where its bytes are (W9 § 1.1), as the SDK's `InteractivePostContent` carries it.
 *
 * @property body what other clients show.
 * @property title the card's title.
 * @property appId `tpl-<id>` for a catalogue template.
 * @property runtime the runtime it was written for.
 * @property aspect `w:h`.
 * @property stateChannel the channel its shared state is kept under.
 * @property sha256 lowercase hex of the packed container.
 */
data class SpiralPostContent(
    val body: String,
    val title: String,
    val appId: String,
    val runtime: String,
    val aspect: String,
    val stateChannel: String,
    val sha256: String,
) {
    // The title and the body are what people wrote: kept out of logs
    override fun toString(): String = "SpiralPostContent($appId, runtime=$runtime)"
}

/**
 * @property packed the container, whose digest is [post]'s `sha256`.
 * @property post what publishes it.
 */
class SpiralPackedPost(val packed: ByteArray, val post: SpiralPostContent) {
    override fun toString(): String = "SpiralPackedPost(${packed.size} bytes)"
}

/** Why a template isn't packed: nothing was uploaded. */
sealed interface SpiralPackRefusal {
    data object ManifestTooLarge : SpiralPackRefusal

    data object ManifestUnreadable : SpiralPackRefusal

    data object EntryNotNamed : SpiralPackRefusal

    data object SourceNotUtf8 : SpiralPackRefusal

    /** Past what any reader opens. */
    data class TooLarge(val byteCount: Long) : SpiralPackRefusal
}

class SpiralPackRefusedException(val refusal: SpiralPackRefusal) : Exception("The SDK refused to pack a template: $refusal")

/** The post a generation thread now edits: its room and event, and the room's name when the marker was written (empty when none). */
data class SpiralLivePostMarker(val roomId: String, val eventId: String, val roomName: String)

/** What a client did to the post a marker names. */
enum class SpiralLivePostAction {
    Published,
    Updated,
    Editing,
}
