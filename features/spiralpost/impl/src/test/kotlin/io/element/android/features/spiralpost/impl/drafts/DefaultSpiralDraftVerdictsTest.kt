/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.test.aSpiralDraft
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralPostArtifacts
import io.element.android.libraries.matrix.test.spiral.posts.aSpiralAppManifest
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DefaultSpiralDraftVerdictsTest {
    private val draft = aSpiralDraft()
    private val packed = SpiralPackedPost(
        byteArrayOf(1, 2),
        SpiralPostContent(body = "Poll", title = "Poll", appId = "gen-1", runtime = "1", aspect = "1:1", stateChannel = "matrix", sha256 = "aa"),
    )
    private val artifact = SpiralAppArtifact("aa", aSpiralAppManifest(), byteArrayOf(1, 2), isCompiled = false)
    private val packs = mutableListOf<Triple<String, String, String>>()
    private val opens = mutableListOf<String>()

    private fun TestScope.verdicts(
        pack: () -> Result<SpiralPackedPost> = { Result.success(packed) },
        open: () -> SpiralArtifactOpening = { SpiralArtifactOpening.Opened(artifact) },
    ) = DefaultSpiralDraftVerdicts(
        FakeSpiralPostArtifacts(
            packTemplateResult = { manifest, module, title ->
                packs += Triple(manifest, module, title)
                pack()
            },
            openResult = { _, claim ->
                opens += claim
                open()
            },
        ),
        testCoroutineDispatchers(),
    )

    @Test
    fun `a draft that packs and opens under its claim is sendable with what was packed`() = runTest {
        val verdict = verdicts().verdict(draft)

        assertThat(verdict).isInstanceOf(SpiralDraftVerdict.Sendable::class.java)
        assertThat((verdict as SpiralDraftVerdict.Sendable).packed).isSameInstanceAs(packed)
        assertThat(verdict.artifact).isSameInstanceAs(artifact)
        // The manifest's text as given, the code and the title; then the agent's claim, not the phone's own digest
        assertThat(packs.single()).isEqualTo(Triple(draft.manifestJson, draft.source, draft.title))
        assertThat(opens.single()).isEqualTo(draft.sha256)
    }

    @Test
    fun `a draft whose claim the crate refuses is a bad digest`() = runTest {
        assertThat(verdicts(open = { SpiralArtifactOpening.Refused("digest_mismatch") }).verdict(draft)).isEqualTo(SpiralDraftVerdict.BadDigest)
    }

    @Test
    fun `a draft the crate packs past every reader's limit is too large, and isn't opened`() = runTest {
        val sut = verdicts(pack = { Result.failure(SpiralPackRefusedException(SpiralPackRefusal.TooLarge(3_000_000))) })

        assertThat(sut.verdict(draft)).isEqualTo(SpiralDraftVerdict.TooLarge)
        assertThat(opens).isEmpty()
    }

    @Test
    fun `a draft the crate's open says is too large is too large`() = runTest {
        assertThat(verdicts(open = { SpiralArtifactOpening.TooLarge(3_000_000) }).verdict(draft)).isEqualTo(SpiralDraftVerdict.TooLarge)
    }

    @Test
    fun `any other packing refusal is a bad digest`() = runTest {
        val sut = verdicts(pack = { Result.failure(SpiralPackRefusedException(SpiralPackRefusal.EntryNotNamed)) })

        assertThat(sut.verdict(draft)).isEqualTo(SpiralDraftVerdict.BadDigest)
    }

    @Test
    fun `a failure of the SDK is no answer, and is asked again next time`() = runTest {
        var isBroken = true
        val sut = verdicts(pack = { if (isBroken) Result.failure(IllegalStateException("panic")) else Result.success(packed) })

        assertThat(sut.verdict(draft)).isEqualTo(SpiralDraftVerdict.Failed)
        isBroken = false
        assertThat(sut.verdict(draft)).isInstanceOf(SpiralDraftVerdict.Sendable::class.java)
    }

    @Test
    fun `a draft is worked out once per event and claim`() = runTest {
        val sut = verdicts()

        sut.verdict(draft)
        sut.verdict(draft)
        sut.verdict(draft.copy(sha256 = "bb"))

        assertThat(packs).hasSize(2)
    }

    @Test
    fun `the code shown is the draft's`() = runTest {
        assertThat(verdicts().code(draft)).isEqualTo(draft.source)
    }
}
