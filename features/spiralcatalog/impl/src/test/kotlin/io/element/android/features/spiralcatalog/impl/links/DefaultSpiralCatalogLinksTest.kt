/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.links

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcatalog.api.SpiralCatalogLinkTarget
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogLoad
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.features.spiralcatalog.impl.dots
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogResolution
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalog
import io.element.android.tests.testutils.lambda.lambdaError
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * I7 row 24, and the resolve half of row 23 (§ 5 step 2, iOS `SpiralAppCatalog.resolve`): what a catalogue link's id is to this build is
 * P4's `resolve(id)` over the loaded catalogue, its answers canned from the vectors (W9-post-artifact-vectors.json «catalog», SDK
 * c5a8bf86b). Kotlin maps the answer to what the person is shown and normalises nothing.
 */
class DefaultSpiralCatalogLinksTest {
    private val asked = mutableListOf<String>()

    /** «today's catalogue, read in Ukrainian»'s and «an item on runtime 2»'s `resolve`, as P4 answers them. */
    private val catalog = FakeSpiralCatalog(
        resolveResult = { id ->
            asked += id
            when (id) {
                "dots" -> SpiralCatalogResolution.Template(dots)
                "later" -> SpiralCatalogResolution.NeedsNewerApp
                "tpl-dots", "DOTS", "nope" -> SpiralCatalogResolution.Unknown
                else -> lambdaError()
            }
        },
    )

    private fun links(load: suspend () -> SpiralCatalogLoad = { SpiralCatalogLoad.Loaded(catalog) }) = DefaultSpiralCatalogLinks(StoreOf(load))

    @Test
    fun `a template the catalogue has opens the room picker for it`() = runTest {
        assertThat(links().resolve("dots")).isEqualTo(SpiralCatalogLinkTarget.Template("dots"))
    }

    @Test
    fun `an id the catalogue doesn't list is not in the catalogue, as Rust says, with no rule of Kotlin's`() = runTest {
        // P4's «unknown tpl id»: a card's app id and an id in capitals are unknown to Rust, and Kotlin hands them over as they came
        for (id in listOf("tpl-dots", "DOTS", "nope")) {
            assertThat(links().resolve(id)).isEqualTo(SpiralCatalogLinkTarget.NotInCatalogue)
        }
        assertThat(asked).containsExactly("tpl-dots", "DOTS", "nope").inOrder()
    }

    @Test
    fun `a template on a newer runtime needs a newer version of the app`() = runTest {
        // P4's «an item on runtime 2»
        assertThat(links().resolve("later")).isEqualTo(SpiralCatalogLinkTarget.NeedsUpdate)
    }

    @Test
    fun `an index of a newer format needs a newer version too, and nothing is resolved`() = runTest {
        assertThat(links { SpiralCatalogLoad.NeedsUpdate }.resolve("dots")).isEqualTo(SpiralCatalogLinkTarget.NeedsUpdate)
        assertThat(asked).isEmpty()
    }

    @Test
    fun `a catalogue that can't be fetched is a failure, never not in the catalogue`() = runTest {
        assertThat(links { SpiralCatalogLoad.Failed }.resolve("dots")).isEqualTo(SpiralCatalogLinkTarget.Failed)
        assertThat(asked).isEmpty()
    }
}

private class StoreOf(private val load: suspend () -> SpiralCatalogLoad) : SpiralCatalogStore {
    override suspend fun load() = load.invoke()

    override suspend fun still(item: SpiralCatalogItem): ByteArray? = lambdaError()

    override suspend fun module(item: SpiralCatalogItem): ByteArray? = lambdaError()
}
