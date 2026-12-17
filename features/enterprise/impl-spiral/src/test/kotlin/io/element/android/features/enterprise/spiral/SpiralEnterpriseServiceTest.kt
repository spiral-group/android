/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.enterprise.spiral

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.features.enterprise.api.BugReportUrl
import io.element.android.libraries.matrix.api.accountprovider.AccountProvider
import io.element.android.libraries.matrix.api.accountprovider.matrixOrgAccountProvider
import io.element.android.libraries.matrix.test.A_SESSION_ID
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralEnterpriseServiceTest {
    private val service = SpiralEnterpriseService()

    @Test
    fun `Spiral's homeserver is the only account provider`() = runTest {
        val accountProvider = service.accountProviderAllowList().single()
        assertThat(service.canConnectToAnyAccountProvider()).isFalse()
        assertThat(accountProvider.friendlyServerName()).isEqualTo(SpiralEnvironment.SERVER_NAME)
        assertThat(accountProvider.serverNameOrBaseUrl()).isEqualTo(
            when (SpiralEnvironment.server) {
                SpiralEnvironment.Server.PROD,
                SpiralEnvironment.Server.STAGING -> SpiralEnvironment.SERVER_NAME
                SpiralEnvironment.Server.DEV -> "http://localhost:8008"
            }
        )
    }

    @Test
    fun `only Spiral's homeserver can be connected to`() = runTest {
        val accountProvider = service.accountProviderAllowList().single()
        assertThat(service.isAllowedToConnectToAccountProvider(accountProvider)).isTrue()
        assertThat(service.isAllowedToConnectToAccountProvider(AccountProvider.Generic(accountProvider.serverNameOrBaseUrl()))).isTrue()
        assertThat(service.isAllowedToConnectToAccountProvider(matrixOrgAccountProvider)).isFalse()
        assertThat(service.isAllowedToConnectToAccountProvider(AccountProvider.Generic("${SpiralEnvironment.SERVER_NAME}.example.org"))).isFalse()
        assertThat(service.isAllowedToConnectToAccountProvider(AccountProvider.Generic("element.io"))).isFalse()
    }

    @Test
    fun `Element Pro is never enforced and nobody is an enterprise user`() = runTest {
        assertThat(service.isElementProEnforced(SpiralEnvironment.SERVER_NAME)).isFalse()
        assertThat(service.isEnterpriseUser(A_SESSION_ID)).isFalse()
    }

    @Test
    fun `Firebase pushes go through Spiral's gateway, UnifiedPush keeps the default of upstream`() {
        assertThat(service.firebasePushGateway()).isEqualTo(SpiralEnvironment.PUSH_GATEWAY_URL)
        assertThat(service.unifiedPushDefaultPushGateway()).isNull()
    }

    @Test
    fun `bug reports are disabled`() = runTest {
        service.bugReportUrlFlow(null).test {
            assertThat(awaitItem()).isEqualTo(BugReportUrl.Disabled)
            awaitComplete()
        }
        service.bugReportUrlFlow(A_SESSION_ID).test {
            assertThat(awaitItem()).isEqualTo(BugReportUrl.Disabled)
            awaitComplete()
        }
    }

    @Test
    fun `the brand color cannot be overridden`() = runTest {
        service.overrideBrandColor(A_SESSION_ID, "#FF0000")
        service.brandColorsFlow(A_SESSION_ID).test {
            assertThat(awaitItem()).isNull()
            awaitComplete()
        }
        service.semanticColorsFlow(A_SESSION_ID).test {
            assertThat(awaitItem()).isEqualTo(SemanticColorsLightDark.default)
            awaitComplete()
        }
    }
}
