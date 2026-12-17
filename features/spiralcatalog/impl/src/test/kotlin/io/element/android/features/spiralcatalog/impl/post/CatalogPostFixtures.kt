/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import io.element.android.features.spiralpost.api.SpiralAppPublishException
import io.element.android.features.spiralpost.api.SpiralAppPublisher
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostRawSend
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralRefusalSends
import io.element.android.features.spiralpost.api.SpiralSendNotNowException
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppManifest
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostEditRefusal
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// The posts crate's answers for packing a catalogue template, from W9-post-artifact-vectors.json (SDK c5a8bf86b), group «template»:
// «a catalogue template packs as its post names it» (its manifest and module, the post it names; body == title, as the vector's note
// says) and «a template one byte past 2 MiB is refused before any upload». A fake hands them back as the SDK's answers; nothing here is a
// rule.

const val DICE_MANIFEST = """{"app_id":"tpl-dice","runtime":"1.1","entry":"app.js","aspect":"1:1","state_channel":"matrix",""" +
    """"capabilities":["ui.haptic"],"limits":{"max_state_bytes":16384}}"""
const val DICE_MODULE = """import{jsx as e}from"react/jsx-runtime";export default function App(){return e("div",{})}"""
const val DICE_SHA256 = "e495fbe88dd907aa78c7c5fbb02f0b6cce1b10351a7dbfb805ada86d5f1ab799"

/** The vector's post, published under [title] (the vector's own is «Кубик»; body and title are the title given). */
fun dicePost(title: String) = SpiralPostContent(
    body = title,
    title = title,
    appId = "tpl-dice",
    runtime = "1.1",
    aspect = "1:1",
    stateChannel = "matrix",
    sha256 = DICE_SHA256,
)

/** «A template one byte past 2 MiB is refused before any upload»: `too_large`, byte_count 2097153. */
const val ONE_BYTE_PAST_2_MIB = 2_097_153L

/** A stand-in module for a template no vector packs: the bytes and digest are the test's, only to follow them through. */
fun moduleOf(item: SpiralCatalogItem) = "export default function App(){} // ${item.id}"

fun manifestOf(item: SpiralCatalogItem) = """{"app_id":"tpl-${item.id}","runtime":"${item.runtime}","entry":"app.js","capabilities":[]}"""

fun sourceOf(item: SpiralCatalogItem) = "export default function App() { return <div/> } // ${item.id}"

fun digestOf(item: SpiralCatalogItem) = "sha-${item.id}"

fun packedOf(item: SpiralCatalogItem) = SpiralPackedPost(
    packed = "packed ${item.id}".encodeToByteArray(),
    post = SpiralPostContent(
        body = item.title,
        title = item.title,
        appId = "tpl-${item.id}",
        runtime = item.runtime,
        aspect = item.aspect,
        stateChannel = "matrix",
        sha256 = digestOf(item),
    ),
)

fun artifactOf(digest: String, appId: String) = SpiralAppArtifact(
    digest = digest,
    manifest = SpiralAppManifest(
        json = "{}",
        entry = "app.js",
        appId = appId,
        runtime = "1.2",
        capabilities = emptyList(),
        aspect = "1:1",
        stateChannel = "matrix",
        maxStateBytes = 16_384,
        origin = null,
    ),
    source = "export{}".encodeToByteArray(),
    isCompiled = true,
)

/** Records every hand-off. */
class RecordingHandOffs : SpiralCatalogHandOffs {
    val threads = mutableListOf<Pair<UserId, SpiralThreadOpeners>>()
    val published = mutableListOf<String>()
    var agentsShown = 0

    override fun startThread(agent: UserId, openers: SpiralThreadOpeners) {
        threads += agent to openers
    }

    override fun published(roomName: String, postId: EventId) {
        published += roomName
    }

    override fun showAgents() {
        agentsShown++
    }
}

/** A template's files as the test gives them; none for a template it doesn't name. */
class FakeSpiralCatalogTemplateFiles(
    private val filesResult: suspend (SpiralCatalogItem) -> SpiralCatalogTemplate? = { SpiralCatalogTemplate(manifestOf(it), moduleOf(it)) },
    private val sourceResult: suspend (SpiralCatalogItem) -> String? = { sourceOf(it) },
    /** Why the files can't be had, past [filesResult]'s none (a file that didn't come). */
    private val fetchResult: suspend (SpiralCatalogItem) -> SpiralCatalogTemplateFetch = { item ->
        filesResult(item)?.let(SpiralCatalogTemplateFetch::Fetched) ?: SpiralCatalogTemplateFetch.Unavailable
    },
) : SpiralCatalogTemplateFiles {
    override suspend fun files(item: SpiralCatalogItem) = fetchResult(item)

    override suspend fun source(item: SpiralCatalogItem) = sourceResult(item)
}

data class TemplatePublish(val manifestJson: String, val module: String, val title: String, val roomId: RoomId)

/**
 * I5's publisher, which only publishes templates from the catalogue. It sends the template through the raw send it is given, as I5's
 * chain does, and records it in [sends]: a page that passes none (bypassing the room's resolve sheet) fails to send here.
 */
class FakeSpiralAppPublisher(
    private val publishTemplateResult: suspend (TemplatePublish) -> Result<EventId> = { Result.success(EventId("\$post")) },
) : SpiralAppPublisher {
    val templates = mutableListOf<TemplatePublish>()
    val sends = mutableListOf<SpiralPostRawSend?>()

    override suspend fun publish(packed: ByteArray, post: SpiralPostContent, room: BaseRoom, send: SpiralPostRawSend?): Result<EventId> =
        error("The catalogue publishes templates only")

    override suspend fun publishTemplate(manifestJson: String, module: String, title: String, room: BaseRoom, send: SpiralPostRawSend?): Result<EventId> {
        val call = TemplatePublish(manifestJson, module, title, room.roomId)
        templates += call
        sends += send
        val sent = send?.send(manifestJson) ?: return Result.failure(SpiralAppPublishException.Send(IllegalStateException("No raw send")))
        return sent.fold(
            onSuccess = { publishTemplateResult(call) },
            onFailure = { Result.failure(SpiralAppPublishException.Send(it)) },
        )
    }

    override suspend fun update(packed: ByteArray, post: SpiralPostContent, room: BaseRoom, eventId: EventId, send: SpiralPostRawSend?): Result<EventId> =
        error("The catalogue never updates a post (${SpiralPostEditRefusal.NotEditable})")
}

/**
 * The room's raw sends as the catalogue gets them: each send is refused once with [refusal], when there is one, and the sheet asked about
 * it, as I5's chain asks it; «Not now» fails the send with [SpiralSendNotNowException], «Send anyway» sends.
 */
class FakeSpiralRefusalSends(var refusal: SpiralRawSendException? = null) : SpiralRefusalSends {
    var sent = 0

    override fun rawSend(room: BaseRoom, sheet: SpiralSendRefusalSheet) = SpiralPostRawSend {
        val refused = refusal
        if (refused != null) {
            when (sheet.ask(refused, room)) {
                SpiralRefusalAnswer.SendAnyway, SpiralRefusalAnswer.TryAgain -> Unit
                SpiralRefusalAnswer.NotNow, SpiralRefusalAnswer.NotShown -> return@SpiralPostRawSend Result.failure(SpiralSendNotNowException())
            }
        }
        sent++
        Result.success(EventId("\$sent"))
    }
}

/** A resolve sheet the test answers: each [ask] waits for [answer]. */
class FakeSpiralSendRefusalSheet : SpiralSendRefusalSheet {
    val asked = mutableListOf<SpiralRawSendException>()
    private val answers = Channel<SpiralRefusalAnswer>(Channel.UNLIMITED)

    fun answer(answer: SpiralRefusalAnswer) {
        answers.trySend(answer)
    }

    override suspend fun ask(refusal: SpiralRawSendException, room: BaseRoom): SpiralRefusalAnswer {
        asked += refusal
        return answers.receive()
    }
}

const val FAKE_POST_TAG = "fake-live-post"

/** A post timeline that runs nothing: it records which posts a screen asked to run, covers and closes, and draws a plain box. */
class FakeSpiralPostTimeline : SpiralPostTimeline {
    val composed = mutableListOf<SpiralPostRef>()
    val covered = mutableListOf<Boolean>()
    var closed = 0

    /** What the box's cover is told: a post that gave up starting is a card with no failure (I6b's preview rule). */
    var cover = SpiralPostCover()

    /**
     * Whether the post's page claims every gesture, as a page that handles a drag itself does: the post host asks the views above not to
     * intercept it (`SpiralPostTouchRoot`, the row's `claim`), which Compose's view interop meets by consuming the pointer's moves.
     */
    var claimsGestures = false

    @Composable
    override fun Post(post: SpiralPostRef, modifier: Modifier, onLongClick: (() -> Unit)?, cover: @Composable (SpiralPostCover) -> Unit) {
        composed += post
        val claims = if (claimsGestures) Modifier.pointerInput(Unit) { claimEveryMove() } else Modifier
        Box(modifier.testTag(FAKE_POST_TAG).then(claims)) { cover(this@FakeSpiralPostTimeline.cover) }
    }

    private suspend fun PointerInputScope.claimEveryMove() = awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        do {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }

    override fun expand(post: SpiralPostRef) = Unit

    @Composable
    override fun Viewer(over: @Composable () -> Unit) = over()

    override val isViewerOpen: StateFlow<Boolean> = MutableStateFlow(false)

    override fun tapToOpen(post: SpiralPostRef) = Unit

    override fun retry(post: SpiralPostRef) = Unit

    override fun setCovered(covered: Boolean) {
        this.covered += covered
    }

    override fun close() {
        closed++
    }
}
