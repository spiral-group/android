/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.verify.assertTrue
import org.junit.Test

class KonsistLicenseTest {
    private val publicLicense = """
        /\*
        (?:.*\n)* \* Copyright \(c\) 20\d\d((, |-)20\d\d)? Element Creations Ltd\.
        (?:.*\n)* \*
         \* SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial\.
         \* Please see LICENSE files in the repository root for full details\.
         \*/
        """.trimIndent().toRegex()

    // AGENT-PLATFORM: the header of the files Spiral adds. The files of Element keep theirs, changed or not.
    private val spiralLicense = """
        /\*
         \* Copyright 20\d\d(-20\d\d)? the Spiral authors\.
         \*
         \* SPDX-License-Identifier: AGPL-3\.0-or-later
         \*/
        """.trimIndent().toRegex()

    @Test
    fun `assert that FOSS files have the correct license header`() {
        Konsist
            .scopeFromProject()
            .files
            .filter {
                it.moduleName.startsWith("enterprise").not() &&
                    it.nameWithExtension != "locales.kt" &&
                    it.nameWithExtension != "CertificateVerifier.kt" && // AGENT-PLATFORM: rustls's own file
                    it.name.startsWith("Template ").not()
            }
            .also {
                assertThat(it).isNotEmpty()
            }
            .assertTrue {
                publicLicense.containsMatchIn(it.text) || spiralLicense.containsMatchIn(it.text) // AGENT-PLATFORM
            }
    }

    @Test
    fun `assert that files do not have double license header`() {
        Konsist
            .scopeFromProject()
            .files
            .filter {
                it.moduleName.endsWith("rustls-tls").not() &&
                it.nameWithExtension != "locales.kt" &&
                it.nameWithExtension != "KonsistLicenseTest.kt" &&
                    it.name.startsWith("Template ").not()
            }
            .assertTrue {
                // AGENT-PLATFORM: a file of Spiral's has Spiral's header, and only that one
                it.text.count("Element Creations Ltd.") + spiralLicense.findAll(it.text).count() == 1
            }
    }

    // AGENT-PLATFORM
    @Test
    fun `the license header of Spiral is accepted only as a whole`() {
        fun header(copyright: String, identifier: String) = "/*\n * $copyright\n *\n * SPDX-License-Identifier: $identifier\n */\n\npackage md.spiral"
        val copyright = "Copyright 2026 the Spiral authors."
        assertThat(spiralLicense.containsMatchIn(header(copyright, "AGPL-3.0-or-later"))).isTrue()
        assertThat(spiralLicense.containsMatchIn(header(copyright, "AGPL-3.0-only"))).isFalse()
        assertThat(spiralLicense.containsMatchIn(header(copyright, "AGPL-3.0-or-later OR LicenseRef-Element-Commercial."))).isFalse()
        assertThat(spiralLicense.containsMatchIn(header("Copyright (c) 2026 Spiral authors.", "AGPL-3.0-or-later"))).isFalse()
        assertThat(spiralLicense.containsMatchIn(header("Copyright 2026 Someone else.", "AGPL-3.0-or-later"))).isFalse()
        assertThat(publicLicense.containsMatchIn(header(copyright, "AGPL-3.0-or-later"))).isFalse()
    }

    // AGENT-PLATFORM
    @Test
    fun `a file derived from Element's keeps Element's header, with the notice of the modification`() {
        val text = "/*\n * Copyright (c) 2025 Element Creations Ltd.\n * Modified 2026 by the Spiral authors.\n *\n" +
            " * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.\n" +
            " * Please see LICENSE files in the repository root for full details.\n */\n\npackage md.spiral"
        assertThat(publicLicense.containsMatchIn(text)).isTrue()
        // So that it doesn't count as a second header
        assertThat(spiralLicense.containsMatchIn(text)).isFalse()
    }
}

private fun String.count(subString: String): Int {
    var count = 0
    var index = 0
    while (true) {
        index = indexOf(subString, index)
        if (index == -1) return count
        count++
        index += subString.length
    }
}
