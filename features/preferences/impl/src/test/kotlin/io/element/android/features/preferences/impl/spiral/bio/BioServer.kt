/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.bio

import io.element.android.libraries.matrix.test.AN_EXCEPTION
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralProfileFieldsService
import io.element.android.libraries.spiralrules.profile.FeedBio

/** The server's side of the bio: what it answers, and what it was asked, in order. */
internal class BioServer(
    var canSet: Result<Boolean> = Result.success(true),
    var bio: Result<String?> = Result.success(null),
    var write: Result<Unit> = Result.success(Unit),
) {
    val calls = mutableListOf<String>()
    val writes get() = calls.filterNot { it == "canSet" || it == "get" }

    private fun <T> answer(field: String, call: String, result: Result<T>): Result<T> {
        check(field == FeedBio.FIELD_NAME)
        calls += call
        return result
    }

    val client = FakeSpiralClient(
        profileFields = FakeSpiralProfileFieldsService(
            canSetResult = { answer(it, "canSet", canSet) },
            getResult = { answer(it, "get", bio) },
            setResult = { field, value -> answer(field, "set $value", write) },
            deleteResult = { answer(it, "delete", write) },
        )
    )

    companion object {
        val failure = Result.failure<Nothing>(AN_EXCEPTION)
    }
}
