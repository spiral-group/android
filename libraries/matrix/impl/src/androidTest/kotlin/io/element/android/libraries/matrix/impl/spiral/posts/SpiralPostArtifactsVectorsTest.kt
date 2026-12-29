/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.posts

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppCapability
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppManifest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeCode
import io.element.android.libraries.matrix.api.spiral.posts.SpiralBridgeRequest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralDraftPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralHapticStrength
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostAction
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralMountVerdict
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContentException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContentRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.matrix.api.spiral.posts.SpiralRequestMember
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralSeedRefusedException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.spiralPostArtifactMaxBytes
import org.matrix.rustcomponents.sdk.spiralPostCapabilities
import org.matrix.rustcomponents.sdk.spiralPostCapabilityName
import org.matrix.rustcomponents.sdk.spiralPostChangeWordingMaxBytes
import org.matrix.rustcomponents.sdk.spiralPostContentMaxBytes
import org.matrix.rustcomponents.sdk.spiralPostGrant
import org.matrix.rustcomponents.sdk.spiralPostManifest
import org.matrix.rustcomponents.sdk.spiralPostPack
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.matrix.rustcomponents.sdk.SpiralPackRefusal as RustSpiralPackRefusal

/**
 * Every section of W9-post-artifact-vectors.json, run on a device through Android's mapping of the SDK's posts crate
 * ([RustSpiralPostArtifacts]): the same file the crate runs in `cargo test` (crates/spiral-app-artifact/tests/vectors.rs, and the FFI's
 * own content test). Each section takes the crate test's route. Where the app maps nothing the case goes straight through the FFI, and
 * the test says which:
 * - `pack`: `spiralPostPack` (the app packs only templates); a manifest or mount case's container is packed the same way, then opened
 *   through the app's mapping.
 * - `manifest`'s read from text: `spiralPostManifest`; the fields through the app's mapping of the opened container.
 * - `grant`: `spiralPostGrant`; a list that holds anything but strings through `spiralPostManifest`, whose capabilities are then null.
 * - the bridge's (P5): through [RustSpiralPostBridge], the app's mapping, so a case also proves what the app hands the shell.
 */
@RunWith(AndroidJUnit4::class)
class SpiralPostArtifactsVectorsTest {
    private val sdk = RustSpiralPostArtifacts()
    private val bridge = RustSpiralPostBridge()

    private val vectors: JsonObject by lazy {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open(VECTORS).use { it.readBytes() }
        assertThat(sha256(bytes)).isEqualTo(VECTORS_SHA256)
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }

    private val capabilityNames by lazy { vectors.getValue("capability_names").jsonArray.map { it.jsonPrimitive.content } }

    // Section by section: every failure of a section, then the count
    private fun each(section: String, count: Int, check: (JsonObject) -> Unit) {
        val cases = vectors.getValue(section).jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(count)
        val failures = cases.mapNotNull { case ->
            try {
                check(case)
                null
            } catch (e: AssertionError) {
                "${case["name"]}: ${e.message}"
            }
        }
        assertWithMessage(section).that(failures).isEmpty()
    }

    /**
     * The sections this app maps nothing of yet, counted so a change of theirs is seen: `is_post` (the crate's own since P3b) and
     * `live_post_newest`, the rule of the room's read of a thread's newest marker (`Room.spiralPostLivePost`, spiral.21): it reads the
     * server, the crate runs the cases, and the app has no pure route to it. The catalogue's run in SpiralCatalogVectorsTest.
     */
    @Test
    fun theSectionsLeftToOtherLanesAreCounted() {
        val counts = mapOf(
            "is_post" to 69,
            "live_post_newest" to 26,
        )
        counts.forEach { (section, count) -> assertWithMessage(section).that(vectors.getValue(section).jsonArray).hasSize(count) }
    }

    @Test
    fun theListsAndLimitsAreTheVectors() {
        val limits = vectors.getValue("limits").jsonObject
        assertThat(spiralPostArtifactMaxBytes().toLong()).isEqualTo(limits.getValue("max_artifact_bytes").jsonPrimitive.long)
        assertThat(spiralPostContentMaxBytes().toLong()).isEqualTo(limits.getValue("max_post_content_bytes").jsonPrimitive.long)
        assertThat(spiralPostChangeWordingMaxBytes().toLong()).isEqualTo(limits.getValue("max_change_wording_bytes").jsonPrimitive.long)
        assertThat(spiralPostCapabilities().map(::spiralPostCapabilityName)).containsExactlyElementsIn(capabilityNames).inOrder()
        // The app's own type, one for one with the SDK's, in its order
        assertThat(SpiralAppCapability.entries).hasSize(capabilityNames.size)
        for (runtime in vectors.getValue("supported_runtimes").jsonArray) {
            assertWithMessage(runtime.toString()).that(sdk.isRuntimeSupported(runtime.jsonPrimitive.content)).isTrue()
        }
    }

    @Test
    fun containerVectors() = each("container", 170) { case ->
        val packed = packed(case)
        val claim = (case["claim"] ?: case.getValue("sha256")).jsonPrimitive.content
        val wanted = case.getValue("expect").jsonObject
        val opened = sdk.open(packed, claim)
        if (!wanted.getValue("opens").jsonPrimitive.boolean) {
            val refusal = when (val word = wanted.text("refused")) {
                "too_large" -> SpiralArtifactOpening.TooLarge(wanted.getValue("byte_count").jsonPrimitive.long)
                "not_a_container" -> SpiralArtifactOpening.Refused("not_a_container:${wanted.text("reason")}")
                else -> SpiralArtifactOpening.Refused(word)
            }
            assertThat(opened).isEqualTo(refusal)
            return@each
        }
        assertThat(opened).isInstanceOf(SpiralArtifactOpening.Opened::class.java)
        val artifact = (opened as SpiralArtifactOpening.Opened).artifact
        assertThat(artifact.digest).isEqualTo(case.text("sha256"))
        assertThat(artifact.manifest.json).isEqualTo(wanted.text("manifest"))
        assertThat(artifact.manifest.entry).isEqualTo(wanted.text("entry"))
        assertThat(artifact.isCompiled).isEqualTo(wanted.getValue("is_compiled").jsonPrimitive.boolean)
        assertThat(artifact.source.size.toLong()).isEqualTo(wanted.getValue("source_bytes").jsonPrimitive.long)
        assertThat(sha256(artifact.source)).isEqualTo(wanted.text("source_sha256"))
    }

    @Test
    fun packVectors() = each("pack", 39) { case ->
        val from = case["from"]?.jsonPrimitive?.content
        if (from != null) {
            val container = vectors.getValue("container").jsonArray.map { it.jsonObject }.single { it.text("name") == from }
            val packed = packed(container)
            val artifact = (sdk.open(packed, sha256(packed)) as SpiralArtifactOpening.Opened).artifact
            assertThat(spiralPostPack(artifact.manifest.json, artifact.manifest.entry, artifact.source)).isEqualTo(packed)
            return@each
        }
        val wanted = case.getValue("expect").jsonObject
        val (manifest, entry, source) = Triple(case.text("manifest"), case.text("entry"), bytes(case.getValue("source")))
        val packed = runCatchingPack { spiralPostPack(manifest, entry, source) }
        if (!wanted.getValue("packs").jsonPrimitive.boolean) {
            assertThat(packed.exceptionOrNull()?.let { (it as RustSpiralPackRefusal).map() }).isEqualTo(packRefusal(wanted))
            return@each
        }
        val bytes = packed.getOrThrow()
        assertThat(bytes.size.toLong()).isEqualTo(wanted.getValue("bytes").jsonPrimitive.long)
        assertThat(sdk.digest(bytes)).isEqualTo(wanted.text("sha256"))
        wanted["packed"]?.let { assertThat(bytes).isEqualTo(bytes(it)) }
        // What is packed opens, as it was given
        val artifact = (sdk.open(bytes, sdk.digest(bytes)) as SpiralArtifactOpening.Opened).artifact
        assertThat(artifact.manifest.json).isEqualTo(manifest)
        assertThat(artifact.manifest.entry).isEqualTo(entry)
        assertThat(artifact.source).isEqualTo(source)
    }

    @Test
    fun manifestVectors() = each("manifest", 42) { case ->
        val text = case.text("manifest")
        val wanted = case.getValue("expect").jsonObject
        if (!wanted.getValue("readable").jsonPrimitive.boolean) {
            assertThat(spiralPostManifest(text)).isNull()
            assertThat(runCatchingPack { spiralPostPack(text, "app.jsx", ByteArray(0)) }.isFailure).isTrue()
            return@each
        }
        val manifest = manifestOf(case)
        assertWithMessage("read from text").that(spiralPostManifest(text)?.json).isEqualTo(manifest.json)
        assertThat(manifest.appId).isEqualTo(wanted.textOrNull("app_id"))
        assertThat(manifest.runtime).isEqualTo(wanted.textOrNull("runtime"))
        assertThat(manifest.capabilities).isEqualTo(wanted.strings("capabilities"))
        assertThat(manifest.aspect).isEqualTo(wanted.text("aspect"))
        assertThat(manifest.stateChannel).isEqualTo(wanted.text("state_channel"))
        assertThat(manifest.maxStateBytes).isEqualTo(wanted.getValue("max_state_bytes").jsonPrimitive.long)
        val origin = wanted.getValue("origin")
        if (origin is JsonNull) {
            assertThat(manifest.origin).isNull()
        } else {
            assertThat(manifest.origin?.roomId).isEqualTo(origin.jsonObject.text("room_id"))
            assertThat(manifest.origin?.threadRootEventId).isEqualTo(origin.jsonObject.text("thread_root"))
        }
    }

    @Test
    fun grantVectors() = each("grant", 27) { case ->
        val requested = case.getValue("requested").jsonArray
        val wanted = case.getValue("expect").jsonObject.strings("granted")
        if (!requested.all { it is JsonPrimitive && it.isString }) {
            // A manifest's capabilities that are no list of strings
            val read = spiralPostManifest("""{"entry":"app.jsx","capabilities":$requested}""")
            assertThat(read).isNotNull()
            assertThat(read?.capabilities).isNull()
            assertThat(wanted).isNull()
            return@each
        }
        assertThat(spiralPostGrant(requested.map { it.jsonPrimitive.content })?.map(::spiralPostCapabilityName)).isEqualTo(wanted)
    }

    @Test
    fun runtimeVectors() = each("runtime", 19) { case ->
        assertThat(sdk.isRuntimeSupported(case.text("runtime"))).isEqualTo(case.getValue("expect").jsonObject.getValue("supported").jsonPrimitive.boolean)
    }

    @Test
    fun aspectVectors() = each("aspect", 30) { case ->
        assertThat(sdk.displayAspect(case.text("aspect"))).isEqualTo(case.getValue("expect").jsonObject.getValue("ratio").jsonPrimitive.double)
    }

    @Test
    fun mountVectors() = each("mount", 37) { case ->
        val verdict = sdk.mountVerdict(case.text("event_runtime"), manifestOf(case))
        val wanted = case.getValue("expect").jsonObject
        val expected = when (val word = wanted.text("verdict")) {
            "mount" -> SpiralMountVerdict.Mount(
                granted = wanted.strings("granted")!!.associateWith { SpiralAppCapability.entries[capabilityNames.indexOf(it)] },
                runtime = wanted.text("runtime"),
            )
            "needs_newer_app" -> SpiralMountVerdict.NeedsNewerApp
            "refused" -> SpiralMountVerdict.Refused(
                when (val reason = wanted.text("reason")) {
                    "no_runtime" -> SpiralMountRefusal.NoRuntime
                    "no_app_id" -> SpiralMountRefusal.NoAppId
                    "no_capabilities" -> SpiralMountRefusal.NoCapabilities
                    "not_granted" -> SpiralMountRefusal.NotGranted
                    else -> error("not a reason: $reason")
                }
            )
            else -> error("not a verdict: $word")
        }
        assertThat(verdict).isEqualTo(expected)
        // In the order first asked
        if (verdict is SpiralMountVerdict.Mount) assertThat(verdict.granted.keys.toList()).isEqualTo(wanted.strings("granted"))
    }

    @Test
    fun templateVectors() = each("template", 35) { case ->
        val manifest = case.text("manifest")
        val module = textOf(case.getValue("module"))
        val wanted = case.getValue("expect").jsonObject
        val template = sdk.packTemplate(manifest, module, case.text("title"))
        if (!wanted.getValue("packs").jsonPrimitive.boolean) {
            assertThat((template.exceptionOrNull() as? SpiralPackRefusedException)?.refusal).isEqualTo(packRefusal(wanted))
            return@each
        }
        val packed = template.getOrThrow()
        assertThat(packed.packed.size.toLong()).isEqualTo(wanted.getValue("bytes").jsonPrimitive.long)
        assertThat(packed.post.sha256).isEqualTo(wanted.text("sha256"))
        // The digest the publisher names is the SDK's digest of the bytes it uploads
        assertThat(sdk.digest(packed.packed)).isEqualTo(packed.post.sha256)
        wanted["packed"]?.let { assertThat(packed.packed).isEqualTo(bytes(it)) }
        val post = wanted.getValue("post").jsonObject
        assertThat(packed.post).isEqualTo(
            SpiralPostContent(
                body = post.text("body"),
                title = post.text("title"),
                appId = post.text("app_id"),
                runtime = post.text("runtime"),
                aspect = post.text("aspect"),
                stateChannel = post.text("state_channel"),
                sha256 = post.text("sha256"),
            )
        )
        assertThat(post["url"] ?: JsonNull).isEqualTo(JsonNull)
        assertThat(post["file_json"] ?: JsonNull).isEqualTo(JsonNull)
        // What is packed opens, as it was given
        val artifact = (sdk.open(packed.packed, packed.post.sha256) as SpiralArtifactOpening.Opened).artifact
        assertThat(artifact.manifest.json).isEqualTo(manifest)
        assertThat(artifact.source).isEqualTo(module.encodeToByteArray())
    }

    @Test
    fun contentVectors() = each("content", 25) { case ->
        case["from_template"]?.jsonPrimitive?.content?.let { from ->
            val template = vectors.getValue("template").jsonArray.map { it.jsonObject }.single { it.text("name") == from }
            assertThat(case.getValue("post")).isEqualTo(template.getValue("expect").jsonObject.getValue("post"))
        }
        val post = case.getValue("post").jsonObject
        val content = SpiralPostContent(
            body = post.text("body"),
            title = post.text("title"),
            appId = post.text("app_id"),
            runtime = post.text("runtime"),
            aspect = post.text("aspect"),
            stateChannel = post.text("state_channel"),
            sha256 = post.text("sha256"),
        )
        val built = sdk.postContent(content, case.text("file_json"))
        val checked = sdk.postContentCheck(content)
        val wanted = case.getValue("expect").jsonObject
        if (wanted.getValue("content") is JsonNull) {
            val refusal = (built.exceptionOrNull() as SpiralPostContentException).refusal
            // The vectors have one case past the bound; every other refused one is no post
            val isPastTheBound = case.text("name").contains("max_post_content_bytes")
            assertThat(refusal).isEqualTo(if (isPastTheBound) SpiralPostContentRefusal.TooLarge else SpiralPostContentRefusal.NotAPost)
            // Before the upload the file isn't known: the check says the same, or nothing yet
            checked.onFailure { assertThat((it as SpiralPostContentException).refusal).isEqualTo(refusal) }
            return@each
        }
        assertThat(checked.isSuccess).isTrue()
        val text = built.getOrThrow()
        assertThat(text).isEqualTo(wanted.text("text"))
        assertThat(Json.parseToJsonElement(text)).isEqualTo(wanted.getValue("content"))
    }

    @Test
    fun markerVectors() = each("marker", 28) { case ->
        val marker = sdk.livePostMarker(textOf(case.getValue("event")), UserId(case.text("own_user_id")))
        assertThat(marker).isEqualTo(markerOf(case.getValue("expect").jsonObject.getValue("marker")))
    }

    @Test
    fun markerContentVectors() = each("marker_content", 4) { case ->
        val marker = markerOf(case.getValue("marker"))!!
        val action = when (val word = case.text("action")) {
            "published" -> SpiralLivePostAction.Published
            "updated" -> SpiralLivePostAction.Updated
            "editing" -> SpiralLivePostAction.Editing
            else -> error("not an action: $word")
        }
        val text = sdk.livePostMarkerContent(marker, action, case.text("body"), case.text("thread_root"))
        val wanted = case.getValue("expect").jsonObject
        assertThat(text).isEqualTo(wanted.text("text"))
        assertThat(Json.parseToJsonElement(text)).isEqualTo(wanted.getValue("content"))
        // Read back inside an event its writer sent
        val event = """{"type":"m.room.message","sender":"@w:x","content":$text}"""
        assertThat(sdk.livePostMarker(event, UserId("@w:x"))).isEqualTo(marker)
    }

    @Test
    fun publishDestinationVectors() = each("publish_destination", 23) { case ->
        val destination = sdk.publishDestination(
            hereRoomId = case.text("here_room_id"),
            livePost = markerOf(case.getValue("live_post")),
            publishRoomId = case.textOrNull("publish_room_id"),
            draftTargetRoomId = case.textOrNull("draft_target_room_id"),
            draftSender = case.text("draft_sender"),
            ownUserId = case.text("own_user_id"),
        )
        val wanted = case.getValue("expect").jsonObject
        assertThat(destination).isEqualTo(SpiralPublishDestination(markerOf(wanted.getValue("update")), wanted.text("publish_room_id")))
    }

    @Test
    fun requestContentVectors() = each("request_content", 25) { case ->
        val text = sdk.requestContent(
            body = case.text("body"),
            targetRoomId = case.text("target_room_id"),
            targetRoomName = case.text("target_room_name"),
            members = case.getValue("members").jsonArray.map { it.jsonObject }.map { SpiralRequestMember(it.text("user_id"), it.text("name")) },
            language = case.text("language"),
            ownUserId = case.text("own_user_id"),
        )
        val wanted = case.getValue("expect").jsonObject
        contentAnswer(text, wanted)
        // A large case is read by how many members Rust wrote and who came first (the requester, when among them)
        if ("members_written" in wanted) {
            val written = Json.parseToJsonElement(text!!).jsonObject.getValue("com.spiral.interactive").jsonObject.getValue("members").jsonArray
            assertThat(written.size.toLong()).isEqualTo(wanted.getValue("members_written").jsonPrimitive.long)
            assertThat(written.firstOrNull()?.jsonObject?.text("user_id")).isEqualTo(wanted.textOrNull("first_user_id"))
        }
    }

    @Test
    fun seedContentVectors() = each("seed_content", 85) { case ->
        val text = sdk.seedContent(
            threadRoot = case.text("thread_root"),
            inReplyTo = case.text("in_reply_to"),
            body = case.text("body"),
            title = textOf(case.getValue("title")),
            aspect = case.text("aspect"),
            sha256 = case.text("sha256"),
            fileJson = textOf(case.getValue("file_json")),
            ownServer = case.text("own_server"),
            asks = case.textOrNull("asks"),
        )
        val ceiling = vectors.getValue("limits").jsonObject.getValue("max_post_content_bytes").jsonPrimitive.int
        if (text != null) assertWithMessage("within the ceiling").that(text.encodeToByteArray().size).isAtMost(ceiling)
        contentAnswer(text, case.getValue("expect").jsonObject)
    }

    @Test
    fun seedCheckVectors() = each("seed_check", 12) { case ->
        val refusal = sdk.seedCheck(
            body = case.text("body"),
            title = textOf(case.getValue("title")),
            aspect = case.text("aspect"),
            asks = case.textOrNull("asks"),
        )
        assertThat(refusal).isEqualTo(seedRefusalOf(case.getValue("expect").jsonObject))
    }

    @Test
    fun seedPackVectors() = each("seed_pack", 14) { case ->
        val expect = case.getValue("expect").jsonObject
        val packed = sdk.seedPack(textOf(case.getValue("source")))
        if ("refusal" in expect) {
            assertThat((packed.exceptionOrNull() as? SpiralSeedRefusedException)?.refusal).isEqualTo(seedRefusalOf(expect))
        } else {
            val seed = packed.getOrThrow()
            assertThat(seed.packed.size.toLong()).isEqualTo(expect.getValue("bytes").jsonPrimitive.long)
            assertThat(seed.sha256).isEqualTo(expect.text("sha256"))
            assertThat(sha256(seed.packed)).isEqualTo(expect.text("sha256"))
            expect.textOrNull("packed")?.let { assertThat(seed.packed.decodeToString()).isEqualTo(it) }
        }
    }

    @Test
    fun seedFileCheckVectors() = each("seed_file_check", 66) { case ->
        val refusal = sdk.seedFileCheck(textOf(case.getValue("file_json")), case.text("own_server"))
        assertThat(refusal).isEqualTo(seedRefusalOf(case.getValue("expect").jsonObject))
    }

    @Test
    fun draftPostVectors() = each("draft_post", 14) { case ->
        val packed = bytes(case.getValue("packed"))
        // A case names its claim when it isn't the container's own digest
        val post = sdk.postFromDraft(packed, case.textOrNull("claim") ?: case.text("sha256"), case.text("title"), "1:1")
        val expect = case.getValue("expect").jsonObject
        when (val refused = expect.textOrNull("refused")) {
            null -> {
                val wanted = expect.getValue("post").jsonObject
                val made = (post as SpiralDraftPost.Post).post
                assertThat(made.sha256).isEqualTo(wanted.text("sha256"))
                assertThat(made.appId).isEqualTo(wanted.text("app_id"))
                assertThat(made.runtime).isEqualTo(wanted.text("runtime"))
                assertThat(made.title).isEqualTo(wanted.text("title"))
            }
            "too_large" -> assertThat(post).isInstanceOf(SpiralDraftPost.TooLarge::class.java)
            "not_a_container" -> assertThat((post as SpiralDraftPost.Refused).reason).isEqualTo("not_a_container:${expect.text("reason")}")
            else -> assertThat((post as SpiralDraftPost.Refused).reason).isEqualTo(refused)
        }
    }

    /** A seed's refusal as the vectors name it; none for `ok`. */
    private fun seedRefusalOf(expect: JsonObject): SpiralSeedRefusal? = when (expect.textOrNull("refusal")) {
        null -> null.also { assertThat(expect.getValue("ok").jsonPrimitive.boolean).isTrue() }
        "no_code" -> SpiralSeedRefusal.NoCode
        "source_too_large" -> SpiralSeedRefusal.SourceTooLarge(expect.getValue("byte_count").jsonPrimitive.long)
        "too_large" -> SpiralSeedRefusal.TooLarge
        "bad_file" -> SpiralSeedRefusal.BadFile
        else -> error("not a refusal: $expect")
    }

    @Test
    fun theSeedBodyPrefixIsTheVectorsOwn() {
        val iosSeed = vectors.getValue("seed_content").jsonArray.first().jsonObject
        val body = iosSeed.getValue("expect").jsonObject.getValue("content").jsonObject.text("body")
        assertThat(body).isEqualTo(sdk.seedBodyPrefix() + iosSeed.text("body"))
    }

    @Test
    fun threadTextVectors() = each("thread_text", 18) { case ->
        val text = sdk.threadText(case.text("thread_root"), case.text("in_reply_to"), case.text("text"))
        contentAnswer(text, case.getValue("expect").jsonObject)
    }

    @Test
    fun requestRoomNameVectors() = each("request_room_name", 41) { case ->
        val name = sdk.requestRoomName(case.text("root_text"), case.strings("formats")!!)
        assertThat(name).isEqualTo(case.getValue("expect").jsonObject.textOrNull("name"))
    }

    /** Every name put into every shipped format, iOS's `%1$@` and Android's `%1$s`, reads back as itself; the empty name as none. */
    @Test
    fun requestRoomNameRoundTrip() {
        val section = vectors.getValue("request_room_name_round_trip").jsonObject
        val shipped = section.strings("formats")!!
        val names = section.strings("names")!!
        assertThat(shipped).hasSize(40)
        val android = shipped.map { it.replace("%1\$@", "%1\$s") }
        val failures = buildList {
            for ((formats, hole) in listOf(shipped to "%1\$@", android to "%1\$s")) {
                for (format in formats) {
                    for (name in names) {
                        val read = sdk.requestRoomName(format.replaceFirst(hole, name), formats)
                        if (read != name.ifEmpty { null }) add("$format with $name: read $read")
                    }
                }
            }
        }
        assertThat(failures).isEmpty()
    }

    // ---- P5: a post's bridge, through the app's mapping (RustSpiralPostBridge), every text from a post made well formed first

    @Test
    fun theBridgesStrengthsAndCodesAreTheAppsByName() {
        assertThat(vectors.getValue("haptic_strengths").jsonArray.map { it.jsonPrimitive.content })
            .containsExactlyElementsIn(SpiralHapticStrength.entries.map { it.name.lowercase() }).inOrder()
        assertThat(vectors.getValue("bridge_codes").jsonArray.map { it.jsonPrimitive.content })
            .containsExactlyElementsIn(SpiralBridgeCode.entries.map { it.name.lowercase() }).inOrder()
    }

    @Test
    fun aPostsRequestIsReadAsTheVectorsSay() = each("bridge_request", 108) { case ->
        val args = textOf(case.getValue("args"))
        case["args_bytes"]?.let { assertWithMessage("args bytes").that(args.encodeToByteArray().size).isEqualTo(it.jsonPrimitive.int) }
        val granted = case.strings("granted")!!.map { SpiralAppCapability.entries[capabilityNames.indexOf(it)] }
        val wanted = case.getValue("expect").jsonObject
        val request = bridge.request(case.text("method"), args, granted)
        when (val kind = wanted.textOrNull("request")) {
            null -> {
                assertThat(request).isEqualTo(SpiralBridgeRequest.Refused(wanted.text("reply")))
                assertThat(
                    wanted.text("reply")
                ).isEqualTo(bridge.failure(SpiralBridgeCode.valueOf(wanted.text("refused").capitalize()), wanted.text("message")))
            }
            "app_context" -> assertThat(request).isEqualTo(SpiralBridgeRequest.AppContext)
            "members" -> assertThat(request).isEqualTo(SpiralBridgeRequest.Members)
            "shared_read" -> assertThat(request).isEqualTo(SpiralBridgeRequest.SharedRead)
            "private_read" -> assertThat(request).isEqualTo(SpiralBridgeRequest.PrivateRead)
            "time" -> assertThat(request).isEqualTo(SpiralBridgeRequest.Time)
            "expand" -> assertThat(request).isEqualTo(SpiralBridgeRequest.Expand)
            "haptic" -> assertThat(request).isEqualTo(SpiralBridgeRequest.Haptic(SpiralHapticStrength.valueOf(wanted.text("strength").capitalize())))
            "shared_write" -> {
                val write = request as SpiralBridgeRequest.SharedWrite
                checkText("op", write.opJson, wanted)
                assertWithMessage("summary").that(write.summaryJson).isEqualTo(wanted.textOrNull("summary_json"))
            }
            "private_write" -> checkText("state", (request as SpiralBridgeRequest.PrivateWrite).stateJson, wanted)
            else -> error("not a request: $kind")
        }
    }

    @Test
    fun aReplyIsTheVectorsText() = each("bridge_reply", 22) { case ->
        val text = case.textOrNull("code")?.let { bridge.failure(SpiralBridgeCode.valueOf(it.capitalize()), case.text("message")) }
            ?: bridge.ok(case.textOrNull("data"))
        assertThat(text).isEqualTo(case.getValue("expect").jsonObject.text("text"))
    }

    @Test
    fun theTimeIsTheVectorsText() = each("bridge_time", 12) { case ->
        val text = bridge.time(case.getValue("wall_ms").jsonPrimitive.long, case.getValue("floor_ms").jsonPrimitive.long)
        assertThat(text).isEqualTo(case.getValue("expect").jsonObject.text("text"))
    }

    @Test
    fun anArtifactsDocumentAndPolicyAreTheVectors() = each("artifact_document", 22) { case ->
        val source = (case.getValue("source") as? JsonPrimitive)?.content?.encodeToByteArray() ?: bytes(case.getValue("source"))
        val document = bridge.artifactDocument(source, case.getValue("is_compiled").jsonPrimitive.boolean, case.text("origin"), case.text("shell_origin"))
        val wanted = case.getValue("expect").jsonObject
        checkText("html", document.html, wanted)
        assertWithMessage("csp").that(document.csp).isEqualTo(wanted.text("csp"))
    }

    @Test
    fun theShellsPolicyIsTheVectors() = each("shell_csp", 19) { case ->
        assertThat(bridge.shellPolicy(case.text("shell_origin"))).isEqualTo(case.getValue("expect").jsonObject.text("csp"))
    }

    /** [key]'s text, `<key>_json` exactly or its `<key>_json_bytes` and `<key>_json_sha256` (`html` the same way). */
    private fun checkText(key: String, text: String, wanted: JsonObject) {
        val name = if (key == "html") key else "${key}_json"
        val bytes = text.encodeToByteArray()
        if (name in wanted) {
            assertWithMessage(name).that(text).isEqualTo(wanted.text(name))
        } else {
            assertWithMessage("$name bytes").that(bytes.size.toLong()).isEqualTo(wanted.getValue("${name}_bytes").jsonPrimitive.long)
            assertWithMessage("$name sha256").that(sha256(bytes)).isEqualTo(wanted.text("${name}_sha256"))
        }
    }

    private fun String.capitalize() = replaceFirstChar { it.uppercase() }

    /** A writer's answer: none, a content past a size (its byte count and digest), or the exact text and its JSON. */
    private fun contentAnswer(text: String?, wanted: JsonObject) {
        if (wanted["content"] is JsonNull) {
            assertThat(text).isNull()
            return
        }
        assertWithMessage("refused").that(text).isNotNull()
        val bytes = text!!.encodeToByteArray()
        if ("bytes" in wanted) {
            assertThat(bytes.size.toLong()).isEqualTo(wanted.getValue("bytes").jsonPrimitive.long)
            assertThat(sha256(bytes)).isEqualTo(wanted.text("sha256"))
            return
        }
        assertThat(text).isEqualTo(wanted.text("text"))
        assertThat(Json.parseToJsonElement(text)).isEqualTo(wanted.getValue("content"))
    }

    /** The manifest of the case's `manifest` text, packed under its `entry` (or `app.jsx`) with no source, then opened by the app's mapping. */
    private fun manifestOf(case: JsonObject): SpiralAppManifest {
        val packed = spiralPostPack(case.text("manifest"), case.textOrNull("entry") ?: "app.jsx", ByteArray(0))
        val opened = sdk.open(packed, sdk.digest(packed))
        assertWithMessage("opened").that(opened).isInstanceOf(SpiralArtifactOpening.Opened::class.java)
        return (opened as SpiralArtifactOpening.Opened).artifact.manifest
    }

    private fun markerOf(value: JsonElement): SpiralLivePostMarker? = (value as? JsonObject)?.let {
        SpiralLivePostMarker(roomId = it.text("room_id"), eventId = it.text("event_id"), roomName = it.text("room_name"))
    }

    private fun packRefusal(wanted: JsonObject): SpiralPackRefusal = when (val word = wanted.text("refused")) {
        "manifest_too_large" -> SpiralPackRefusal.ManifestTooLarge
        "manifest_unreadable" -> SpiralPackRefusal.ManifestUnreadable
        "entry_not_named" -> SpiralPackRefusal.EntryNotNamed
        "source_not_utf8" -> SpiralPackRefusal.SourceNotUtf8
        "too_large" -> SpiralPackRefusal.TooLarge(wanted.getValue("byte_count").jsonPrimitive.long)
        else -> error("not a pack refusal: $word")
    }

    private fun RustSpiralPackRefusal.map(): SpiralPackRefusal = when (this) {
        is RustSpiralPackRefusal.ManifestTooLarge -> SpiralPackRefusal.ManifestTooLarge
        is RustSpiralPackRefusal.ManifestUnreadable -> SpiralPackRefusal.ManifestUnreadable
        is RustSpiralPackRefusal.EntryNotNamed -> SpiralPackRefusal.EntryNotNamed
        is RustSpiralPackRefusal.SourceNotUtf8 -> SpiralPackRefusal.SourceNotUtf8
        is RustSpiralPackRefusal.TooLarge -> SpiralPackRefusal.TooLarge(byteCount.toLong())
    }

    private inline fun runCatchingPack(block: () -> ByteArray): Result<ByteArray> = try {
        Result.success(block())
    } catch (refusal: RustSpiralPackRefusal) {
        Result.failure(refusal)
    }

    /** The case's bytes, checked against its own `bytes` and `sha256`. */
    private fun packed(case: JsonObject): ByteArray {
        val packed = bytes(case.getValue("packed"))
        assertWithMessage("byte count").that(packed.size.toLong()).isEqualTo(case.getValue("bytes").jsonPrimitive.long)
        assertWithMessage("sha256").that(sha256(packed)).isEqualTo(case.text("sha256"))
        return packed
    }

    /** A list of parts: text, hex, base64, or a text repeated `count` times. Anything else is an error, so no other JSON passes for bytes. */
    private fun bytes(parts: JsonElement): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts.jsonArray.map { it.jsonObject }) {
            when (part.keys) {
                setOf("text") -> out.write(part.text("text").encodeToByteArray())
                setOf("hex") -> out.write(part.text("hex").chunked(2).map { it.toInt(16).toByte() }.toByteArray())
                setOf("base64") -> out.write(Base64.decode(part.text("base64"), Base64.DEFAULT))
                setOf("repeat", "count") -> {
                    val unit = part.text("repeat").encodeToByteArray()
                    repeat(part.getValue("count").jsonPrimitive.int) { out.write(unit) }
                }
                else -> error("not a part: $part")
            }
        }
        return out.toByteArray()
    }

    /** The vectors' «text or parts»: a JSON string as it is, or its parts ([bytes]). A number, `null` or an object is an error, never its JSON. */
    private fun textOf(value: JsonElement): String {
        if (value !is JsonPrimitive) return bytes(value).decodeToString(throwOnInvalidSequence = true)
        check(value.isString) { "not a text: $value" }
        return value.content
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.textOrNull(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.strings(key: String) = (get(key) as? JsonArray)?.map { it.jsonPrimitive.content }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val VECTORS = "W9-post-artifact-vectors.json"

        // crates/spiral-app-artifact/tests/data/SHA256 of the SDK at spiral/main c5a8bf86b, which Kotlin SDK spiral.30 was built from
        const val VECTORS_SHA256 = "e67f80b4d1ccf4938e9cbbd048cbcbe551901a7ab8082806e04db1b865ab12a0"
    }
}
