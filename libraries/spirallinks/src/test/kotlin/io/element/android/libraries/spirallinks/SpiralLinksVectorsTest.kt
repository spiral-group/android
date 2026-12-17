/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spirallinks

import com.google.common.truth.Expect
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test

/** W2 § 13.1–13.4 and the feed links of W12 § 13: the output of the iOS parsers, unless the file says otherwise. */
class SpiralLinksVectorsTest {
    @get:Rule val expect: Expect = Expect.create()

    private val prod = SpiralLinks("spiral.md")
    private val staging = SpiralLinks("staging.spiral.md")

    @Test
    fun `the links of spiral md`() = parseVectors("parse_spiral_md.json", prod, count = 136)

    @Test
    fun `the links of staging`() = parseVectors("parse_staging.json", staging, count = 6)

    @Test
    fun `the links Android reads in its own way`() = parseVectors("parse_android_only.json", prod, count = 3)

    @Test
    fun `the links of the feed`() {
        val cases = vectors("feed_links.json").jsonObject.getValue("feedLink").jsonArray
        assertThat(cases).hasSize(8)
        for (case in cases) {
            val (url, id) = case.jsonArray.map { it.text }
            expect.withMessage(url).that((prod.parse(url!!) as? SpiralRoute.FeedPost)?.id).isEqualTo(id)
        }
    }

    @Test
    fun `a parsed link is written and read back as the same route`() {
        val urls = vectors("parse_spiral_md.json").jsonArray.map { it.jsonArray.first().text!! }
        val routes = urls.mapNotNull(prod::parse)
        assertThat(routes).isNotEmpty()
        for (route in routes) {
            expect.that(prod.parse(prod.webUrl(route)!!)).isEqualTo(route)
            expect.that(prod.parse(prod.schemeUrl(route)!!)).isEqualTo(route)
        }
    }

    @Test
    fun `the links the app writes`() {
        val cases = vectors("build.json").jsonArray
        assertThat(cases).hasSize(13)
        for (case in cases.map { it.jsonObject }) {
            val user = case["user"].text
            val room = case["room"].text
            val event = case["event"].text
            val route = when {
                user != null -> prod.userRoute(user)
                event != null -> prod.eventRoute(room!!, event)
                else -> prod.roomRoute(room!!, case["alias"].text)
            }
            val out = case.getValue("out")
            val expected = if (out is JsonNull) null else out.jsonArray.map { it.text }
            expect.withMessage("$case").that(route?.let { listOf(prod.webUrl(it), prod.schemeUrl(it)) }).isEqualTo(expected)
        }
    }

    private fun parseVectors(file: String, links: SpiralLinks, count: Int) {
        val cases = vectors(file).jsonArray
        assertThat(cases).hasSize(count)
        for (case in cases) {
            val url = case.jsonArray.first().text!!
            expect.withMessage(url).that(links.parse(url)).isEqualTo(expectedRoute(case.jsonArray))
        }
    }

    private fun expectedRoute(case: JsonArray): SpiralRoute? {
        val kind = case[1].text ?: return null
        val value = case[2].text!!
        return when (kind) {
            "user" -> SpiralRoute.User(value)
            "roomAlias" -> SpiralRoute.RoomAlias(value)
            "room" -> SpiralRoute.Room(value)
            "event" -> SpiralRoute.Event(value, case[3].text!!)
            "invite" -> SpiralRoute.Invite(value)
            "catalog" -> SpiralRoute.CatalogTemplate(value)
            "feedPost" -> SpiralRoute.FeedPost(value)
            else -> error("Unknown kind $kind")
        }
    }
}
