/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.androidutils.BuildConfig
import io.element.android.libraries.androidutils.R
import io.element.android.libraries.androidutils.system.toast
import io.element.android.libraries.androidutils.toast.ToastHelper
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.spirallinks.OwnUri
import io.element.android.libraries.spirallinks.SpiralLinks
import io.element.android.libraries.spirallinks.SpiralRoute

/**
 * Opens a page of the app's own host that the app has no screen for, in a browser named by its package (W2, § 5.5). A plain view intent
 * for such a URL would come straight back to the app, once it claims its host.
 *
 * It calls neither [openUrlInChromeCustomTab] nor `openUrlInExternalApp`: each falls back to the other, and either may come back here.
 */
fun interface OwnLinkBrowser {
    fun open(url: String)
}

@ContributesBinding(AppScope::class)
class DefaultOwnLinkBrowser(
    @ApplicationContext private val context: Context,
    private val toastHelper: ToastHelper,
) : OwnLinkBrowser {
    override fun open(url: String) {
        val intent = browserIntent(context, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toastHelper.show(R.string.error_no_compatible_app_found)
        }
    }
}

/**
 * The kinds of link this build has a screen for (W2, § 5.6). The guards below and the app's intent resolver read it: an https link of
 * another kind opens its web page, also when it is tapped inside the app. The feed post came with its page (A21 F3), the catalogue
 * template with the catalogue (I7c), in the same change as its line of the manifest: every kind has its screen now.
 */
object OwnLinkKinds {
    fun hasScreen(route: SpiralRoute): Boolean = when (route) {
        is SpiralRoute.User,
        is SpiralRoute.Room,
        is SpiralRoute.RoomAlias,
        is SpiralRoute.Event,
        is SpiralRoute.Invite,
        is SpiralRoute.FeedPost,
        is SpiralRoute.CatalogTemplate -> true
    }
}

/** What the app's own link carries to its activity. */
object OwnLinkIntent {
    /**
     * The link was tapped inside the app. It only chooses where a page opens (over the page the person is on, not from a tab's root),
     * never whether: the activity is exported, so anything else of the link is checked as from outside.
     */
    const val EXTRA_FROM_INSIDE = "io.element.android.spiral.extra.LINK_FROM_INSIDE"
}

/** Where a URL opened from inside the app goes. */
internal enum class OwnLinkTarget {
    /** Another app's or a site's: as upstream does. */
    NotOwn,

    /** Back to this app, which shows its screen, says it can't yet, or ignores a `spiral:` URL it can't read. */
    Self,

    /** A page of our host: a browser named by its package, never the app. */
    Browser,
}

/** The links of the build's own server, for the code here, which has no graph to ask. */
internal val buildSpiralLinks by lazy { SpiralLinks(BuildConfig.SPIRAL_LINK_HOST) }

internal fun ownLinkTarget(url: String, links: SpiralLinks): OwnLinkTarget = when (links.ownUri(url)) {
    OwnUri.None -> OwnLinkTarget.NotOwn
    // Whatever it holds: the app's intent resolver reads it, as it reads a link from outside
    OwnUri.Scheme -> OwnLinkTarget.Self
    OwnUri.Web -> if (links.parse(url)?.let(OwnLinkKinds::hasScreen) == true) OwnLinkTarget.Self else OwnLinkTarget.Browser
}

/**
 * Hands [url] to this app's own launcher activity by its component (W2, § 9.2). Not by package: that would still have to match the
 * intent filters, which don't take every form the parser does (`SPIRAL:`, `//@alice`), and the person would be told no app can open it.
 *
 * @return false when there is no such activity.
 */
fun routeToSelf(context: Context, url: String): Boolean {
    val component = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return false
    val intent = Intent(Intent.ACTION_VIEW, url.toUri()).setComponent(component)
        // Tapped inside the app: a page opens over where the person is, instead of from a tab's root (W12 § 6)
        .putExtra(OwnLinkIntent.EXTRA_FROM_INSIDE, true)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/** What [DefaultOwnLinkBrowser] does, without the graph, for the guards. */
internal fun openOwnPage(context: Context, url: String) {
    val intent = browserIntent(context, url)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        context.toast(R.string.error_no_compatible_app_found)
    }
}

/**
 * The guard of `openUrlInExternalApp`: an own link goes to the app or to a named browser.
 *
 * @return false when [url] isn't ours, and the caller opens it as before.
 */
internal fun openOwnLink(context: Context, url: String, links: SpiralLinks = buildSpiralLinks): Boolean {
    when (ownLinkTarget(url, links)) {
        OwnLinkTarget.NotOwn -> return false
        OwnLinkTarget.Self -> if (!routeToSelf(context, url)) context.toast(R.string.error_no_compatible_app_found)
        OwnLinkTarget.Browser -> openOwnPage(context, url)
    }
    return true
}

/** A Custom Tab of the browser that has them, else the system's browser. A selector and a package can't be combined. */
internal fun browserIntent(context: Context, url: String): Intent {
    val uri = url.toUri()
    val browser = CustomTabsClient.getPackageName(context, null)
    return if (browser != null) {
        CustomTabsIntent.Builder().setShareIdentityEnabled(false).build().intent.apply {
            data = uri
            setPackage(browser)
        }
    } else {
        Intent(Intent.ACTION_VIEW, uri).apply {
            selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
        }
    }
}
