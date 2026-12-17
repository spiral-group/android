/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import io.element.android.features.preferences.api.NotificationSettingsSection
import io.element.android.libraries.di.SessionScope

/** The notification settings' parts from other features: empty until A21 and A13 bring theirs. */
@BindingContainer
@ContributesTo(SessionScope::class)
interface NotificationSettingsSectionBindings {
    @Multibinds(allowEmpty = true)
    fun notificationSettingsSections(): Set<NotificationSettingsSection>
}
