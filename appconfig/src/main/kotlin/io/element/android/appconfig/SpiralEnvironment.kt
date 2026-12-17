/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appconfig

/**
 * The backend this build talks to. Chosen at build time, see `SpiralServer` in `plugins`.
 */
object SpiralEnvironment {
    enum class Server {
        PROD,
        STAGING,
        DEV,
    }

    val server: Server = Server.valueOf(BuildConfig.SPIRAL_SERVER)

    /** The Matrix server name, i.e. what is after the colon in the ids of our users. */
    const val SERVER_NAME: String = BuildConfig.SPIRAL_SERVER_NAME

    /** The homeserver used to sign in. */
    const val HOMESERVER_URL: String = BuildConfig.SPIRAL_HOMESERVER_URL

    /** The base of the platform API: the paths below it start with `/api/v1`. */
    const val PLATFORM_URL: String = BuildConfig.SPIRAL_PLATFORM_URL

    /** The host of the identity pages, where a person signs up and changes the ways to sign in. */
    const val IDENTITY_HOST: String = BuildConfig.SPIRAL_IDENTITY_HOST

    /** The public site. */
    const val BASE_URL: String = BuildConfig.SPIRAL_BASE_URL

    /** Sygnal, at the host of the server. */
    const val PUSH_GATEWAY_URL: String = BuildConfig.SPIRAL_PUSH_GATEWAY_URL

    /** The privacy policy, which the AI consent links to. */
    const val PRIVACY_URL: String = "$BASE_URL/brand/privacy"

    /** The catalogue of interactive posts. */
    const val CATALOG_URL: String = "$BASE_URL/catalog/"

    /** Where to write to us, and where to ask for the source code of a build. */
    const val SUPPORT_EMAIL: String = "support@spiral.md"
}
