/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.core

/**
 * What this device listens to (iOS `NativeCallListening`). Android v1 has no translation: the channel is always
 * [Original]. The type stays so that translation adds to it and doesn't rewrite it (W7 § 4.1).
 */
sealed interface ListeningChannel {
    val language: String? get() = null

    data object Original : ListeningChannel

    data class Translation(override val language: String) : ListeningChannel
}

/** A translation lane's track, `lt:<language>` or `lt:<language>:<speaker>`. */
const val TRANSLATION_TRACK_PREFIX = "lt:"

/** Reserved for the runtime's own lanes: never heard. */
const val RESERVED_TRANSLATION_TRACK_PREFIX = "ltd:"

fun isTranslationTrack(name: String): Boolean =
    name.startsWith(TRANSLATION_TRACK_PREFIX) || name.startsWith(RESERVED_TRANSLATION_TRACK_PREFIX)

/** `uk` of `lt:uk` and `lt:uk:@bob:s.org`. */
fun translationLanguage(name: String): String? {
    if (!name.startsWith(TRANSLATION_TRACK_PREFIX)) return null
    return name.removePrefix(TRANSLATION_TRACK_PREFIX).substringBefore(':').ifEmpty { null }
}

/** `@bob:s.org` of `lt:uk:@bob:s.org`; null for a lane without a speaker. */
fun translationSpeaker(name: String): String? {
    if (!name.startsWith(TRANSLATION_TRACK_PREFIX)) return null
    val rest = name.removePrefix(TRANSLATION_TRACK_PREFIX)
    val colon = rest.indexOf(':')
    return if (colon < 0 || colon == rest.length - 1) null else rest.substring(colon + 1)
}

/**
 * Whether a translation track is one its publisher's own document lists (ADR-0094 A.6). A lane without a speaker is
 * listed when the claim produces its language; one with a speaker when that very lane is claimed.
 */
fun isListed(name: String, claim: TranslationClaim?): Boolean {
    if (claim == null || !claim.isActive) return false
    val language = translationLanguage(name) ?: return false
    val speaker = translationSpeaker(name) ?: return language in claim.producedLanguages
    return TranslationLane(speaker, language) in claim.lanes
}

/** Whether a listed audio track stays out for [channel]: a lane into somebody's voice plays only when listened to. */
fun isTrackExcludedByListening(name: String, channel: ListeningChannel, ownUserId: String): Boolean {
    if (name.startsWith(RESERVED_TRANSLATION_TRACK_PREFIX)) return true
    if (name.startsWith(TRANSLATION_TRACK_PREFIX) && name.endsWith(":$ownUserId")) return true
    val language = translationLanguage(name) ?: return false
    // The pocket interpreter's lane, without a speaker, is heard by everybody.
    if (translationSpeaker(name) == null) return false
    return channel.language != language
}
