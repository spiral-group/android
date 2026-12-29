/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.owner

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import timber.log.Timber

/** Opens the identity page (W10 § 8.2): a Custom Tab, ephemeral when asked and the browser can. */
fun interface IdentityPageOpener {
    /** False when no browser could show it. */
    fun open(url: String, ephemeral: Boolean): Boolean
}

fun interface IdentityPageOpenerProvider {
    @Composable
    fun rememberIdentityPageOpener(): IdentityPageOpener
}

@ContributesBinding(AppScope::class)
class DefaultIdentityPageOpenerProvider : IdentityPageOpenerProvider {
    @Composable
    override fun rememberIdentityPageOpener(): IdentityPageOpener {
        val context = LocalContext.current
        return remember(context) { CustomTabIdentityPageOpener(context.findActivity()) }
    }
}

private class CustomTabIdentityPageOpener(private val activity: Activity?) : IdentityPageOpener {
    override fun open(url: String, ephemeral: Boolean): Boolean = activity != null && openIdentityPage(activity, url, ephemeral)
}

/** With a [requestCode] the [activity] gets the browser's result once the tab is closed; a minimised tab gives none. */
internal fun openIdentityPage(activity: Activity, url: String, ephemeral: Boolean, requestCode: Int? = null): Boolean {
    // A browser named by its package, without a warmed session: a verified App Link of our host can't take the page back to the app
    val browser = CustomTabsClient.getPackageName(activity, null) ?: return false.also { Timber.w("No browser for the identity page") }
    val canBeEphemeral = ephemeral && CustomTabsClient.isEphemeralBrowsingSupported(activity, browser)
    if (ephemeral && !canBeEphemeral) Timber.i("The browser keeps no ephemeral tab: the identity page opens in an ordinary one")
    val intent = CustomTabsIntent.Builder()
        .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
        .setEphemeralBrowsingEnabled(canBeEphemeral)
        .build()
    intent.intent.setPackage(browser)
    return try {
        if (requestCode == null) {
            intent.launchUrl(activity, url.toUri())
        } else {
            activity.startActivityForResult(intent.intent.setData(url.toUri()), requestCode, intent.startAnimationBundle)
        }
        true
    } catch (exception: ActivityNotFoundException) {
        Timber.w(exception, "The browser refused the identity page")
        false
    }
}

/** For a phone whose browsers have no tabs to give: the page in the default one's own window. */
internal fun openIdentityPageInBrowser(context: Context, url: String): Boolean = try {
    val browser = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { selector = browser })
    true
} catch (exception: ActivityNotFoundException) {
    Timber.w("No browser for the identity page: ${exception.javaClass.simpleName}")
    false
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
