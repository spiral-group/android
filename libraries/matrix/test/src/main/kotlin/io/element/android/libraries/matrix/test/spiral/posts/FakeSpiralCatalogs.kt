/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.posts

import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalog
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogParse
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogResolution
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogSection
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogs
import io.element.android.tests.testutils.lambda.lambdaError

/** Every answer is the test's, canned from P4's vectors; none is the SDK's rule. Each call is recorded. */
class FakeSpiralCatalogs(
    private val parseResult: (String, List<String>) -> SpiralCatalogParse = { _, _ -> lambdaError() },
    private val maxBytesResult: () -> Long = { 4L * 1024 * 1024 },
    private val maxFileBytesResult: () -> Long = { 2L * 1024 * 1024 },
    private val templateTitleResult: (String, String, List<String>) -> String? = { _, _, _ -> lambdaError() },
    private val digestMatchesResult: (ByteArray, String) -> Boolean = { _, _ -> lambdaError() },
) : SpiralCatalogs {
    val parsed = mutableListOf<Pair<String, List<String>>>()
    val titleLookups = mutableListOf<Triple<String, String, List<String>>>()
    val digestChecks = mutableListOf<Pair<ByteArray, String>>()

    override fun parse(indexJson: String, languages: List<String>): SpiralCatalogParse {
        parsed += indexJson to languages
        return parseResult(indexJson, languages)
    }

    override fun maxBytes(): Long = maxBytesResult()

    override fun maxFileBytes(): Long = maxFileBytesResult()

    override fun templateTitle(storedTitlesJson: String, appId: String, languages: List<String>): String? {
        titleLookups += Triple(storedTitlesJson, appId, languages)
        return templateTitleResult(storedTitlesJson, appId, languages)
    }

    override fun digestMatches(bytes: ByteArray, expected: String): Boolean {
        digestChecks += bytes to expected
        return digestMatchesResult(bytes, expected)
    }
}

/** A catalogue whose every answer is the test's. Searches and shelf orders asked are recorded. */
class FakeSpiralCatalog(
    private val itemsResult: () -> List<SpiralCatalogItem> = { lambdaError() },
    private val sectionsResult: (Int?) -> List<SpiralCatalogSection> = { lambdaError() },
    private val resolveResult: (String) -> SpiralCatalogResolution = { lambdaError() },
    private val searchResult: (String, Int?, String?) -> List<SpiralCatalogItem>? = { _, _, _ -> lambdaError() },
    private val introductionResult: () -> List<SpiralCatalogItem> = { lambdaError() },
    private val newItemsResult: () -> List<SpiralCatalogItem> = { lambdaError() },
    private val titlesJsonResult: () -> String = { lambdaError() },
) : SpiralCatalog {
    val sectionsAsked = mutableListOf<Int?>()
    val searches = mutableListOf<Triple<String, Int?, String?>>()

    override fun items() = itemsResult()

    override fun sections(people: Int?): List<SpiralCatalogSection> {
        sectionsAsked += people
        return sectionsResult(people)
    }

    override fun resolve(id: String) = resolveResult(id)

    override fun search(query: String, people: Int?, sectionId: String?): List<SpiralCatalogItem>? {
        searches += Triple(query, people, sectionId)
        return searchResult(query, people, sectionId)
    }

    override fun introduction() = introductionResult()

    override fun newItems() = newItemsResult()

    override fun titlesJson() = titlesJsonResult()
}
