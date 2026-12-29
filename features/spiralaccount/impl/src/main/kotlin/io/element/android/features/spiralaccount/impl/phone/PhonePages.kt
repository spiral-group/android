/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.phone

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.browser.customtabs.CustomTabsClient
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.binding
import io.element.android.features.links.api.PhonePageReturns
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.features.spiralaccount.impl.owner.openIdentityPageInBrowser
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.flow.first
import timber.log.Timber
import kotlin.time.Duration.Companion.minutes

/** The browser's page that confirms a phone number, and the way back to it while it is open. */
interface PhonePages {
    /** The account's page is still open, its link can still live, and [resume] can bring it back. */
    fun isOpen(sessionId: SessionId): Boolean

    /**
     * Brings the account's open page to the front, as the person left it; false when there is none, and when its tab isn't in it: minimised to a
     * card, which only a touch on the card opens again, or closed since.
     */
    fun resume(sessionId: SessionId): Boolean

    /** Opens [url], in the place of any page there is; false when no browser could show it. */
    suspend fun open(sessionId: SessionId, url: String): Boolean
}

/**
 * The page is found among the app's own tasks, so it is found by a new process too, and it is gone here as soon as it is gone there. Nothing of it
 * is kept elsewhere.
 *
 * With the app's own PIN set it isn't in the recent apps, where Spiral shows nothing of itself then, and the browser's window would: the way back
 * to it is the number's page alone.
 */
@ContributesBinding(AppScope::class, binding = binding<PhonePages>())
@ContributesBinding(AppScope::class, binding = binding<PhonePageReturns>())
class DefaultPhonePages(
    @ApplicationContext private val context: Context,
    private val lockScreenService: LockScreenService,
    private val tasks: PhonePageTasks,
) : PhonePages, PhonePageReturns {
    override fun isOpen(sessionId: SessionId): Boolean = pageWithTab(sessionId) != null

    override fun resume(sessionId: SessionId): Boolean {
        val page = pageWithTab(sessionId) ?: return false
        return runCatchingExceptions { page.moveToFront() }
            .onFailure { Timber.w("The page to confirm a phone number is gone: ${it.javaClass.simpleName}") }
            .isSuccess
    }

    override suspend fun open(sessionId: SessionId, url: String): Boolean {
        tasks.close { true }
        // A browser that has no tabs to give opens the page as any other, in its own window: there is no way back to it from here
        if (CustomTabsClient.getPackageName(context, null) == null) return openIdentityPageInBrowser(context, url)
        val page = PhonePageActivity.intent(context, url, sessionId.value, SystemClock.elapsedRealtime())
        if (lockScreenService.isPinSetup().first()) page.addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        context.startActivity(page)
        return true
    }

    override fun onReturned(userId: String) = tasks.close { PhonePageActivity.isOf(it, userId) }

    private fun pageWithTab(sessionId: SessionId): ActivityManager.AppTask? = tasks.first { page ->
        PhonePageActivity.isLive(page, sessionId.value, SystemClock.elapsedRealtime(), LINK_LIFE.inWholeMilliseconds)
    }?.takeUnless(tasks::isWithoutTab)

    private companion object {
        val LINK_LIFE = 15.minutes
    }
}
