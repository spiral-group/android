/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package config

/**
 * The backend a build talks to, and everything about its identity that follows from that. The Android twin of iOS's
 * `SpiralEnvironment`, chosen when the app is built:
 *
 * ```
 * ./gradlew :app:assembleGplayDebug                            # the local dev stack
 * ./gradlew :app:assembleGplayDebug -Dspiral.server=staging
 * ./gradlew :app:bundleGplayRelease -Dspiral.server=prod
 * ```
 *
 * A build is never production unless it was asked for by name, so production has no default. The three have different
 * application ids and install side by side.
 *
 * This is a property and not a product flavor: the values below are compiled into library modules too, and a second
 * flavor dimension would have to be declared in them (or every value injected at runtime) and would rename all the
 * upstream tasks and reports.
 */
enum class SpiralServer(
    /** The Matrix server name. */
    val serverName: String,
    /** The homeserver used to sign in. */
    val homeserverUrl: String,
    /** The platform API. */
    val platformUrl: String,
    /** The host of the identity pages. */
    val identityHost: String,
    /** The public site: the pages under `/brand/` and the catalogue. */
    val baseUrl: String,
    /** The push gateway, where the homeserver of this server sends its notifications. Never the one of another server. */
    val pushGatewayUrl: String,
    val applicationId: String,
    val applicationName: String,
    /**
     * The base of the OAuth redirect scheme. MAS refuses a custom scheme that isn't the reversed host of the client uri
     * (see [BuildTimeConfig.URL_WEBSITE], on [baseUrl]), or under it.
     */
    val oAuthRedirectScheme: String,
    /**
     * The id of the app in Spiral's Firebase project, registered for [applicationId]. A build without one has no Firebase
     * and behaves as a phone without the Play services: the dev stack, which has no Firebase app. A debug build runs as
     * `<applicationId>.debug` under the same app id, and Firebase is sent that package; no Firebase app is registered for it.
     */
    val firebaseAppId: String? = null,
) {
    PROD(
        serverName = "spiral.md",
        homeserverUrl = "https://spiral.md",
        platformUrl = "https://spiral.md",
        identityHost = "id.spiral.md",
        baseUrl = "https://spiral.md",
        pushGatewayUrl = "https://spiral.md/_matrix/push/v1/notify",
        applicationId = "md.spiral.messenger",
        applicationName = "Spiral",
        oAuthRedirectScheme = "md.spiral",
        firebaseAppId = "1:962863069313:android:04754690c7f30f379c3580",
    ),
    STAGING(
        serverName = "staging.spiral.md",
        homeserverUrl = "https://staging.spiral.md",
        platformUrl = "https://staging.spiral.md",
        identityHost = "id.staging.spiral.md",
        baseUrl = "https://staging.spiral.md",
        pushGatewayUrl = "https://staging.spiral.md/_matrix/push/v1/notify",
        applicationId = "md.spiral.messenger.staging",
        applicationName = "Spiral Staging",
        oAuthRedirectScheme = "md.spiral.staging",
        firebaseAppId = "1:962863069313:android:ef2ca193890ab9539c3580",
    ),

    /**
     * The local dev stack. The homeserver is plain HTTP on purpose, as on iOS: the Rust SDK accepts the dev MAS issuer
     * (`http://localhost:8081`) only for an http homeserver. `localhost` is the device itself, so the Mac's ports are
     * forwarded with `adb reverse`: 8008 (Synapse), 8081 (MAS), 3000 (the platform API), and for the pages in Chrome 80
     * (Hydra) and 443 (the identity pages). The platform API is at the orchestrator's own port and not at iOS's
     * `synapse.localhost`: an app on Android can resolve no name under `localhost`, only Chrome can.
     * The stack has no public site and uses production's, for the pages and the catalogue only.
     */
    DEV(
        serverName = "localhost",
        homeserverUrl = "http://localhost:8008",
        platformUrl = "http://localhost:3000",
        identityHost = "id.localhost",
        baseUrl = "https://spiral.md",
        // The stack's own proxy, for the homeserver to call. The app calls it too, in the test of the notification
        // settings (`TestPush`), which fails against the dev stack: an app cannot resolve this name.
        pushGatewayUrl = "https://synapse.localhost/_matrix/push/v1/notify",
        applicationId = "md.spiral.messenger.dev",
        applicationName = "Spiral Dev",
        oAuthRedirectScheme = "md.spiral.dev",
    );

    init {
        // The rule of MAS, so that a build which could not sign in is not built. The build types only add to the scheme.
        val reversedHost = baseUrl.removePrefix("https://").split(".").reversed().joinToString(".")
        require("$oAuthRedirectScheme.".startsWith("$reversedHost.")) {
            "The redirect scheme $oAuthRedirectScheme of $name is not under $reversedHost"
        }
    }

    companion object {
        private const val PROPERTY = "spiral.server"

        /**
         * Not stored: the Gradle daemon keeps this class between builds, and the property may have changed. Read as a
         * system property because that is an input of the configuration cache, and [BuildTimeConfig] has no project.
         */
        val current: SpiralServer
            get() {
                val name = System.getProperty(PROPERTY) ?: return DEV
                return requireNotNull(entries.find { it.name.equals(name, ignoreCase = true) }) {
                    "Unknown -D$PROPERTY=$name, expected one of ${entries.joinToString { it.name.lowercase() }}"
                }
            }
    }
}

/**
 * Spiral's Firebase project `spiral-md`, the same for the three servers; each server's app is its
 * [SpiralServer.firebaseAppId]. Public values, shipped in every APK: the key is Android's, restricted to the Firebase
 * Installations and FCM Registration APIs, and only the senders' service account keys are secret (A13 § 5.1, B4 § 6.2).
 */
object SpiralFirebase {
    /** The project number. */
    const val SENDER_ID: String = "962863069313"
    const val API_KEY: String = "AIzaSyCnr-Uxalzf2DB4OA7JNTZIDIfK9KJ99NA"
    const val PROJECT_ID: String = "spiral-md"
}
