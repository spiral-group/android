/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.fixtures

import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.agents.api.tools.ToolsRowLine
import io.element.android.libraries.agents.test.FakeRoomToolsRules

/**
 * The SDK's tools rows as these tests need them: a tools event that says it changed something has one row, any other none. The rows
 * themselves are the SDK's, proven by its vectors.
 */
internal fun aToolsRules() = FakeRoomToolsRules(
    stateRowResult = { json, _, _, _ -> ToolsRow(listOf(ToolsRowLine.Updated), isByYou = false).takeIf { json?.contains("\"action\"") == true } },
    fallbackRowResult = { json, _, _ -> ToolsRow(listOf(ToolsRowLine.Updated), isByYou = false).takeIf { json?.contains("\"action\"") == true } },
)
