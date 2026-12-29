/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.test

import io.element.android.features.spiralpost.api.SpiralChangeRequest
import io.element.android.features.spiralpost.api.SpiralChangeStart
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.features.spiralpost.api.SpiralDraftOutcome
import io.element.android.features.spiralpost.api.SpiralDraftPublishing
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.api.SpiralDraftVerdicts
import io.element.android.features.spiralpost.api.SpiralPostThreadStarter
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.posts.SpiralLivePostMarker
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostAgentDm
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPublishDestination
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftCode

class FakeSpiralDraftVerdicts(
    private val verdictResult: suspend (SpiralDraft) -> SpiralDraftVerdict = { error("Not expected") },
    private val codeResult: suspend (SpiralDraft) -> String? = { (it.code as? InteractiveDraftCode.Inline)?.source },
) : SpiralDraftVerdicts {
    override suspend fun verdict(draft: SpiralDraft) = verdictResult(draft)

    override suspend fun code(draft: SpiralDraft) = codeResult(draft)
}

class FakeSpiralDraftPublishing(
    private val livePostResult: suspend (SpiralDraft) -> Result<SpiralLivePostMarker?> = { error("Not expected") },
    // The crate's answer, faked: the live post updates, a new post goes to the draft's target
    private val destinationResult: (SpiralDraft, SpiralLivePostMarker?, String?) -> Result<SpiralPublishDestination> = { draft, live, publishRoomId ->
        Result.success(SpiralPublishDestination(update = live, publishRoomId = publishRoomId ?: draft.targetRoomId ?: "!here:server.org"))
    },
    private val publishResult: suspend (SpiralDraft, SpiralPublishDestination, Boolean, SpiralSendRefusalSheet?) -> SpiralDraftOutcome =
        { _, _, _, _ -> error("Not expected") },
) : SpiralDraftPublishing {
    override suspend fun livePost(draft: SpiralDraft, thread: BaseRoom) = livePostResult(draft)

    override fun destination(draft: SpiralDraft, thread: BaseRoom, livePost: SpiralLivePostMarker?, publishRoomId: String?) =
        destinationResult(draft, livePost, publishRoomId)

    override suspend fun publish(
        draft: SpiralDraft,
        sendable: SpiralDraftVerdict.Sendable,
        thread: BaseRoom,
        destination: SpiralPublishDestination,
        asNew: Boolean,
        sheet: SpiralSendRefusalSheet?,
    ) = publishResult(draft, destination, asNew, sheet)
}

class FakeSpiralPostThreadStarter(
    private val startResult: suspend (UserId, SpiralThreadOpeners) -> SpiralThreadStart = { _, _ -> error("Not expected") },
    private val changeResult: suspend (
        SpiralChangeRequest,
        suspend () -> Result<List<UserId>>,
        suspend () -> Result<List<SpiralPostAgentDm>>,
    ) -> SpiralChangeStart = { _, _, _ -> error("Not expected") },
) : SpiralPostThreadStarter {
    override suspend fun start(
        agent: UserId,
        room: BaseRoom,
        openers: SpiralThreadOpeners,
        sheet: SpiralSendRefusalSheet?,
    ) = startResult(agent, openers)

    override suspend fun change(
        post: SpiralChangeRequest,
        room: BaseRoom,
        personalAgents: suspend () -> Result<List<UserId>>,
        agentDms: suspend () -> Result<List<SpiralPostAgentDm>>,
        sheet: SpiralSendRefusalSheet?,
    ) = changeResult(post, personalAgents, agentDms)
}

/** A draft of a post, in a thread, from this server's assistant. */
fun aSpiralDraft(
    eventId: EventId = EventId("\$draft"),
    threadRoot: EventId = EventId("\$root"),
    sender: UserId = UserId("@assistant-owner:server.org"),
    targetRoomId: String? = "!group:server.org",
    sha256: String = "aa",
    code: InteractiveDraftCode = InteractiveDraftCode.Inline(manifestJson = """{"app_id":"gen-1"}""", source = "export default function App() { return null }"),
) = SpiralDraft(
    eventId = eventId,
    threadRoot = threadRoot,
    sender = sender,
    title = "Poll",
    aspect = "1:1",
    code = code,
    sha256 = sha256,
    targetRoomId = targetRoomId,
    version = 2,
)
