/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.json

/**
 * Whether [json] nests deeper than anything Spiral reads. Anyone may send an event nested tens of thousands deep, and the parser recurses.
 */
fun isJsonNestedTooDeep(json: String): Boolean {
    var depth = 0
    var isInString = false
    var isEscaped = false
    for (character in json) {
        when {
            isEscaped -> isEscaped = false
            isInString -> when (character) {
                '\\' -> isEscaped = true
                '"' -> isInString = false
            }
            else -> when (character) {
                '"' -> isInString = true
                '[', '{' -> if (++depth > MAX_DEPTH) return true
                ']', '}' -> depth--
            }
        }
    }
    return false
}

private const val MAX_DEPTH = 64
