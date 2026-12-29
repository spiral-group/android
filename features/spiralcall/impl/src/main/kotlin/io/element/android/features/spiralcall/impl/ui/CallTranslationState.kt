/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.runtime.Immutable
import io.element.android.features.spiralcall.core.fallbackName
import io.element.android.features.spiralcall.impl.language.CallLanguages
import io.element.android.features.spiralcall.impl.language.LanguageOffer
import io.element.android.features.spiralcall.impl.language.SUGGESTED_IN_MENU
import io.element.android.features.spiralcall.impl.session.ShownCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslateMenuItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * What the translation's menu and capsule ask of the person's own assistant. The Agent Center's (A3 joins it here); while there is none,
 * nothing that needs it is shown.
 */
interface OwnAssistant {
    /** The assistants' sheet: «Add your translation…», «Your translation…», a tap on the capsule. */
    fun open()

    /**
     * «Continue» on a translation that stopped: the person's assistant makes [language], which becomes theirs (W8 § 7.3).
     * [language] leaves the menu's stopped ones at the tap, before anything starts (iOS `stoppedTrackLanguages.removeAll`).
     */
    fun continueTranslation(language: String)

    /** «Undo»: this call's translation goes off, the chat's tool stays on. */
    fun undoTool()
}

/** A language to show: the view names it in the app's language. */
@Immutable
data class LanguageLabel(
    val code: String,
    /** Rust's short form for the button and the badges: «UA». */
    val chip: String,
    /** The catalog's English name, for a code Android can't name. */
    val catalogName: String? = null,
)

/** The 文A button at the head's end (W8 § 7.2, iOS `NativeCallTranslateButton`); there while Rust says so. */
@Immutable
data class TranslateButtonState(
    /** The language the call is heard in; null while it is the original. */
    val listening: LanguageLabel?,
    val hasNewLanguage: Boolean,
    val menu: ImmutableList<TranslateMenuRow>,
)

/** A row of the button's menu, in Rust's order. */
@Immutable
sealed interface TranslateMenuRow {
    data class Original(val isSelected: Boolean) : TranslateMenuRow

    data class Track(val language: LanguageLabel, val isSelected: Boolean, val maker: TrackMaker) : TranslateMenuRow

    /** «Continue» with one's own assistant; it waits, disabled, until it can. */
    data class Stopped(val language: LanguageLabel, val canContinue: Boolean) : TranslateMenuRow

    data class Own(val isRunning: Boolean) : TranslateMenuRow

    /** «I speak», with the likely languages to pick at once. */
    data class SpokenLanguage(val language: LanguageLabel, val likely: ImmutableList<LanguageLabel>) : TranslateMenuRow
}

/** Whose translation a track is, and for how many of the people who need one. */
@Immutable
sealed interface TrackMaker {
    data object YourAssistant : TrackMaker

    /** Somebody else's, free. [owner] is their first name where known; [covered] of [needed] people when it isn't everybody. */
    data class Free(val owner: String?, val covered: Int, val needed: Int, val isPartial: Boolean) : TrackMaker
}

/** An event of the call's translation, over the stage for a moment (W8 § 7.4, iOS `NativeCallCapsuleEventCopy`). */
@Immutable
data class CapsuleState(
    val id: Long,
    val event: SpiralCapsuleEvent,
    val language: LanguageLabel,
    /** The assistant it is about, for its picture; null for one's own. */
    val agent: CapsuleAgent?,
    /** The first name of the assistant's owner where known. */
    val owner: String?,
    /** The first names of the people one's own assistant translates; none when they aren't all known. */
    val speakers: ImmutableList<String>,
    val action: CapsuleAction?,
    /** «Continue» waits, in its place, until one's own assistants are read. */
    val isActionEnabled: Boolean,
    /** A tap beside the button opens the assistants. */
    val canOpen: Boolean,
)

/** [name] is null where the room's members couldn't be read. */
@Immutable
data class CapsuleAgent(val userId: String, val name: String?, val avatarUrl: String?)

enum class CapsuleAction { Listen, Continue, Undo, Change }

/** The language page (W8 § 3.4, § 7.2: «I speak», «Other language…», the capsule's «Change»). */
@Immutable
data class SpokenLanguagePageState(
    /** Null while no catalog was ever read. */
    val offer: LanguageOffer?,
    /** The read failed, and there is nothing to show: Retry. */
    val isFailed: Boolean,
)

/** How long the capsule waits for the name of whom it is about. */
internal const val CAPSULE_NAME_WAIT_MS = 1_000L

/** Names a call's people and languages for its screen. */
internal class CallNames(
    private val profiles: Map<String, MemberProfile>,
    private val offer: LanguageOffer?,
    private val languages: CallLanguages,
) {
    fun label(language: String) = LanguageLabel(
        code = language,
        chip = languages.chipCode(language),
        catalogName = offer?.languages?.find { it.code == language }?.displayName,
    )

    /**
     * A person by their first name, as the menu and the capsule write them (iOS `NativeCallTranslationCopy.firstName`); null for one the
     * room's members don't have, as yet or at all.
     */
    fun person(userId: String): String? = name(userId)?.let { it.split(' ').firstOrNull(String::isNotBlank) ?: it }

    private fun name(userId: String): String? = profiles[userId]?.let { it.displayName?.takeIf(String::isNotBlank) ?: fallbackName(userId) }

    /** All of [userIds] are among the room's members. */
    fun knows(userIds: List<String>): Boolean = profiles.keys.containsAll(userIds)

    /** The people and agents the room knows, by user id. */
    val people: List<String> get() = profiles.keys.sorted()

    /** The room knows [userId]'s name: it isn't made of their id. */
    fun isKnown(userId: String): Boolean = !profiles[userId]?.displayName.isNullOrBlank()

    fun agent(userId: String) = CapsuleAgent(userId, name(userId), profiles[userId]?.avatarUrl)

    val likely: List<String> get() = offer?.suggested.orEmpty().take(SUGGESTED_IN_MENU)
}

/** The button of [this] translation; null while Rust shows none. Without [hasAssistant] the rows that need one's own aren't there. */
internal fun SpiralCallTranslationState.button(names: CallNames, hasAssistant: Boolean): TranslateButtonState? {
    if (!isButtonVisible) return null
    return TranslateButtonState(
        listening = listeningLanguage?.let(names::label),
        hasNewLanguage = hasNewLanguage,
        menu = menu.mapNotNull { row(it, names).takeIf { row -> hasAssistant || !row.needsAssistant } }.toImmutableList(),
    )
}

private val TranslateMenuRow.needsAssistant: Boolean get() = this is TranslateMenuRow.Stopped || this is TranslateMenuRow.Own

private fun SpiralCallTranslationState.row(item: SpiralTranslateMenuItem, names: CallNames): TranslateMenuRow = when (item) {
    is SpiralTranslateMenuItem.Original -> TranslateMenuRow.Original(item.isSelected)
    is SpiralTranslateMenuItem.Track -> TranslateMenuRow.Track(names.label(item.language), item.isSelected, maker(item.language, names))
    is SpiralTranslateMenuItem.Stopped -> TranslateMenuRow.Stopped(names.label(item.language), item.canContinue)
    is SpiralTranslateMenuItem.Own -> TranslateMenuRow.Own(item.isRunning)
    is SpiralTranslateMenuItem.SpokenLanguage -> TranslateMenuRow.SpokenLanguage(names.label(item.language), names.likely.map(names::label).toImmutableList())
}

private fun SpiralCallTranslationState.maker(language: String, names: CallNames): TrackMaker {
    val option = options.find { it.language == language }
    return if (option == null || option.isYours && option.producers.isEmpty()) {
        TrackMaker.YourAssistant
    } else {
        TrackMaker.Free(option.owners.firstOrNull()?.let(names::person), option.covered, option.needed, option.isPartial)
    }
}

/** Whom the capsule names for [this] event. */
internal val SpiralCapsuleEvent.people: List<String>
    get() = when (this) {
        is SpiralCapsuleEvent.Available -> listOf(owner ?: producer)
        is SpiralCapsuleEvent.Stopped -> listOf(owner ?: producer)
        is SpiralCapsuleEvent.TranslatingYou -> listOf(owner ?: producer)
        is SpiralCapsuleEvent.OwnTranslating -> speakers
        is SpiralCapsuleEvent.ToolSwitchedOn -> emptyList()
    }

internal fun ShownCapsuleEvent.capsule(names: CallNames, menu: List<SpiralTranslateMenuItem>, hasAssistant: Boolean): CapsuleState {
    val event = event
    val (language, producer, owner) = when (event) {
        is SpiralCapsuleEvent.Available -> Triple(event.language, event.producer, event.owner)
        is SpiralCapsuleEvent.Stopped -> Triple(event.language, event.producer, event.owner)
        is SpiralCapsuleEvent.TranslatingYou -> Triple(event.language, event.producer, event.owner)
        is SpiralCapsuleEvent.OwnTranslating -> Triple(event.language, null, null)
        is SpiralCapsuleEvent.ToolSwitchedOn -> Triple(event.language, null, null)
    }
    return CapsuleState(
        id = id,
        event = event,
        language = names.label(language),
        agent = producer?.let(names::agent),
        owner = owner?.let(names::person),
        speakers = (event as? SpiralCapsuleEvent.OwnTranslating)?.speakers.orEmpty()
            .let { speakers -> speakers.mapNotNull(names::person).takeIf { it.size == speakers.size } }
            .orEmpty()
            .toImmutableList(),
        action = when (event) {
            is SpiralCapsuleEvent.Available -> CapsuleAction.Listen
            is SpiralCapsuleEvent.Stopped -> CapsuleAction.Continue.takeIf { hasAssistant }
            is SpiralCapsuleEvent.ToolSwitchedOn -> CapsuleAction.Undo.takeIf { hasAssistant }
            is SpiralCapsuleEvent.TranslatingYou -> CapsuleAction.Change.takeUnless { event.isConfirmation }
            is SpiralCapsuleEvent.OwnTranslating -> null
        },
        isActionEnabled = event !is SpiralCapsuleEvent.Stopped ||
            menu.any { it is SpiralTranslateMenuItem.Stopped && it.language == event.language && it.canContinue },
        canOpen = hasAssistant,
    )
}
