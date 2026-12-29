/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallHistory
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
     * The account's calls; the same one each time, and asked for the app's own client only: the first to ask starts Rust's index of them.
     * Null: this build has none, and then nothing of the Calls tab shows.
     */
    val callHistory: SpiralCallHistory?

    /**
     * Who [userId] is to this session, as Rust decides it for both apps (`spiral_account_kind`): in any case of letters, another server's
     * account always a person, a string that isn't a user ID too. Answered at once, without the network.
     */
    fun accountKind(userId: String): SpiralAccountKind

    /**
     * Whether one of [names], which somebody goes by, answers a search for [query], as Rust decides it for the calls and for both apps' contacts
     * (`spiral_name_answers`); a handle is passed with its «@». A blank query is no search, and everything answers it. Neither is kept, logged
     * or sent, so a name may be the phone book's. For a long list not on the main thread.
     */
    fun nameAnswers(query: String, names: List<String>): Boolean

    /**
     * The server name of the session's own user ID, as the SDK reads it (`Client::user_id_server_name`): the server a seed's file is
     * named on. Not the homeserver URL's host, which may differ.
     */
    fun ownServerName(): Result<String>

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
     * Whether the matches of [userId] among the person's contacts stay (`spiral_contact_match_stays`): their profile is read, one request,
     * and only the homeserver's «not found» says no. A read that failed says nothing of the person.
     */
    suspend fun contactMatchStays(userId: UserId): Boolean

    /**
     * A token newer than [rejected], which Spiral's platform has just answered `401` to: the one held now if it differs, else the one after
     * an authenticated Matrix request. One at a time with the platform sync's stream, for the whole session (R1). `null`: there is none,
     * and the `401` stands. It never signs out.
     */
    suspend fun newerAccessToken(rejected: String): String?
}
