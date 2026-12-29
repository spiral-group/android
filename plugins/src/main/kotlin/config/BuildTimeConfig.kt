/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package config

object BuildTimeConfig {
    // AGENT-PLATFORM: Spiral's identity. What depends on the server is a getter, see SpiralServer.current.
    val APPLICATION_ID: String get() = SpiralServer.current.applicationId
    val APPLICATION_NAME: String get() = SpiralServer.current.applicationName
    val METADATA_HOST_REVERSED: String? get() = SpiralServer.current.oAuthRedirectScheme

    // AGENT-PLATFORM: none, the client uri is the website, as on iOS.
    val OAUTH_CLIENT_URL_PATH: String? = null

    // AGENT-PLATFORM: these four are the OAuth client's metadata. MAS refuses a client whose uris are not on one host.
    val URL_WEBSITE: String? get() = "${SpiralServer.current.baseUrl}/brand/"
    val URL_LOGO: String? get() = "${SpiralServer.current.baseUrl}/brand/logo.png"
    val URL_ACCEPTABLE_USE: String? get() = "${SpiralServer.current.baseUrl}/brand/terms"
    val URL_POLICY: String? get() = "${SpiralServer.current.baseUrl}/brand/privacy"
    val URL_PRIVACY: String? get() = URL_POLICY
    val URL_COPYRIGHT: String? = "https://spiral.md/brand/copyright"
    val SERVICES_MAPTILER_BASE_URL: String? = null
    val SERVICES_MAPTILER_APIKEY: String? = null
    val SERVICES_MAPTILER_LIGHT_MAPID: String? = null
    val SERVICES_MAPTILER_DARK_MAPID: String? = null
    val SERVICES_POSTHOG_HOST: String? = null
    val SERVICES_POSTHOG_APIKEY: String? = null
    val SERVICES_SENTRY_DSN: String? = null
    val SERVICES_SENTRY_DSN_RUST: String? = null
    val BUG_REPORT_URL: String? = null
    val BUG_REPORT_APP_NAME: String? = null
    const val PUSH_CONFIG_INCLUDE_FIREBASE: Boolean = true
    const val PUSH_CONFIG_INCLUDE_UNIFIED_PUSH: Boolean = true

    // AGENT-PLATFORM: the one app id the backend and Sygnal know for FCM, whatever the build type.
    val PUSHER_APP_ID_RELEASE: String? = "md.spiral.messenger.android"
    val PUSHER_APP_ID_DEBUG: String? = PUSHER_APP_ID_RELEASE
    val PUSHER_APP_ID_NIGHTLY: String? = PUSHER_APP_ID_RELEASE

    // AGENT-PLATFORM: no ELEMENT_LINKS_ENABLED or ELEMENT_MOBILE_LINK_PATH: Element's web and mobile links are not ours (W2, § 7).
    const val MATRIX_SCHEME_LINKS_ENABLED: Boolean = false
}
