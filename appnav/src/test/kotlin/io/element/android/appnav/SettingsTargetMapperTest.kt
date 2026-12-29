/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav

import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.preferences.api.PreferencesEntryPoint.InitialTarget
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.A_USER_NAME
import org.junit.Test

class SettingsTargetMapperTest {
    private val user = MatrixUser(A_USER_ID, A_USER_NAME)

    @Test
    fun `every page of the settings has its own place`() {
        val pages = mapOf(
            SettingsTarget.EditProfile to InitialTarget.EditProfile(user),
            SettingsTarget.PhoneNumber to InitialTarget.PhoneNumber,
            SettingsTarget.ScreenLock to InitialTarget.ScreenLock,
            SettingsTarget.Security to InitialTarget.Security,
            SettingsTarget.YourData to InitialTarget.YourData,
            SettingsTarget.Privacy to InitialTarget.ModerationAndSafety,
            SettingsTarget.Notifications to InitialTarget.NotificationSettings,
            SettingsTarget.AppearanceAndMedia to InitialTarget.MediaSettings,
            SettingsTarget.About to InitialTarget.About,
            SettingsTarget.SignOut to InitialTarget.SignOut,
            SettingsTarget.DeleteAccount to InitialTarget.AccountDeactivation,
            SettingsTarget.DeveloperSettings to InitialTarget.DeveloperSettings,
        )
        pages.forEach { (target, initialTarget) ->
            assertThat(target.toNavTarget(user)).isEqualTo(LoggedInFlowNode.NavTarget.Settings(initialTarget))
        }
        assertThat(SettingsTarget.entries - pages.keys).containsExactly(SettingsTarget.Encryption, SettingsTarget.InviteToSpiral)
    }

    @Test
    fun `Invite to Spiral is its own screen over Home`() {
        assertThat(SettingsTarget.InviteToSpiral.toNavTarget(user)).isEqualTo(LoggedInFlowNode.NavTarget.SpiralInvite)
    }

    @Test
    fun `encryption is the chat backup`() {
        assertThat(SettingsTarget.Encryption.toNavTarget(user)).isEqualTo(LoggedInFlowNode.NavTarget.SecureBackup())
    }
}
