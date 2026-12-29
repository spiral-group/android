/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.drafts

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralDraft
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.api.SpiralDraftVerdicts
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.media.SpiralArtifactFetchException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralDraftPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * [SpiralDraftVerdicts] (I6 § 2.5.5; 1.0.5 large posts, iOS `SpiralAppDraftFiles`). A draft in its event: the posts crate packs it
 * (`spiral_post_pack_template`, its manifest's text as given), then opens what it packed under the agent's claim (`spiral_post_open`). A
 * draft in a file: the SDK reads the file (`spiral_post_artifact_fetch`, bounded, and only on the session's own server: never another media
 * loader), opens those bytes under the claim, and makes the post that publishes them as they are (`spiral_post_from_draft`). The answers
 * are Rust's, in Rust's order (size before digest, R1); nothing is checked again here. Kept by event, claim and file, so a draft is read
 * and hashed once however often its card is drawn; an answer that may change (the SDK failed, the file couldn't be read now) is not kept.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultSpiralDraftVerdicts(
    private val client: MatrixClient,
    private val artifacts: SpiralPostArtifacts,
    private val dispatchers: CoroutineDispatchers,
) : SpiralDraftVerdicts {
    // The newest drafts' answers, by event, claim and file
    private val verdicts = object : LinkedHashMap<String, SpiralDraftVerdict>(MAX_KEPT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpiralDraftVerdict>?) = size > MAX_KEPT
    }

    override suspend fun verdict(draft: SpiralDraft): SpiralDraftVerdict {
        val key = keyOf(draft)
        synchronized(verdicts) { verdicts[key] }?.let { return it }
        val verdict = when (val code = draft.code) {
            is InteractiveDraftCode.Inline -> withContext(dispatchers.computation) { packed(draft, code) }
            is InteractiveDraftCode.File -> read(draft, code)
        }
        // An SDK that failed, or a file not read now, may answer next time: only answers are kept
        if (verdict != SpiralDraftVerdict.Failed && verdict != SpiralDraftVerdict.Unavailable) synchronized(verdicts) { verdicts[key] = verdict }
        return verdict
    }

    override suspend fun code(draft: SpiralDraft): String? = when (val code = draft.code) {
        is InteractiveDraftCode.Inline -> code.source
        // The source of the very container the card previews and Send publishes: the SDK's open let only UTF-8 through
        is InteractiveDraftCode.File -> (verdict(draft) as? SpiralDraftVerdict.Sendable)?.artifact?.source?.decodeToString()
    }

    // The file's JSON holds its key: in memory only, never logged
    private fun keyOf(draft: SpiralDraft): String = when (val code = draft.code) {
        is InteractiveDraftCode.Inline -> "${draft.eventId.value}|${draft.sha256}"
        is InteractiveDraftCode.File -> "${draft.eventId.value}|${draft.sha256}|${code.source.json}"
    }

    private fun packed(draft: SpiralDraft, code: InteractiveDraftCode.Inline): SpiralDraftVerdict {
        val packed = runCatchingExceptions { artifacts.packTemplate(code.manifestJson, code.source, draft.title).getOrThrow() }.getOrElse {
            if (it is CancellationException) throw it
            val refusal = (it as? SpiralPackRefusedException)?.refusal ?: run {
                Timber.w("The SDK failed to pack a draft: ${it.javaClass.simpleName}")
                return SpiralDraftVerdict.Failed
            }
            Timber.i("A draft doesn't pack: $refusal")
            return if (refusal is SpiralPackRefusal.TooLarge) SpiralDraftVerdict.TooLarge else SpiralDraftVerdict.BadDigest
        }
        return opened(draft, packed)
    }

    private suspend fun read(draft: SpiralDraft, code: InteractiveDraftCode.File): SpiralDraftVerdict {
        // Rust's read, bounded in size and time and held to the session's own server: no check of the app's own on top
        val bytes = client.spiral.fetchPostArtifact(code.source).getOrElse { failure ->
            Timber.w("A draft's file couldn't be read: ${failure.javaClass.simpleName}")
            return when (failure) {
                // The agent uploaded it before its event: missing is gone, not late
                is SpiralArtifactFetchException.NotFound -> SpiralDraftVerdict.FileGone
                is SpiralArtifactFetchException.TooLarge -> SpiralDraftVerdict.TooLarge
                // Its key or hash doesn't match the draft: broken or hostile, the same answer as a digest that doesn't
                is SpiralArtifactFetchException.Undecryptable -> SpiralDraftVerdict.BadDigest
                // The network, the server, or a failure of the client: never «nothing there»
                else -> SpiralDraftVerdict.Unavailable
            }
        }
        return withContext(dispatchers.computation) {
            val post = runCatchingExceptions { artifacts.postFromDraft(bytes, draft.sha256, draft.title, draft.aspect) }.getOrElse {
                Timber.w("The SDK failed to make a post of a draft's file: ${it.javaClass.simpleName}")
                return@withContext SpiralDraftVerdict.Failed
            }
            when (post) {
                is SpiralDraftPost.Post -> opened(draft, SpiralPackedPost(bytes, post.post))
                is SpiralDraftPost.TooLarge -> SpiralDraftVerdict.TooLarge
                is SpiralDraftPost.Refused -> {
                    Timber.i("A draft's file makes no post: ${post.reason}")
                    SpiralDraftVerdict.BadDigest
                }
            }
        }
    }

    /** [packed] opened under the agent's claim: Sendable with what its preview plays, or why not. */
    private fun opened(draft: SpiralDraft, packed: SpiralPackedPost): SpiralDraftVerdict {
        val opening = runCatchingExceptions { artifacts.open(packed.packed, draft.sha256) }.getOrElse {
            Timber.w("The SDK failed to open a draft: ${it.javaClass.simpleName}")
            return SpiralDraftVerdict.Failed
        }
        return when (opening) {
            is SpiralArtifactOpening.Opened -> SpiralDraftVerdict.Sendable(packed, opening.artifact)
            is SpiralArtifactOpening.TooLarge -> SpiralDraftVerdict.TooLarge
            is SpiralArtifactOpening.Refused -> {
                Timber.i("A draft doesn't open under its claim: ${opening.reason}")
                SpiralDraftVerdict.BadDigest
            }
        }
    }

    private companion object {
        const val MAX_KEPT = 32
    }
}
