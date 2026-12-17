/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.yours

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * I7 row 22, the app's half of P-7 (§ 1.5, iOS `requestBodyFormats`): Rust is given the request body of every language the app ships, so
 * a thread begun in English still shows in «Yours» once the app speaks Ukrainian (iOS lost them so, § 5.59). Whatever the app's language
 * is now.
 */
class AndroidSpiralRequestBodyFormatsTest : RobolectricTest() {
    @Test
    fun `every shipped language's request body, each once, whatever the app's language`() {
        val formats = AndroidSpiralRequestBodyFormats(ApplicationProvider.getApplicationContext()).all()

        assertThat(formats).containsExactlyElementsIn(shipped())
        assertThat(formats).containsNoDuplicates()
        assertThat(formats).containsAtLeast("Interactive post for «%1\$s»", "Інтерактивний пост для «%1\$s»", "Интерактивный пост для «%1\$s»")
    }

    @Test
    @Config(qualifiers = "uk")
    fun `an app in Ukrainian still hands over the English body, with which older threads began`() {
        val formats = AndroidSpiralRequestBodyFormats(ApplicationProvider.getApplicationContext()).all()

        assertThat(formats).containsAtLeast("Interactive post for «%1\$s»", "Інтерактивний пост для «%1\$s»")
        assertThat(formats).containsExactlyElementsIn(shipped())
    }

    /** What the string catalogue holds for the key, in every `values*` folder: the formats Android has to hand over, each once. */
    private fun shipped(): Set<String> {
        val res = File("../../../libraries/spiral-strings/src/main/res")
        val folders = res.listFiles { file -> file.isDirectory && file.name.startsWith("values") }.orEmpty()
        assertThat(folders.size).isGreaterThan(30)
        return folders.mapNotNull { folder ->
            val file = File(folder, "spiral.xml").takeIf { it.exists() } ?: return@mapNotNull null
            val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            (0 until strings.length).map { strings.item(it) as Element }
                .firstOrNull { it.getAttribute("name") == "screen_room_interactive_post_request_body" }
                ?.textContent
                ?.removeSurrounding("\"")
        }.toSet()
    }
}
