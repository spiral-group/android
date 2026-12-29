/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.notice

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.aiconsent.api.AiConsent
import io.element.android.features.aiconsent.api.AiConsentRead
import io.element.android.features.aiconsent.api.AiConsentService
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeState.ReaderAi
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The reader's consent as the room knows it, for the rows that read it: the consent card and the welcome. */
enum class ReaderConsent {
    /** The room's first read hasn't answered. */
    Unknown,
    Granted,
    NotGranted,

    /** The read failed: not known. */
    Failed,

    /** This account's server has no platform. */
    NoPlatform,
}

/**
 * What the room's notice cards read beyond their events, kept for the room, so that a card scrolled in again starts from what is known
 * and doesn't jump (W3 § 10.1).
 *
 * The reader's consent is read fresh, and an answer is kept for the room. A grant of the version in force allows; a refusal, a failed read
 * or no platform offers the way. A failed read isn't kept: the next card, or the room in front again, reads again. Whatever the service
 * learns after the answer (the reader allows AI in Settings) follows; an answer it held before a failed read is no answer.
 *
 * A consent taken back on another phone reaches this one only as a new notice, as no sync event names it: a notice newer than any this room
 * has shown reads the consent once more. A card scrolled in again, older than one already shown, doesn't. That read failing keeps the answer,
 * and the read stays owed: the next card or the room in front again tries it.
 */
@SingleIn(RoomScope::class)
@Inject
class SpiralNoticeReads(
    private val aiConsentService: AiConsentService,
    private val matrixClient: MatrixClient,
) {
    /** [baseline]: what the service held for this answer; anything it holds after that is newer and wins. */
    private class Answer(val consent: ReaderConsent, val baseline: AiConsent?, val isKept: Boolean)

    private val answer = MutableStateFlow<Answer?>(null)
    private val consentLock = Mutex()

    // Under `consentLock`: the newest notice that asked for the consent, and whether a read for it is still to answer
    private var newestNotice = Long.MIN_VALUE
    private var isReadOwed = false
    private val names = MutableStateFlow<Map<RoomId, String?>>(emptyMap())
    private val people = MutableStateFlow<Map<UserId, String?>>(emptyMap())

    /** The reader's answer as this room knows it now. */
    fun readerAiNow(): ReaderAi = consentNow().toReaderAi()

    val readerAi: Flow<ReaderAi> = combine(answer, aiConsentService.value) { answer, now -> consent(answer, now).toReaderAi() }

    /** The reader's consent as this room knows it now, with how a read that gave none ended. */
    fun consentNow(): ReaderConsent = consent(answer.value, aiConsentService.value.value)

    val consent: Flow<ReaderConsent> = combine(answer, aiConsentService.value, ::consent)

    /** Whether the device last knew a grant: the size of a card's empty place before the room's answer, never what it says. */
    fun isPlaceholderAllowed(): Boolean = aiConsentService.value.value?.granted == true

    /**
     * Reads the consent unless the room keeps an answer and [noticeSentAt] is no newer than every notice before; a second caller waits for
     * the first's.
     */
    suspend fun readConsent(noticeSentAt: Long? = null) = consentLock.withLock {
        val isNewerNotice = noticeSentAt != null && noticeSentAt > newestNotice
        if (isNewerNotice) {
            newestNotice = noticeSentAt
            isReadOwed = true
        }
        val kept = answer.value?.takeIf { it.isKept }
        if (kept != null && !isReadOwed) return@withLock
        val before = aiConsentService.value.value
        // The answer is the read's own: the service's state may already hold a newer one, or keep an equal older object
        answer.value = when (val read = aiConsentService.refresh()) {
            is AiConsentRead.Known -> Answer(read.consent.granted.toConsent(), baseline = read.consent, isKept = true).also { isReadOwed = false }
            AiConsentRead.NoPlatform -> Answer(ReaderConsent.NoPlatform, baseline = before, isKept = true).also { isReadOwed = false }
            AiConsentRead.Failed -> kept ?: Answer(ReaderConsent.Failed, baseline = before, isKept = false)
        }
    }

    /** A relayed note's room name, as resolved before in this room; none when not resolved or when the room has none. */
    fun roomNameNow(roomId: String): String? = roomId.toRoomIdOrNull()?.let { names.value[it] }

    /**
     * The room's name, trimmed; none when the room isn't known or has no name. A crafted notice may carry anything: only a valid id reaches
     * the SDK. An answer is kept for the room; a failed read isn't, and the next card asks again.
     */
    suspend fun roomName(roomId: String): String? {
        val id = roomId.toRoomIdOrNull() ?: return null
        if (id in names.value) return names.value[id]
        val info = matrixClient.getRoomInfo(id).getOrElse { return null }
        val name = info?.name?.trim()?.takeIf { it.isNotEmpty() }
        names.update { it + (id to name) }
        return name
    }

    /** The name of the person a relayed note is from, as read before in this room; none when not read or when they have none. */
    fun personNameNow(userId: UserId): String? = people.value[userId]

    /**
     * Their name from their profile, on one line, as iPhone's card reads it: they wrote to the assistant elsewhere and are no member of the
     * owner's chat with it. None for the reader's own note. An answer is kept for the room; a failed read isn't, and the next card asks again.
     */
    suspend fun personName(userId: UserId): String? {
        if (userId == matrixClient.sessionId) return null
        if (userId in people.value) return people.value[userId]
        val profile = matrixClient.getProfile(userId).getOrElse { return null }
        // Whoever may write to the assistant chose this name: its line breaks don't stretch the owner's card
        val name = profile.displayName?.replace(WHITESPACE, " ")?.trim()?.takeIf { it.isNotEmpty() }
        people.update { it + (userId to name) }
        return name
    }

    private fun consent(answer: Answer?, now: AiConsent?): ReaderConsent = when {
        answer == null -> ReaderConsent.Unknown
        now !== answer.baseline -> (now?.granted == true).toConsent()
        else -> answer.consent
    }

    private fun Boolean.toConsent() = if (this) ReaderConsent.Granted else ReaderConsent.NotGranted

    /** A card offers the way unless the reader allows AI: a failed read and no platform too. */
    private fun ReaderConsent.toReaderAi(): ReaderAi = when (this) {
        ReaderConsent.Unknown -> ReaderAi.Unknown
        ReaderConsent.Granted -> ReaderAi.Allowed
        ReaderConsent.NotGranted, ReaderConsent.Failed, ReaderConsent.NoPlatform -> ReaderAi.NotAllowed
    }

    private fun String.toRoomIdOrNull(): RoomId? = takeIf { MatrixPatterns.isRoomId(it) }?.let(::RoomId)

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
