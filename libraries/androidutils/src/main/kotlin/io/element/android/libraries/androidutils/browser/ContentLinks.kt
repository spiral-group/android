/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.browser

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import io.element.android.libraries.spirallinks.OwnUri
import io.element.android.libraries.spirallinks.SpiralLinks
import timber.log.Timber

/**
 * The one rule for a link from someone else's text (a message, a caption, a post, a topic): it never reaches the app's own entry points
 * (W3 § 13a, as iOS's `Application.swift`). `spiral://phrase-changed?result=changed&nonce=…` ends an identity flow and `md.spiral:/?code=…` is a
 * sign-in's answer: such a URL is an answer, not a place.
 *
 * `openUrlInExternalApp` and `openUrlInChromeCustomTab` ask it first, so every link the app opens passes it: the timeline's, and through
 * `SafeUriHandler` every `LocalUriHandler.openUri`. Nothing the app's own buttons or the sign-in flow open is refused by it: they open
 * https pages, and the sign-in's answer comes back from the browser, not through here.
 *
 * - `intent:` and `android-app:` go nowhere, whatever they name: Android reads them differently from anything here could.
 * - `spiral:` goes on only when [SpiralLinks.parse] takes it (a person, an invite, a room…), as an https link of our host does.
 * - Any other scheme that would come back to this app (the sign-in's `md.spiral…`) goes nowhere.
 *
 * Tabs, newlines and the other C0 controls are taken out first, and the URL opened is the one judged: a browser strips them too, so
 * `spi\tral:` is `spiral:` to it.
 *
 * @return the URL to open, or null when it goes nowhere.
 */
internal fun contentLink(context: Context, url: String, links: SpiralLinks = buildSpiralLinks): String? {
    val link = withoutControls(url)
    val scheme = schemeOf(link) ?: return link
    val goesNowhere = when {
        scheme == INTENT_SCHEME || scheme == ANDROID_APP_SCHEME -> true
        else -> when (links.ownUri(link)) {
            OwnUri.Scheme -> links.parse(link) == null
            // A page of our host: the guard of openOwnLink opens its screen or a named browser, never an answer
            OwnUri.Web -> false
            OwnUri.None -> scheme.startsWith(OWN_SCHEME_PREFIX) || comesBackToUs(context, link)
        }
    }
    if (goesNowhere) Timber.i("A link from someone else's text went nowhere")
    return link.takeUnless { goesNowhere }
}

/** As a browser reads a URL: no C0 control anywhere (tab and newline are dropped by the URL standard), no space at its ends. */
internal fun withoutControls(url: String): String = url.filterNot { it < ' ' }.trim(' ')

/** The scheme, lower-cased; null when the text has none. */
private fun schemeOf(url: String): String? = schemePattern.find(url)?.groupValues?.get(1)?.lowercase()

/** Whether a view intent for [url] would be answered by one of this app's activities: every scheme the manifest claims, not a list. */
private fun comesBackToUs(context: Context, url: String): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, url.toUri())
    return context.packageManager.queryIntentActivities(intent, 0).any { it.activityInfo?.packageName == context.packageName }
}

private val schemePattern = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")

private const val INTENT_SCHEME = "intent"
private const val ANDROID_APP_SCHEME = "android-app"
private const val OWN_SCHEME_PREFIX = "md.spiral"
