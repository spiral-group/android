/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl

import android.app.Activity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import io.element.android.features.enterprise.api.AppStartupHook
import io.element.android.features.lockscreen.api.LockScreenLockState
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.libraries.di.annotations.AppCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The age check at the app's start, beside its restore: nothing waits for it. */
@ContributesIntoSet(AppScope::class)
class AgeCheckStartupHook(
    private val ageCheck: DefaultAgeCheck,
    private val effects: AppClosedEffects,
    private val lockScreenService: LockScreenService,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
) : AppStartupHook {
    override suspend fun onAppStartup(activity: Activity) {
        effects.start()
        (activity as? LifecycleOwner)?.lifecycle?.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                ageCheck.setActivity(activity)
                // Behind the app's PIN the store's page would come over it: the unlocked app is resumed again, and that resume is the start
                if (lockScreenService.lockState.value == LockScreenLockState.Locked) return
                appCoroutineScope.launch { ageCheck.checkAtLaunch() }
            }
        })
    }
}
