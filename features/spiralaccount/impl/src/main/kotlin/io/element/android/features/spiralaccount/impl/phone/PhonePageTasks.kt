/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.phone

import android.app.ActivityManager
import android.app.ActivityManager.AppTask
import android.content.Context
import android.content.Intent
import androidx.core.content.getSystemService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.binding
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup

/**
 * The tasks of the pages that confirm a phone number, among the app's own. A page goes with its account too: it has the account's name and the number
 * the person typed. Apart from [DefaultPhonePages], as the session store makes its clean-ups.
 */
@ContributesIntoSet(AppScope::class, binding = binding<SessionRemovalCleanup>())
class PhonePageTasks(
    @ApplicationContext private val context: Context,
) : SessionRemovalCleanup {
    fun first(isWanted: (Intent) -> Boolean): AppTask? = all().firstOrNull { (_, page) -> isWanted(page) }?.first

    /** The tab stands over the page's own activity in its task; without it that activity has nothing to show. */
    fun isWithoutTab(page: AppTask): Boolean =
        runCatchingExceptions { page.taskInfo?.topActivity }.getOrNull()?.className == PhonePageActivity::class.java.name

    fun close(isWanted: (Intent) -> Boolean) = all().forEach { (task, page) ->
        if (isWanted(page)) runCatchingExceptions { task.finishAndRemoveTask() }
    }

    fun hideFromRecents() = all().forEach { (task, _) -> runCatchingExceptions { task.setExcludeFromRecents(true) } }

    override suspend fun onSessionRemoved(userId: String) = close { PhonePageActivity.isOf(it, userId) }

    /** With the intent each was opened by. A task that goes meanwhile says so by an exception. */
    private fun all(): List<Pair<AppTask, Intent>> = context.getSystemService<ActivityManager>()?.appTasks.orEmpty()
        .mapNotNull { task -> runCatchingExceptions { task.taskInfo?.baseIntent }.getOrNull()?.let { task to it } }
        .filter { (_, intent) -> PhonePageActivity.isPage(intent) }
}
