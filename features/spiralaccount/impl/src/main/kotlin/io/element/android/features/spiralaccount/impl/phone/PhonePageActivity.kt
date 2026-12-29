/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import io.element.android.features.spiralaccount.impl.owner.openIdentityPage

/**
 * Under the browser's tab with the page that confirms a phone number, in a task of its own. The code comes in Telegram, and the person comes back
 * from there by the launcher's icon as well: that clears everything over MainActivity (`singleTask`), and a tab there would go with its page.
 *
 * It has nothing to show, and comes into view for one of two reasons. The tab was closed: the browser then gives a result, and the task ends. Or
 * the tab was minimised to a card, which is what a person does on the way to Telegram: there is no result, and the task has to stay, as the card goes
 * with it and opens back into it.
 *
 * Some browsers give their result at once, as they hand the page over to a window of their own. Such a result says nothing about the tab, and none
 * comes later: with them it ends whenever it comes into view again.
 */
class PhonePageActivity : Activity() {
    private var isTabClosed = false
    private var hasEarlyResult = false

    /** The tab has stood over it: the next time it comes into view the tab isn't there. */
    private var hasBeenCovered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasBeenCovered = savedInstanceState != null
        hasEarlyResult = savedInstanceState?.getBoolean(STATE_EARLY_RESULT) == true
        val url = intent.getStringExtra(EXTRA_URL)
        if (!hasBeenCovered && (url == null || !openIdentityPage(this, url, ephemeral = false, requestCode = TAB))) leave()
    }

    @Deprecated("Activity's own results are enough for an activity without a screen")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (hasBeenCovered) isTabClosed = true else hasEarlyResult = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_EARLY_RESULT, hasEarlyResult)
    }

    override fun onStop() {
        super.onStop()
        hasBeenCovered = true
    }

    /** After the result, when there is one. */
    override fun onResume() {
        super.onResume()
        when {
            !hasBeenCovered -> Unit
            isTabClosed || hasEarlyResult -> leave()
            else -> {
                // Without the tab its picture there would be an empty window
                PhonePageTasks(this).hideFromRecents()
                showApp()
            }
        }
    }

    /** To the app, wherever this task was opened from last: from the recent apps the launcher would be under it. */
    private fun leave() {
        finishAndRemoveTask()
        showApp()
    }

    private fun showApp() {
        packageManager.getLaunchIntentForPackage(packageName)?.let(::startActivity)
    }

    companion object {
        private const val TAB = 1
        private const val STATE_EARLY_RESULT = "early_result"
        private const val EXTRA_URL = "url"
        private const val EXTRA_USER_ID = "user_id"
        private const val EXTRA_OPENED_AT = "opened_at"

        fun intent(context: Context, url: String, userId: String, openedAtMs: Long): Intent = Intent(context, PhonePageActivity::class.java)
            .putExtra(EXTRA_URL, url)
            .putExtra(EXTRA_USER_ID, userId)
            .putExtra(EXTRA_OPENED_AT, openedAtMs)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun isPage(intent: Intent): Boolean = intent.component?.className == PhonePageActivity::class.java.name

        fun isOf(intent: Intent, userId: String): Boolean = intent.getStringExtra(EXTRA_USER_ID) == userId

        /** Whether [intent] is a page of [userId] opened on `elapsedRealtime` no longer than [lifeMs] ago. */
        fun isLive(intent: Intent, userId: String, nowMs: Long, lifeMs: Long): Boolean {
            val openedAt = intent.getLongExtra(EXTRA_OPENED_AT, -1)
            return isOf(intent, userId) && openedAt >= 0 && nowMs - openedAt in 0 until lifeMs
        }
    }
}
