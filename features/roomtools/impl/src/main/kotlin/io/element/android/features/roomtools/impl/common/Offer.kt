/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.common

import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.agents.api.tools.ToolOffer

/**
 * What this build offers of a catalog: only kinds that fire here (`available_tool_kinds`), and never call translation, which isn't in
 * this version (AD38). One armed on another device is still listed, and can be turned off.
 */
internal fun RoomToolsRules.offered(catalog: ToolCatalog): ToolOffer =
    offer(catalog.availableToolKinds.filter { kindFromWire(it) != RoomToolKind.LiveTranslate })
