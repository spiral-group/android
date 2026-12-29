/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact

/**
 * Artifacts by digest, fetched and verified before anything may run them (W9 § 2, iOS `SpiralAppArtifactStore`): the digest of the whole
 * packed bytes first, the container second. There is no third outcome: no bytes without the check, no partly trusted result.
 */
interface SpiralAppArtifactStore {
    /** The artifact a post names by [sha256] (lowercase hex of the packed container) and keeps at [source]. */
    suspend fun artifact(sha256: String, source: MediaSource): SpiralArtifactOutcome

    /** Whether [sha256] is verified and in memory already. */
    fun isReady(sha256: String): Boolean

    /** The reader asked again (Retry), or the app came back: a final answer remembered for [sha256] is asked again, once. */
    fun forgetFinal(sha256: String)
}

sealed interface SpiralArtifactOutcome {
    data class Fetched(val artifact: SpiralAppArtifact) : SpiralArtifactOutcome

    /** The bytes couldn't be fetched: the network, the media repository or the key. A retry may help. */
    data object Unavailable : SpiralArtifactOutcome

    /**
     * Larger than any reader opens (the SDK's `spiralPostOpen`, 2 MiB), measured after the download. Final: remembered for its source,
     * never kept as an artifact.
     */
    data class TooLarge(val byteCount: Int) : SpiralArtifactOutcome

    /** The bytes came and aren't this artifact, or no container this build reads. Final: remembered for its source, never kept as an artifact. */
    data object Refused : SpiralArtifactOutcome

    /**
     * The server no longer has the file (D10, iOS `SpiralAppArtifactStoreError.notFound`): a post's media goes up before its event, so missing
     * is gone, not late. Final as [Refused] is, and said apart: no retry brings it back.
     */
    data object NotFound : SpiralArtifactOutcome
}
