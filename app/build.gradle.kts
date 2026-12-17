/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:Suppress("UnstableApiUsage")

import com.android.build.api.variant.BuildConfigField
import com.android.build.api.variant.FilterConfiguration.FilterType.ABI
import com.android.build.gradle.internal.tasks.factory.dependsOn
import config.BuildTimeConfig
import config.SpiralServer // AGENT-PLATFORM
import extension.AssetCopyTask
import extension.GitBranchNameValueSource
import extension.GitRevisionValueSource
import extension.allEnterpriseImpl
import extension.allFeaturesImpl
import extension.allLibrariesImpl
import extension.allServicesImpl
import extension.buildConfigFieldStr
import extension.environmentOrGradleValue
import extension.failPackagingWithStrayCallParts // AGENT-PLATFORM
import extension.failPackagingWithoutUploadKey // AGENT-PLATFORM
import extension.isBuiltForServer // AGENT-PLATFORM
import extension.isSpiralBuildType // AGENT-PLATFORM
import extension.locales
import extension.needsUploadKey // AGENT-PLATFORM
import extension.setupDependencyInjection
import extension.testCommonDependencies
import org.sonarqube.gradle.SonarResolverTask
import java.util.Locale

plugins {
    id("io.element.android-compose-application")
    // When using precompiled plugins, we need to apply the firebase plugin like this
    id(libs.plugins.firebaseAppDistribution.get().pluginId)
    id("kotlin-parcelize")
    alias(libs.plugins.licensee)
    alias(libs.plugins.kotlin.serialization)
    // AGENT-PLATFORM: no google-services plugin and no firebase.xml (the tree check of Spiral's private repository refuses one):
    // Spiral's Firebase values are in plugins/src/main/kotlin/config/SpiralServer.kt, written as resValue by libraries/pushproviders/firebase.
}

// AGENT-PLATFORM: -Pspiral.dev is for the builds while developing: arm64 only, no revision in BuildConfig, debug variants only, so
// nothing that leaves the machine can be built with it.
val isSpiralDev = providers.gradleProperty("spiral.dev").orNull.let { it != null && it != "false" }

android {
    namespace = "io.element.android.x"

    defaultConfig {
        applicationId = BuildTimeConfig.APPLICATION_ID
        targetSdk = Versions.TARGET_SDK
        versionCode = Versions.VERSION_CODE
        versionName = Versions.VERSION_NAME

        // AGENT-PLATFORM: no ".ElementLinksActivity", so no placeholders for it
        // AGENT-PLATFORM: the host of the build's own links, the server's name (W2, § 9.3)
        manifestPlaceholders["spiralLinkHost"] = SpiralServer.current.serverName

        // Keep abiFilter for the universalApk
        ndk {
            // AGENT-PLATFORM: this Mac's emulators are arm64. No 32-bit x86: LiveKit's FFI ships no library for it, so calls
            // couldn't run there (operator, 2026-12-02)
            abiFilters += if (isSpiralDev) listOf("arm64-v8a") else listOf("armeabi-v7a", "arm64-v8a", "x86_64")
        }

        // Ref: https://developer.android.com/studio/build/configure-apk-splits.html#configure-abi-split
        splits {
            // Configures multiple APKs based on ABI.
            abi {
                val buildingAppBundle = gradle.startParameter.taskNames.any { it.contains("bundle") }

                // Enables building multiple APKs per ABI. This should be disabled when building an AAB.
                isEnable = !buildingAppBundle && !isSpiralDev // AGENT-PLATFORM

                // By default all ABIs are included, so use reset() and include to specify that we only
                // want APKs for armeabi-v7a, x86, arm64-v8a and x86_64.
                // Resets the list of ABIs that Gradle should create APKs for to none.
                reset()

                if (!buildingAppBundle) {
                    // Specifies a list of ABIs that Gradle should create APKs for.
                    include("armeabi-v7a", "arm64-v8a", "x86_64") // AGENT-PLATFORM: no 32-bit x86, see abiFilters
                    // Generate a universal APK that includes all ABIs, so user who installs from CI tool can use this one by default.
                    isUniversalApk = true
                }
            }
        }

        androidResources {
            localeFilters += locales
        }
    }

    signingConfigs {
        getByName("debug") {
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeFile = file("./signature/debug.keystore")
            storePassword = "android"
        }
        // AGENT-PLATFORM: no nightly key, the variant is disabled below.
        // AGENT-PLATFORM: the upload key for Google Play. Nothing of it is in the repository.
        register("release") {
            keyAlias = environmentOrGradleValue("SPIRAL_ANDROID_UPLOAD_KEYID", "signing.spiral.upload.keyId")
            keyPassword = environmentOrGradleValue("SPIRAL_ANDROID_UPLOAD_KEYPASSWORD", "signing.spiral.upload.keyPassword")
            storeFile = environmentOrGradleValue("SPIRAL_ANDROID_UPLOAD_STOREFILE", "signing.spiral.upload.storeFile")?.ifBlank { null }?.let { file(it) }
            storePassword = environmentOrGradleValue("SPIRAL_ANDROID_UPLOAD_STOREPASSWORD", "signing.spiral.upload.storePassword")
        }
    }

    val baseAppName = BuildTimeConfig.APPLICATION_NAME
    val buildType = if (isEnterpriseBuild) "Enterprise" else "FOSS"
    logger.warnInBox("Building ${defaultConfig.applicationId} ($baseAppName) [$buildType]")

    buildTypes {
        val oAuthRedirectSchemeBase = BuildTimeConfig.METADATA_HOST_REVERSED ?: "io.element.android"
        getByName("debug") {
            resValue("string", "app_name", "$baseAppName dbg")
            resValue(
                "string",
                "login_redirect_scheme",
                "$oAuthRedirectSchemeBase.debug",
            )
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("debug")
        }

        getByName("release") {
            resValue("string", "app_name", baseAppName)
            resValue(
                "string",
                "login_redirect_scheme",
                oAuthRedirectSchemeBase,
            )
            // AGENT-PLATFORM: with the upload key. Never with the public debug key, which anyone could sign an app with, unless
            // the build talks to the dev stack only. See failPackagingWithoutUploadKey below.
            signingConfig = signingConfigs.getByName("release").takeIf { it.storeFile != null }
                ?: signingConfigs.getByName("debug").takeIf { SpiralServer.current == SpiralServer.DEV }

            optimization {
                enable = true
                keepRules {
                    // Equivalent of adding `getDefaultProguardFile("proguard-android-optimize.txt")` (this is the default value).
                    includeDefault = true
                }
                // Our custom keep rules are registered as `keepRules` source folders in the `androidComponents` block below,
                // as the former `keepRules.files` DSL is deprecated since AGP 9.
            }
        }

        // AGENT-PLATFORM: what the timeline's macrobenchmarks measure (A15 § 10.1): the release build with its libraries' release
        // variants, R8, not debuggable, profileable (src/benchmark), debug-signed, for the dev stack only (needsUploadKey).
        register("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            resValue("string", "app_name", "$baseAppName bench")
            resValue("string", "login_redirect_scheme", "$oAuthRedirectSchemeBase.benchmark")
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }

        register("nightly") {
            val release = getByName("release")
            initWith(release)
            applicationIdSuffix = ".nightly"
            versionNameSuffix = "-nightly"
            resValue("string", "app_name", "$baseAppName nightly")
            resValue(
                "string",
                "login_redirect_scheme",
                "$oAuthRedirectSchemeBase.nightly",
            )
            matchingFallbacks += listOf("release")
            // AGENT-PLATFORM: disabled below. No key of its own, and no App Distribution in Element's project.
            signingConfig = null
        }
    }

    buildFeatures {
        buildConfig = true
        resValues = true
    }
    flavorDimensions += "store"
    productFlavors {
        create("gplay") {
            dimension = "store"
            isDefault = true
            buildConfigFieldStr("SHORT_FLAVOR_DESCRIPTION", "G")
            buildConfigFieldStr("FLAVOR_DESCRIPTION", "GooglePlay")
        }
        create("fdroid") {
            dimension = "store"
            buildConfigFieldStr("SHORT_FLAVOR_DESCRIPTION", "F")
            buildConfigFieldStr("FLAVOR_DESCRIPTION", "FDroid")
        }
    }

    packaging {
        resources.pickFirsts += setOf(
            "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
        )

        jniLibs {
            useLegacyPackaging = project.findProperty("useLegacyPackaging")?.toString()?.toBoolean()
        }
    }

    // AGENT-PLATFORM: every language's strings on every device, not Play's per-language splits: «Yours» reads a thread's root with the
    // request-body format of every shipped language (I7 § 1.5), so a thread begun in another language is still the person's
    bundle {
        language {
            enableSplit = false
        }
    }
}

androidComponents {
    // map for the version codes last digit
    // x86 must have greater values than arm
    // 64 bits have greater value than 32 bits
    val abiVersionCodes = mapOf(
        "armeabi-v7a" to 1,
        "arm64-v8a" to 2,
        // AGENT-PLATFORM: no 32-bit x86 (abiFilters); its digit 3 stays unused, so no version code moves
        "x86_64" to 4,
    )

    // AGENT-PLATFORM: Spiral has no nightly build.
    beforeVariants { variant ->
        if (!isSpiralBuildType(variant.buildType)) variant.enable = false
        if (isSpiralDev && variant.buildType !in setOf("debug", "benchmark")) variant.enable = false // AGENT-PLATFORM: and A15's benchmark
        if (!isBuiltForServer(variant.buildType, SpiralServer.current)) variant.enable = false // AGENT-PLATFORM: A15's benchmark
    }

    // AGENT-PLATFORM
    onVariants { variant ->
        if (needsUploadKey(variant.buildType, SpiralServer.current) && android.signingConfigs["release"].storeFile == null) {
            failPackagingWithoutUploadKey(variant.name.replaceFirstChar { it.uppercase() })
        }
        // Only what Spiral's calls need ships: no element-call, no spike, no screen capture (K1-K3 § 6.2, § 6.5)
        if (variant.buildType != "debug") failPackagingWithStrayCallParts(variant)
    }

    // Keep the git info lazy: these providers are only evaluated when the BuildConfig task runs, so they're task inputs
    // and not configuration cache inputs. Calling `.get()` at configuration time would invalidate the configuration cache
    // on every commit or branch switch.
    // AGENT-PLATFORM: a dev build carries no revision (see isSpiralDev), so a commit doesn't rebuild the app's BuildConfig
    val gitRevision = if (isSpiralDev) providers.provider { "dev" } else providers.of(GitRevisionValueSource::class.java) {}
    val gitBranchName = if (isSpiralDev) providers.provider { "dev" } else providers.of(GitBranchNameValueSource::class.java) {}

    onVariants { variant ->
        variant.buildConfigFields?.put("GIT_REVISION", gitRevision.map { BuildConfigField("String", "\"$it\"", null) })
        variant.buildConfigFields?.put("GIT_BRANCH_NAME", gitBranchName.map { BuildConfigField("String", "\"$it\"", null) })

        // Register the R8 keep rules source folders for optimized build types (release, nightly).
        // Replaces the deprecated `optimization.keepRules.files` DSL (AGP 9+).
        if (variant.buildType != "debug") {
            variant.sources.keepRules?.let { keepRules ->
                // Common rules, always applied.
                keepRules.addStaticSourceDirectory("proguard/common")

                // Depending on whether the app flavor is enterprise or not we want to use different proguard rules.
                val flavorProguardDir = if (isEnterpriseBuild) {
                    // Custom rules for enterprise builds
                    "../enterprise/proguard"
                } else {
                    // Custom fules for FOSS builds
                    "proguard/foss"
                }

                if (File(projectDir, flavorProguardDir).exists()) {
                    keepRules.addStaticSourceDirectory(flavorProguardDir)
                } else {
                    logger.warn("Proguard folder ${File(projectDir, flavorProguardDir).absolutePath} does not exist")
                }
            }
        }

        // Assigns a different version code for each output APK
        // other than the universal APK.
        variant.outputs.forEach { output ->
            val name = output.filters.find { it.filterType == ABI }?.identifier

            // Stores the value of abiCodes that is associated with the ABI for this variant.
            val abiCode = abiVersionCodes[name ?: "arm64-v8a".takeIf { isSpiralDev }] ?: 0 // AGENT-PLATFORM: a dev build installs over a split one
            // Assigns the new version code to output.versionCode, which changes the version code
            // for only the output APK, not for the variant itself.
            output.versionCode.set((output.versionCode.orNull ?: 0) * 10 + abiCode)
        }
    }

    val reportingExtension: ReportingExtension = project.extensions.getByType(ReportingExtension::class.java)
    configureLicensesTasks(reportingExtension)
}

// Configure the SonarQube plugin to wait for the resource generation tasks to complete before running the analysis.
tasks.withType<SonarResolverTask>().configureEach {
    dependsOn("generateGplayDebugResValues")
}

setupDependencyInjection(generateNodeFactories = false)

dependencies {
    allLibrariesImpl()
    implementation(projects.libraries.spiralStrings) // AGENT-PLATFORM: Spiral's own strings
    implementation(projects.libraries.spiralconnection) // AGENT-PLATFORM: the graph builds SyncConnection, read by the room header and the chats
    allServicesImpl(project)
    if (isEnterpriseBuild) {
        allEnterpriseImpl(project)
        implementation(projects.appicon.enterprise)
    } else {
        implementation(projects.features.enterprise.implSpiral) // AGENT-PLATFORM: instead of implFoss
        implementation(projects.appicon.spiral) // AGENT-PLATFORM: Spiral's icon
    }
    allFeaturesImpl(project)
    implementation(projects.features.migration.api)
    implementation(projects.appnav)
    implementation(projects.appconfig)
    implementation(projects.services.analytics.compose)

    if (ModulesConfig.pushProvidersConfig.includeFirebase) {
        "gplayImplementation"(projects.libraries.pushproviders.firebase)
    }
    if (ModulesConfig.pushProvidersConfig.includeUnifiedPush) {
        implementation(projects.libraries.pushproviders.unifiedpush)
    }

    // Google Play Services fused location backend. Discovered at runtime via ServiceLoader by the
    // location feature.
    "gplayImplementation"(libs.maplibre.compose.location.runtime.gms)
    // AGENT-PLATFORM: an invitation across the install comes from Play only (AD17)
    "gplayImplementation"(projects.libraries.installreferrer)
    // AGENT-PLATFORM: the store's answer to the age check comes from Play only (age-signal-check.md)
    "gplayImplementation"(projects.libraries.agesignals)

    implementation(libs.appyx.core)
    implementation(libs.androidx.splash)
    implementation(libs.androidx.core)
    implementation(libs.androidx.corektx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.startup)
    implementation(libs.androidx.preference)
    debugImplementation(libs.androidx.datastore.preferences) // AGENT-PLATFORM: the made-up store answer of a walk

    implementation(platform(libs.network.okhttp.bom))
    implementation(libs.network.okhttp.logging)

    testCommonDependencies(libs)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.services.toolbox.test)
    testImplementation(projects.libraries.preferences.test) // AGENT-PLATFORM: the cold start's theme sync (SpiralNightModeSyncTest)
    testImplementation(projects.libraries.sessionStorage.test) // AGENT-PLATFORM: the cold start's early restore (SpiralColdStartHookTest)
}

licensee {
    allow("Apache-2.0")
    allow("MIT")
    allow("BSD-2-Clause")
    allow("BSD-3-Clause")
    allow("EPL-1.0")
    allowUrl("https://opensource.org/license/bsd-3-clause")
    allowUrl("https://opensource.org/license/bsd-2-clause")
    allowUrl("https://opensource.org/licenses/MIT")
    allowUrl("https://developer.android.com/studio/terms.html")
    allowUrl("https://www.zetetic.net/sqlcipher/license/")
    allowUrl("https://jsoup.org/license")
    allowUrl("https://asm.ow2.io/license.html")
    allowUrl("https://www.gnu.org/licenses/agpl-3.0.txt")
    allowUrl("https://github.com/mhssn95/compose-color-picker/blob/main/LICENSE")
    ignoreDependencies("com.github.matrix-org", "matrix-analytics-events")
    // Ignore dependency that are not third-party licenses to us.
    ignoreDependencies(groupId = "io.element.android")
    // The rustls-platform-verifier dependency does not provide a license file in their maven repo, but there are MIT and Apache licenses in
    // the source code repo: see https://github.com/rustls/rustls-platform-verifier
    ignoreDependencies(groupId = "org.rustls", artifactId = "rustls-platform-verifier")
    // AGENT-PLATFORM: LiveKit's dependencies (K1-K3 § 1.3) whose POMs name their licence by a URL licensee doesn't know.
    // Each is pinned to its version, so a new version is read again.
    allowDependency("io.github.webrtc-sdk", "android-prefixed", "150.7871.04") { because("BSD-3-Clause, WebRTC's") }
    allowDependency("com.github.davidliu", "audioswitch", "039a35aefab7747c557242fa216c9ea11743b604") {
        because("Apache-2.0, Twilio's audioswitch as forked by LiveKit")
    }
    allowDependency("javax.sip", "android-jain-sip-ri", "1.3.0-91") { because("Public domain, NIST's JAIN SIP reference implementation") }
    allowDependency("com.auth0.android", "jwtdecode", "2.0.2") { because("MIT, Auth0's") }
    // AGENT-PLATFORM: what Play Age Signals needs, in the gplay flavour only; closed, as the Install Referrer is (NOTICE)
    allowDependency("com.google.android.play", "core-common", "2.0.4") { because("the Play Core SDK's terms, Google's") }
}

fun Project.configureLicensesTasks(reportingExtension: ReportingExtension) {
    androidComponents {
        onVariants { variant ->
            val capitalizedVariantName = variant.name.replaceFirstChar {
                if (it.isLowerCase()) {
                    it.titlecase(Locale.getDefault())
                } else {
                    it.toString()
                }
            }
            val artifactsFile = reportingExtension.baseDirectory.file("licensee/android$capitalizedVariantName/artifacts.json")

            val copyArtifactsTask =
                project.tasks.register<AssetCopyTask>("copy${capitalizedVariantName}LicenseeReportToAssets") {
                    inputFile.set(artifactsFile)
                    targetFileName.set("licensee-artifacts.json")
                }
            variant.sources.assets?.addGeneratedSourceDirectory(
                copyArtifactsTask,
                AssetCopyTask::outputDirectory,
            )
            copyArtifactsTask.dependsOn("licenseeAndroid$capitalizedVariantName")
        }
    }
}

configurations.all {
    resolutionStrategy {
        dependencySubstitution {
            val tink = libs.google.tink.get()
            substitute(module("com.google.crypto.tink:tink")).using(module("${tink.group}:${tink.name}:${tink.version}"))
        }
    }
}
