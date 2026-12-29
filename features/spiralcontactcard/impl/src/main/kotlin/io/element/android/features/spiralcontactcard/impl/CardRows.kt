/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

/**
 * One of Spiral's rows on a contact's card. The MIME types are the same in every build: the contacts app finds the labels through
 * the sync adapter's `CONTACTS_STRUCTURE`, and [ContactActionActivity] takes exactly these three.
 */
enum class CardKind(val mimeType: String) {
    CALL("vnd.android.cursor.item/vnd.md.spiral.call"),
    VIDEO("vnd.android.cursor.item/vnd.md.spiral.video"),
    MESSAGE("vnd.android.cursor.item/vnd.md.spiral.message");

    companion object {
        fun ofMimeType(mimeType: String?): CardKind? = entries.firstOrNull { it.mimeType == mimeType }
    }
}

/** The rows' words in the app's language; a change of language writes the rows again. */
data class CardLabels(val call: String, val video: String, val message: String) {
    fun of(kind: CardKind): String = when (kind) {
        CardKind.CALL -> call
        CardKind.VIDEO -> video
        CardKind.MESSAGE -> message
    }

    /** Kept beside the rows, to tell rows written in another language. */
    val fingerprint: String get() = "%08x".format(listOf(call, video, message).joinToString("\u0000").hashCode())
}

/**
 * A raw contact the card should hold: one per person matched in one book contact.
 *
 * @property sourceId the raw contact's `SOURCE_ID`, see [ContactCardIds].
 * @property contactId the book's contact it joins.
 * @property bookRawContactIds the book's own raw contacts of that contact, which ours is kept together with.
 */
data class CardEntry(val sourceId: String, val contactId: Long, val bookRawContactIds: List<Long>) {
    override fun toString(): String = "CardEntry(…)"
}

/**
 * One of Spiral's raw contacts as the provider holds it.
 *
 * @property rawContactId its id in the provider.
 * @property sourceId its `SOURCE_ID`, see [ContactCardIds].
 * @property contactId the contact the provider joined it to.
 * @property labels the [CardLabels.fingerprint] it was written with.
 */
data class CardRow(val rawContactId: Long, val sourceId: String?, val contactId: Long?, val labels: String?) {
    override fun toString(): String = "CardRow($rawContactId)"
}

/** What to change so that the card holds exactly what was asked. */
data class CardPlan(val remove: List<Long>, val add: List<CardEntry>) {
    val isEmpty: Boolean get() = remove.isEmpty() && add.isEmpty()
}

/**
 * Keeps a row that is what [desired] asks, joined to its book contact and in the current words; writes again any other, and removes
 * what isn't asked. A row the provider left on its own (not joined to its book contact) is written again with its join.
 */
fun planCard(desired: Collection<CardEntry>, rows: List<CardRow>, labels: CardLabels): CardPlan {
    val wanted = desired.associateBy { it.sourceId }
    val kept = HashSet<String>()
    val remove = mutableListOf<Long>()
    rows.forEach { row ->
        val entry = row.sourceId?.let(wanted::get)
        val isCurrent = entry != null && row.contactId == entry.contactId && row.labels == labels.fingerprint
        // A second row of the same person is a leftover: one is kept
        if (!isCurrent || !kept.add(entry.sourceId)) remove += row.rawContactId
    }
    return CardPlan(remove = remove, add = wanted.values.filter { it.sourceId !in kept })
}
