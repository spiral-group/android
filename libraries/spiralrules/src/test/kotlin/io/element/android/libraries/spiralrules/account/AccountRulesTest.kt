/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.account

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.spiralrules.flag
import io.element.android.libraries.spiralrules.text
import io.element.android.libraries.spiralrules.vectors
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test

class AccountRulesTest {
    @get:Rule val expect: Expect = Expect.create()

    /** W10 § 9.3. */
    @Test
    fun `the typed handle`() {
        val cases = vectors("typed_handle.json").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(9)
        for (case in cases) {
            expect.withMessage("$case").that(TypedHandle.matches(case["typed"].text!!, "@Alice:spiral.md")).isEqualTo(case["ok"].flag)
        }
    }

    @Test
    fun `the handle as the person knows it`() {
        assertThat(TypedHandle.of("@alice:spiral.md")).isEqualTo("@alice")
    }

    /** W10 § 9.4. */
    @Test
    fun `the rows of the sign-in methods`() {
        val cases = vectors("sign_in_methods.json").jsonArray.map { it.jsonObject }
        assertThat(cases).hasSize(13)
        for (case in cases) {
            val answer = methods(case.getValue("answer"))
            val shown = (case.getValue("known") as? JsonObject)?.let { answer.filledFrom(methods(it)) } ?: answer
            expect.withMessage("$case").that(shown.phraseRow.name.lowercase()).isEqualTo(case["phraseRow"].text)
            expect.withMessage("$case").that(shown.appleRow?.name?.lowercase()).isEqualTo(case["appleRow"].text)
            expect.withMessage("$case").that(shown.googleRow?.name?.lowercase()).isEqualTo(case["googleRow"].text)
        }
    }

    @Test
    fun `a partial answer never erases a known one`() {
        val known = SignInMethods(phrase = true, apple = true, isAppleAvailable = true, google = true, isGoogleAvailable = true)
        assertThat(SignInMethods.Unknown.filledFrom(known)).isEqualTo(known)
        val full = SignInMethods(phrase = false, apple = false, isAppleAvailable = false, google = false, isGoogleAvailable = false)
        assertThat(full.filledFrom(known)).isEqualTo(full)
    }

    private fun methods(json: JsonElement): SignInMethods = json.jsonObject.let {
        SignInMethods(
            phrase = it["phrase"].flag,
            apple = it["apple"].flag,
            isAppleAvailable = it["appleAvailable"].flag == true,
            google = it["google"].flag,
            isGoogleAvailable = it["googleAvailable"].flag == true,
        )
    }
}
