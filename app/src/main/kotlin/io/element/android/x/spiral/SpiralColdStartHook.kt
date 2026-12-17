/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.appnav.spiral.SpiralSessionPrewarm
import io.element.android.compound.theme.Theme
import io.element.android.compound.theme.mapToTheme
import io.element.android.features.enterprise.api.AppStartupHook
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What a cold start begins as the activity is created (cold-start-research.md § 5 rows 4 and 5): the latest session's restore, and
 * the system told the in-app theme. The hook runs on the main thread from `MainActivity.onCreate` and only starts the work on the app's
 * scope, so the activity's end doesn't cancel it, and off the main thread: the app's scope runs there, where each step of the restore
 * would wait for the first frame. Only a launch the person made calls it: a process born from a push or a call has no `MainActivity`.
 */
@ContributesIntoSet(AppScope::class)
class SpiralColdStartHook(
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val sessionPrewarm: SpiralSessionPrewarm,
    private val nightModeSync: SpiralNightModeSync,
    private val dispatchers: CoroutineDispatchers,
) : AppStartupHook {
    override suspend fun onAppStartup(activity: Activity) {
        appCoroutineScope.launch(dispatchers.io) { sessionPrewarm.prewarm() }
        nightModeSync.start()
    }
}

/**
 * Tells the system the theme chosen in the app, at each start and when it changes, so that the next cold start's splash and first frame
 * are drawn in it: the system splash can't read the app's own setting (API 31+, `UiModeManager.setApplicationNightMode`). Below API 31
 * only the system's dark mode applies to the splash, and one mismatched frame is possible. Off the main thread, which the cold start's
 * first frame needs, and only when the mode differs from the one last told: the system keeps it between starts.
 */
@SingleIn(AppScope::class)
@Inject
class SpiralNightModeSync(
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val appPreferencesStore: AppPreferencesStore,
    @ApplicationContext private val context: Context,
    private val dispatchers: CoroutineDispatchers,
) {
    private val isStarted = AtomicBoolean(false)

    /** Once per process: the activity is made again by a launch, the sync goes on from the first. */
    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        start { mode -> context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode) }
    }

    internal fun start(setApplicationNightMode: (Int) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !isStarted.compareAndSet(false, true)) return
        appCoroutineScope.launch(dispatchers.io) {
            val told = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            follow(lastTold = told.getInt(LAST_TOLD, NOT_TOLD)) { mode ->
                setApplicationNightMode(mode)
                told.edit { putInt(LAST_TOLD, mode) }
            }
        }
    }

    /** Gives [setApplicationNightMode] the in-app theme's mode now and at each change, unless it is [lastTold] already. */
    internal suspend fun follow(lastTold: Int, setApplicationNightMode: (Int) -> Unit) {
        var told = lastTold
        appPreferencesStore.getThemeFlow()
            // Black is dark for the system, whether it is offered or not
            .mapToTheme(allowBlackTheme = true)
            .map(::applicationNightMode)
            .collect { mode ->
                if (mode == told) return@collect
                runCatchingExceptions { setApplicationNightMode(mode) }
                    .onSuccess { told = mode }
                    .onFailure { Timber.w(it, "The system couldn't be told the app's theme") }
            }
    }

    internal companion object {
        const val PREFERENCES = "spiral_night_mode"
        const val LAST_TOLD = "last_told"

        /** No mode yet: none of `UiModeManager`'s, which are 0 to 3. */
        const val NOT_TOLD = -1
    }
}

/** The system's application night mode for the in-app [theme]: "auto" follows the system's own. */
internal fun applicationNightMode(theme: Theme): Int = when (theme) {
    Theme.System -> UiModeManager.MODE_NIGHT_AUTO
    Theme.Light -> UiModeManager.MODE_NIGHT_NO
    Theme.Dark, Theme.Black -> UiModeManager.MODE_NIGHT_YES
}
