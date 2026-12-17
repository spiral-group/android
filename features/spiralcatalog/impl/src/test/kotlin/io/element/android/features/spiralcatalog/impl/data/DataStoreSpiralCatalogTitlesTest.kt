/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalogs
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * I7 row 11, § 2.5: the titles a `tpl-` card shows are the last catalogue read's, kept on the phone, and looked up by P4 in the app's
 * languages. The lookup's answers are P4's `catalog_title` vectors.
 */
class DataStoreSpiralCatalogTitlesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { PreferencesFile(folder.root) }

    @After
    fun tearDown() = runBlocking { file.close() }

    @Test
    fun `nothing kept leaves the post's own title`() = runTest {
        // Vector «nothing kept»: stored "", any app id, title null
        val catalogs = FakeSpiralCatalogs(
            templateTitleResult = { stored, _, _ ->
                check(stored.isEmpty()) { "nothing was kept" }
                null
            },
        )
        val titles = DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("uk") })

        assertThat(titles.title("tpl-who-wheel")).isNull()
    }

    @Test
    fun `the kept titles are looked up through P4 in the app's languages`() = runTest {
        // Vector «a template from uk-UA»: uk-UA reads as uk, in Rust
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> "Колесо «Хто?»" })
        val titles = DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("uk-UA") })

        titles.keep(KEPT)

        assertThat(titles.title("tpl-who-wheel")).isEqualTo("Колесо «Хто?»")
        assertThat(catalogs.titleLookups).containsExactly(Triple(KEPT, "tpl-who-wheel", listOf("uk-UA")))
    }

    @Test
    fun `a later read's titles replace what was kept`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> "Dots and boxes" })
        val titles = DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("en") })

        titles.keep(KEPT)
        titles.keep(LATER)
        titles.title("tpl-dots")

        assertThat(catalogs.titleLookups.single().first).isEqualTo(LATER)
    }

    @Test
    fun `the titles are still there after the app restarts`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> "Who's-it wheel" })
        DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("en") }).keep(KEPT)

        val afterRestart = DataStoreSpiralCatalogTitles(file.restart(), catalogs, languages = { listOf("en") })

        assertThat(afterRestart.title("tpl-who-wheel")).isEqualTo("Who's-it wheel")
        assertThat(catalogs.titleLookups.single()).isEqualTo(Triple(KEPT, "tpl-who-wheel", listOf("en")))
    }

    private companion object {
        // A part of P4's titles_json() of «today's catalogue, read in Ukrainian», as it writes it
        const val KEPT = """{"dots":{"en":"Dots and boxes","ru":"Точки и квадраты","uk":"Крапки й квадрати"},""" +
            """"who-wheel":{"en":"Who's-it wheel","ru":"Колесо «Кто?»","uk":"Колесо «Хто?»"}}"""
        const val LATER = """{"dots":{"en":"Dots and boxes","uk":"Крапки й квадрати"}}"""
    }
}
