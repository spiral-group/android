/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralDraftVerdict
import io.element.android.features.spiralpost.test.aSpiralDraft
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.media.SpiralArtifactFetchException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralDraftPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackedPost
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostContent
import io.element.android.libraries.matrix.api.timeline.item.event.InteractiveDraftCode
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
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

    private val fileSource = MediaSource(url = "mxc://server.org/file", json = """{"file":{"url":"mxc://server.org/file"}}""")
    private val fileDraft = aSpiralDraft(code = InteractiveDraftCode.File(fileSource), sha256 = "ff")
    private val fetched = byteArrayOf(7, 7, 7)
    private val fetches = mutableListOf<MediaSource>()
    private val fromDrafts = mutableListOf<Pair<ByteArray, String>>()

    private fun TestScope.verdicts(
        pack: () -> Result<SpiralPackedPost> = { Result.success(packed) },
        open: () -> SpiralArtifactOpening = { SpiralArtifactOpening.Opened(artifact) },
        fetch: () -> Result<ByteArray> = { Result.success(fetched) },
        fromDraft: () -> SpiralDraftPost = { SpiralDraftPost.Post(packed.post) },
    ) = DefaultSpiralDraftVerdicts(
        FakeMatrixClient(
            spiral = FakeSpiralClient(
                fetchPostArtifactResult = { source ->
                    fetches += source
                    fetch()
                },
            ),
        ),
        FakeSpiralPostArtifacts(
            packTemplateResult = { manifest, module, title ->
                packs += Triple(manifest, module, title)
                pack()
            },
            openResult = { _, claim ->
                opens += claim
                open()
            },
            postFromDraftResult = { bytes, claim, _, _ ->
                fromDrafts += bytes to claim
                fromDraft()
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
        assertThat(
            packs.single()
        ).isEqualTo(Triple((draft.code as InteractiveDraftCode.Inline).manifestJson, (draft.code as InteractiveDraftCode.Inline).source, draft.title))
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
        assertThat(verdicts().code(draft)).isEqualTo((draft.code as InteractiveDraftCode.Inline).source)
    }

    // region A draft whose code is a file (1.0.5 large posts)

    @Test
    fun `a file draft is read through the SDK's fetch, made a post of as those bytes, and sendable with them`() = runTest {
        val verdict = verdicts().verdict(fileDraft)

        assertThat(fetches.single()).isSameInstanceAs(fileSource)
        // The very bytes the file was read as, under the agent's claim: nothing packed anew
        assertThat(fromDrafts.single().first).isSameInstanceAs(fetched)
        assertThat(fromDrafts.single().second).isEqualTo("ff")
        assertThat(packs).isEmpty()
        val sendable = verdict as SpiralDraftVerdict.Sendable
        assertThat(sendable.packed.packed).isSameInstanceAs(fetched)
        assertThat(sendable.packed.post).isSameInstanceAs(packed.post)
        assertThat(opens.single()).isEqualTo("ff")
    }

    @Test
    fun `a file the server no longer has is gone, kept, and never read again`() = runTest {
        val sut = verdicts(fetch = { Result.failure(SpiralArtifactFetchException.NotFound()) })

        assertThat(sut.verdict(fileDraft)).isEqualTo(SpiralDraftVerdict.FileGone)
        assertThat(sut.verdict(fileDraft)).isEqualTo(SpiralDraftVerdict.FileGone)
        assertThat(fetches).hasSize(1)
    }

    @Test
    fun `a file not read now is unavailable, never «nothing there», and is read again when asked again`() = runTest {
        var isDown = true
        val sut = verdicts(fetch = { if (isDown) Result.failure(SpiralArtifactFetchException.Unavailable()) else Result.success(fetched) })

        assertThat(sut.verdict(fileDraft)).isEqualTo(SpiralDraftVerdict.Unavailable)
        isDown = false
        assertThat(sut.verdict(fileDraft)).isInstanceOf(SpiralDraftVerdict.Sendable::class.java)
        assertThat(fetches).hasSize(2)
    }

    @Test
    fun `a failure of the client itself is unavailable too`() = runTest {
        assertThat(verdicts(fetch = { Result.failure(IllegalStateException("no network")) }).verdict(fileDraft))
            .isEqualTo(SpiralDraftVerdict.Unavailable)
    }

    @Test
    fun `a file past the bound is too large, and one whose key or hash doesn't match is a bad digest`() = runTest {
        assertThat(verdicts(fetch = { Result.failure(SpiralArtifactFetchException.TooLarge(3_000_000)) }).verdict(fileDraft))
            .isEqualTo(SpiralDraftVerdict.TooLarge)
        assertThat(verdicts(fetch = { Result.failure(SpiralArtifactFetchException.Undecryptable()) }).verdict(fileDraft))
            .isEqualTo(SpiralDraftVerdict.BadDigest)
        assertThat(fromDrafts).isEmpty()
    }

    @Test
    fun `bytes Rust makes no post of are a bad digest, or too large, and aren't opened`() = runTest {
        assertThat(verdicts(fromDraft = { SpiralDraftPost.Refused("digest_mismatch") }).verdict(fileDraft)).isEqualTo(SpiralDraftVerdict.BadDigest)
        assertThat(verdicts(fromDraft = { SpiralDraftPost.TooLarge(3_000_000) }).verdict(fileDraft)).isEqualTo(SpiralDraftVerdict.TooLarge)
        assertThat(opens).isEmpty()
    }

    @Test
    fun `a file draft's code is its container's source, read once with its verdict, and none when it can't be read`() = runTest {
        val sut = verdicts()
        assertThat(sut.code(fileDraft)).isEqualTo(artifact.source.decodeToString())
        sut.verdict(fileDraft)
        assertThat(fetches).hasSize(1)

        assertThat(verdicts(fetch = { Result.failure(SpiralArtifactFetchException.NotFound()) }).code(fileDraft)).isNull()
    }

    @Test
    fun `two files under one event and claim are two answers`() = runTest {
        val sut = verdicts()
        val other = MediaSource(url = "mxc://server.org/other", json = """{"file":{"url":"mxc://server.org/other"}}""")

        sut.verdict(fileDraft)
        sut.verdict(fileDraft.copy(code = InteractiveDraftCode.File(other)))

        assertThat(fetches).hasSize(2)
    }

    // endregion
}
