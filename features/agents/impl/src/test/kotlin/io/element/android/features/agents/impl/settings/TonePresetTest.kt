/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TonePresetTest {
    private val ukrainian = mapOf(
        TonePreset.Friendly to "Дружній",
        TonePreset.Business to "Діловий",
        TonePreset.Calm to "Спокійний",
        TonePreset.Brief to "Коротко й по суті",
    )

    @Test
    fun `a tone is a preset by its words in the app's language, trimmed and in any case`() {
        assertThat(TonePreset.matching("  дружній ", ukrainian::getValue)).isEqualTo(TonePreset.Friendly)
        assertThat(TonePreset.matching("КОРОТКО Й ПО СУТІ", ukrainian::getValue)).isEqualTo(TonePreset.Brief)
    }

    @Test
    fun `anything else is the person's own, also a preset of another language`() {
        assertThat(TonePreset.matching("Friendly", ukrainian::getValue)).isNull()
        assertThat(TonePreset.matching("Дружній, але стримано", ukrainian::getValue)).isNull()
        assertThat(TonePreset.matching("", ukrainian::getValue)).isNull()
    }
}
