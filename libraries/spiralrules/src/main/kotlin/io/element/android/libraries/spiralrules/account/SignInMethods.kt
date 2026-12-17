/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.account

/**
 * What the server says about the ways into an account (`GET /me/sign-in-methods`).
 *
 * @property phrase the account has a sign-in phrase; null when unknown.
 * @property apple Sign in with Apple is linked; null when unknown.
 * @property isAppleAvailable the server offers Sign in with Apple. A missing field means it doesn't.
 * @property google Sign in with Google is linked; null when unknown, as from a server that doesn't say (google-sign-in § 7).
 * @property isGoogleAvailable the server offers Sign in with Google. A missing field means it doesn't.
 */
data class SignInMethods(
    val phrase: Boolean?,
    val apple: Boolean?,
    val isAppleAvailable: Boolean,
    val google: Boolean? = null,
    val isGoogleAvailable: Boolean = false,
) {
    enum class PhraseRow {
        /** "New sign-in phrase". */
        New,

        /** "Add sign-in phrase", for an account known to have none. */
        Add,
    }

    /** The row of a linked provider (Apple, Google). */
    enum class ProviderRow {
        /** "Connected", not tappable. */
        Linked,
        Add,
    }

    val phraseRow: PhraseRow
        get() = if (phrase == false) PhraseRow.Add else PhraseRow.New

    /** Null: no row, unless the server answered about it. */
    val appleRow: ProviderRow?
        get() = providerRow(apple, isAppleAvailable)

    /** Null: no row, unless the server answered about it; a failed or silent read is never "not linked". */
    val googleRow: ProviderRow?
        get() = providerRow(google, isGoogleAvailable)

    /**
     * This answer with what it left unknown taken from [known]: a partial answer never erases a good one. [isAppleAvailable] can't say it is
     * unknown, so a partial answer keeps the known one. Google stands apart: an answer that doesn't say [google] keeps the known Google and
     * its availability, whatever it says about the phrase and Apple.
     */
    fun filledFrom(known: SignInMethods): SignInMethods {
        val phraseAndApple = if (phrase != null && apple != null) {
            this
        } else {
            copy(phrase = phrase ?: known.phrase, apple = apple ?: known.apple, isAppleAvailable = known.isAppleAvailable)
        }
        return if (google != null) phraseAndApple else phraseAndApple.copy(google = known.google, isGoogleAvailable = known.isGoogleAvailable)
    }

    companion object {
        /** Nothing was read yet, or the read failed. */
        val Unknown = SignInMethods(phrase = null, apple = null, isAppleAvailable = false, google = null, isGoogleAvailable = false)

        private fun providerRow(linked: Boolean?, isAvailable: Boolean): ProviderRow? = when {
            linked == true -> ProviderRow.Linked
            linked == false && isAvailable -> ProviderRow.Add
            else -> null
        }
    }
}
