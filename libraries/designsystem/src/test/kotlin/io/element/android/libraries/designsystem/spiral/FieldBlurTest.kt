/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import android.graphics.Color
import androidx.core.graphics.blue
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.red
import androidx.core.graphics.set
import coil3.size.Size
import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FieldBlurTest : RobolectricTest() {
    @Test
    fun `the colours stay where they were and the edge between them is gone`() = runTest {
        // Red on the left, blue on the right, green along the foot
        val photo = createBitmap(96, 96)
        for (y in 0 until 96) {
            for (x in 0 until 96) {
                photo[x, y] = when {
                    y >= 72 -> Color.rgb(0, 160, 0)
                    x < 48 -> Color.RED
                    else -> Color.BLUE
                }
            }
        }
        val field = FieldBlur.transform(photo, Size.ORIGINAL)
        assertThat(field[0, 4].red).isGreaterThan(240)
        assertThat(field[field.width - 1, 4].blue).isGreaterThan(240)
        assertThat(Color.green(field[4, field.height - 1])).isGreaterThan(115)
        assertThat(Color.green(field[4, 0])).isLessThan(10)
        val row = (0 until field.width).map { field[it, 4].red }
        assertThat(row.zipWithNext { a, b -> a - b }.max()).isLessThan(50)
        assertThat(row).isInOrder(Comparator.reverseOrder<Int>())
    }

    @Test
    fun `a light photo is made darker as a whole, a dark one stays as it is`() = runTest {
        assertThat(fieldOf(Color.WHITE)).isEqualTo(Color.rgb(116, 116, 116))
        assertThat(fieldOf(Color.rgb(250, 200, 150)).let { it.red > Color.green(it) && Color.green(it) > it.blue && Color.green(it) < 117 }).isTrue()
        assertThat(fieldOf(Color.rgb(90, 60, 40))).isEqualTo(Color.rgb(90, 60, 40))
    }

    private suspend fun fieldOf(color: Int) = FieldBlur.transform(createBitmap(64, 64).apply { eraseColor(color) }, Size.ORIGINAL)[8, 8]
}
