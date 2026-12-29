/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav

import io.element.android.features.hometabs.api.SettingsTarget
import io.element.android.features.preferences.api.PreferencesEntryPoint.InitialTarget
import io.element.android.libraries.matrix.api.user.MatrixUser

/** What a page of the Settings tab is over Home. */
internal fun SettingsTarget.toNavTarget(currentUser: MatrixUser): LoggedInFlowNode.NavTarget = when (this) {
    SettingsTarget.EditProfile -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.EditProfile(currentUser))
    SettingsTarget.InviteToSpiral -> LoggedInFlowNode.NavTarget.SpiralInvite
    SettingsTarget.PhoneNumber -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.PhoneNumber)
    SettingsTarget.Encryption -> LoggedInFlowNode.NavTarget.SecureBackup()
    SettingsTarget.ScreenLock -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.ScreenLock)
    SettingsTarget.Security -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.Security)
    SettingsTarget.YourData -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.YourData)
    SettingsTarget.Privacy -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.ModerationAndSafety)
    SettingsTarget.Notifications -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.NotificationSettings)
    SettingsTarget.AppearanceAndMedia -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.MediaSettings)
    SettingsTarget.About -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.About)
    SettingsTarget.SignOut -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.SignOut)
    SettingsTarget.DeleteAccount -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.AccountDeactivation)
    SettingsTarget.DeveloperSettings -> LoggedInFlowNode.NavTarget.Settings(InitialTarget.DeveloperSettings)
}
