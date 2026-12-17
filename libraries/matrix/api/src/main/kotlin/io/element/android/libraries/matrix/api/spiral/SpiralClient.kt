/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.media.SpiralArtifactFetchException
import io.element.android.libraries.matrix.api.spiral.media.SpiralEncryptedUpload
import io.element.android.libraries.matrix.api.spiral.presence.SpiralPresenceService
import io.element.android.libraries.matrix.api.spiral.profile.SpiralProfileFieldsService

/**
 * What Spiral's SDK fork adds to a session.
 */
interface SpiralClient {
    val presence: SpiralPresenceService

    val profileFields: SpiralProfileFieldsService

    /**
     * Encrypts [data] with a fresh key and uploads the ciphertext, for a message whose content the app builds itself.
     */
    suspend fun uploadEncryptedMedia(data: ByteArray): Result<SpiralEncryptedUpload>

    /**
     * A post's artifact as the SDK reads it: bounded in size and in time (one bound for the whole read), authenticated, never through the
     * media cache. The caller adds no size check of its own. Fails with a [SpiralArtifactFetchException], or a client failure.
     */
    suspend fun fetchPostArtifact(source: MediaSource): Result<ByteArray>

    /**
     * The ignored users as the server has them now. An empty list means nobody is ignored; not knowing is a failure.
     * `MatrixClient.ignoredUsersFlow` can't tell the two apart: it starts empty and stays so when its fetch fails. Whoever
     * acts on someone's absence from the list (a block sync) reads this, and takes the flow only as a sign to read again.
     */
    suspend fun fetchIgnoredUsers(): Result<List<UserId>>

    /**
     * A token newer than [rejected], which Spiral's platform has just answered `401` to: the one held now if it differs, else the one after
     * an authenticated Matrix request. One at a time with the platform sync's stream, for the whole session (R1). `null`: there is none,
     * and the `401` stands. It never signs out.
     */
    suspend fun newerAccessToken(rejected: String): String?
}
