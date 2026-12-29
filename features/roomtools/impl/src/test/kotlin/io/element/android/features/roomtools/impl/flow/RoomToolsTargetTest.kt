/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.flow

import com.google.common.truth.Truth.assertThat
import io.element.android.features.roomtools.api.RoomToolsTarget
import io.element.android.features.roomtools.impl.AN_AGENT
import io.element.android.features.roomtools.impl.RoomToolsFlowNode
import io.element.android.features.roomtools.impl.toNavTarget
import io.element.android.libraries.agents.api.tools.RoomToolKind
import org.junit.Test

class RoomToolsTargetTest {
    @Test
    fun `a way in to a new call translation opens its own page, any other its form`() {
        assertThat(RoomToolsTarget.NewTool(AN_AGENT, RoomToolKind.LiveTranslate).toNavTarget())
            .isEqualTo(RoomToolsFlowNode.NavTarget.CallTranslation(AN_AGENT))
        assertThat(RoomToolsTarget.NewTool(AN_AGENT, RoomToolKind.Simplify).toNavTarget())
            .isEqualTo(RoomToolsFlowNode.NavTarget.Form(AN_AGENT, RoomToolKind.Simplify, toolId = null))
    }
}
