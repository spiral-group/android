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
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * [SpiralDraftVerdicts] (I6 § 2.5.5): the posts crate packs the draft (`spiral_post_pack_template`, its manifest's text as given), then
 * opens what it packed under the agent's claim (`spiral_post_open`). The answers are Rust's, in Rust's order (size before digest, R1);
 * nothing is checked again here. Kept by event and claim, so a draft is hashed once however often its card is drawn.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultSpiralDraftVerdicts(
    private val artifacts: SpiralPostArtifacts,
    private val dispatchers: CoroutineDispatchers,
) : SpiralDraftVerdicts {
    // The newest drafts' answers, by event and claim
    private val verdicts = object : LinkedHashMap<String, SpiralDraftVerdict>(MAX_KEPT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpiralDraftVerdict>?) = size > MAX_KEPT
    }

    override suspend fun verdict(draft: SpiralDraft): SpiralDraftVerdict {
        val key = "${draft.eventId.value}|${draft.sha256}"
        synchronized(verdicts) { verdicts[key] }?.let { return it }
        val verdict = withContext(dispatchers.computation) { decide(draft) }
        // An SDK that failed may answer next time: only answers are kept
        if (verdict != SpiralDraftVerdict.Failed) synchronized(verdicts) { verdicts[key] = verdict }
        return verdict
    }

    override fun code(draft: SpiralDraft): String = draft.source

    private fun decide(draft: SpiralDraft): SpiralDraftVerdict {
        val packed = runCatchingExceptions { artifacts.packTemplate(draft.manifestJson, draft.source, draft.title).getOrThrow() }.getOrElse {
            if (it is CancellationException) throw it
            val refusal = (it as? SpiralPackRefusedException)?.refusal ?: run {
                Timber.w("The SDK failed to pack a draft: ${it.javaClass.simpleName}")
                return SpiralDraftVerdict.Failed
            }
            Timber.i("A draft doesn't pack: $refusal")
            return if (refusal is SpiralPackRefusal.TooLarge) SpiralDraftVerdict.TooLarge else SpiralDraftVerdict.BadDigest
        }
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
