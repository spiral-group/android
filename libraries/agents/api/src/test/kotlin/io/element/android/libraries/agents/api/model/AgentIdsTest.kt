/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AgentIdsTest {
    @Test
    fun `an id is lower-case`() {
        assertThat(AgentId.of("01933F2A").value).isEqualTo("01933f2a")
        assertThat(ApprovalId.of("AP1")).isEqualTo(ApprovalId.of("ap1"))
        assertThat(VerificationId.of("V1").toString()).isEqualTo("v1")
    }

    @Test
    fun `what isn't an id of Matrix's is none`() {
        assertThat("b".toUserIdOrNull()).isNull()
        assertThat("".toRoomIdOrNull()).isNull()
        assertThat("@b:s".toUserIdOrNull()?.value).isEqualTo("@b:s")
        assertThat("!r:s".toRoomIdOrNull()?.value).isEqualTo("!r:s")
    }
}
