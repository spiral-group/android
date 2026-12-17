/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

pluginManagement {
    repositories {
        includeBuild("plugins")
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    url = uri("https://github.com/rustls/rustls-platform-verifier/raw/maven-archive/android-release-support/maven/")
                }
            }
            filter {
                includeModule("org.rustls", "rustls-platform-verifier")
            }
        }
        maven {
            url = uri("https://www.jitpack.io")
            content {
                includeModule("com.github.matrix-org", "matrix-analytics-events")
                // Required transitively by androidx.media3:media3-exoplayer-midi for MIDI playback.
                includeModule("com.github.philburk", "jsyn")
                // This is a fork of Konsist that skips hidden folders and files, which otherwise can cause performance issues.
                includeModule("com.github.jmartinesp", "konsist")
                includeModule("com.github.davidliu", "audioswitch") // AGENT-PLATFORM: LiveKit's, for its default audio handler, which we don't use
            }
        }
        // Check for official Android-related packages only in Google's maven repo
        exclusiveContent {
            forRepository {
                google()
            }
            filter {
                includeGroupByRegex("android\\..*")
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android\\.tools.*")
                includeGroupByRegex("com\\.google\\.firebase.*")
                includeGroupByRegex("com\\.google\\.android.*")
                includeGroup("com.android.installreferrer") // AGENT-PLATFORM: Play's install referrer is on Google's repository only
            }
        }
        mavenCentral()
        maven {
            url = uri("https://repo1.maven.org/maven2/")
        }
        flatDir {
            dirs("libraries/matrix/libs")
        }

        // AGENT-PLATFORM: our SDK fork. Spiral's Kotlin SDK (A4), in the Ivy layout of the GitHub releases of
        // spiral-group/matrix-rust-components-kotlin; where it is read from: spiralSdkRepository() below. Exclusive, so Gradle never
        // asks Maven Central (listed before) for this module; gradle/verification-metadata.xml pins its sha256 whichever serves it.
        exclusiveContent {
            forRepository {
                ivy {
                    url = spiralSdkRepository()
                    patternLayout { artifact("sdk-[revision]/[artifact]-[revision](-[classifier])(.[ext])") }
                    metadataSources { gradleMetadata() }
                }
            }
            filter { includeModule("org.matrix.rustcomponents", "sdk-android") } // AGENT-PLATFORM: only this module, only from here
        }

        // AGENT-PLATFORM: Spiral's one-commit fork of LiveKit Android (K1-K3 § 1), in the Ivy layout of the GitHub releases of
        // spiral-group/client-sdk-android; where it is read from: spiralLiveKitRepository() below. Exclusive, as the SDK; its
        // sha256 is pinned in gradle/verification-metadata.xml. LiveKit's other modules stay on Maven Central.
        exclusiveContent {
            forRepository {
                ivy {
                    url = spiralLiveKitRepository()
                    patternLayout { artifact("v[revision]/[artifact]-[revision](-[classifier])(.[ext])") }
                    metadataSources { gradleMetadata() }
                }
            }
            filter { includeModule("io.livekit", "livekit-android") } // AGENT-PLATFORM: only this module, only from here
        }

        // AGENT-PLATFORM: no element-call, so no local route to an unreleased build of it (K1-K3 § 6.2)
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "ElementX"
include(":app")
include(":appnav")
include(":appconfig")
include(":appicon:element")
include(":appicon:enterprise")
include(":appicon:spiral") // AGENT-PLATFORM: Spiral's icon
include(":tests:detekt-rules")
include(":tests:konsist")
include(":tests:uitests")
include(":tests:spiral-ui") // AGENT-PLATFORM
include(":benchmark:timeline") // AGENT-PLATFORM: the timeline's macrobenchmarks (A15 § 10.1)
include(":tests:testutils")
include(":annotations")
include(":codegen")

/**
 * Finds the Gradle projects in [directory]: the folders containing a `build.gradle.kts` file, up to [maxDepth] levels below.
 *
 * The search runs in a [ValueSource] so that only its result, the list of projects, is a configuration cache input. Listing
 * the folders directly in the settings script would make each listed folder an input, and adding or removing any file in
 * them (build outputs, `.git` content, etc.) would invalidate the configuration cache.
 */
private fun findProjects(directory: File, path: String, maxDepth: Int = 1): List<String> {
    return providers.of(ProjectsValueSource::class) {
        parameters {
            this.directory.set(directory)
            this.path.set(path)
            this.maxDepth.set(maxDepth)
        }
    }.get()
}

abstract class ProjectsValueSource : ValueSource<List<String>, ProjectsValueSource.Parameters> {
    interface Parameters : ValueSourceParameters {
        val directory: Property<File>
        val path: Property<String>
        val maxDepth: Property<Int>
    }

    override fun obtain(): List<String> = search(parameters.directory.get(), parameters.path.get(), parameters.maxDepth.get())

    private fun search(directory: File, path: String, maxDepth: Int): List<String> {
        return directory.listFiles { file ->
            // Skip hidden folders (e.g. `.git`) and build outputs, which can't contain projects.
            file.isDirectory && !file.name.startsWith(".") && file.name != "build"
        }.orEmpty().sorted().flatMap { subDir ->
            val newPath = "$path:${subDir.name}"
            when {
                File(subDir, "build.gradle.kts").exists() -> listOf(newPath)
                maxDepth > 0 -> search(subDir, newPath, maxDepth - 1)
                else -> emptyList()
            }
        }
    }
}

private fun includeProjects(projectPaths: List<String>) {
    projectPaths.forEach { projectPath ->
        include(projectPath)
        logger.info("Included project: $projectPath")
    }
}

private fun includeProjects(directory: File, path: String, maxDepth: Int = 1) = includeProjects(findProjects(directory, path, maxDepth))

// Enterprise build detection. By default, the build is an Enterprise build if the enterprise submodule contains
// some Gradle projects. This can be overridden with the Gradle property `element.enterprise` (true or false),
// for instance to build the FOSS version while the submodule is checked out: `./gradlew -Pelement.enterprise=false ...`
private val enterpriseProjects = findProjects(File(rootDir, "enterprise"), ":enterprise", maxDepth = 2)
private val isEnterpriseBuild = providers.gradleProperty("element.enterprise").orNull?.toBooleanStrict() ?: enterpriseProjects.isNotEmpty()
if (isEnterpriseBuild) {
    check(enterpriseProjects.isNotEmpty()) {
        "Enterprise build requested but no enterprise sources found. Run `git submodule update --init enterprise`."
    }
    includeProjects(enterpriseProjects)
}
// Read by `Project.isEnterpriseBuild` in the plugins module.
gradle.extra["isEnterpriseBuild"] = isEnterpriseBuild

includeProjects(File(rootDir, "features"), ":features")
includeProjects(File(rootDir, "libraries"), ":libraries")
includeProjects(File(rootDir, "services"), ":services")

// Uncomment to include the compound-android module as a local dependency so you can work on it locally.
// You will also need to clone it in the specified folder.
// includeBuild("checkouts/compound-android") {
//    dependencySubstitution {
//        // substitute remote dependency with local module
//        substitute(module("io.element.android:compound-android")).using(project(":compound"))
//    }
// }

// AGENT-PLATFORM: where Spiral's Kotlin SDK is read from (A4). A published tree reads GitHub's releases ("github" below). Spiral's
// private tree reads a folder of the same release assets instead, the sibling working copy ../matrix-rust-components-kotlin/build/dist.
// `-Pspiral.sdkRepository=` overrides it: "github", a directory (relative to this checkout or absolute), or a URL. The version and its
// sha256 are the same whichever serves it (gradle/verification-metadata.xml).
private fun spiralSdkRepository(): java.net.URI {
    val where = providers.gradleProperty("spiral.sdkRepository").orNull
        ?: "github" // spiral-sdk-default: the published tree reads "github" here
    if (where == "github") return uri("https://github.com/spiral-group/matrix-rust-components-kotlin/releases/download")
    val dist = when {
        where.startsWith("file:") -> File(java.net.URI(where))
        Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(where) -> return uri(where)
        File(where).isAbsolute -> File(where)
        else -> File(rootDir, where)
    }.canonicalFile
    val version = Regex("""^matrix_sdk\s*=.*strictly\s*=\s*"([^"]+)"""", RegexOption.MULTILINE)
        .find(File(rootDir, "gradle/libs.versions.toml").readText())?.groupValues?.get(1)
        ?: throw GradleException("gradle/libs.versions.toml pins no strictly version of matrix_sdk")
    if (!File(dist, "sdk-$version/sdk-android-$version.aar").isFile) {
        throw GradleException(
            "Spiral's Kotlin SDK $version isn't in $dist/sdk-$version: put the assets of its release there, as GitHub serves them " +
                "(sdk-$version/sdk-android-$version.aar, .module, .pom, -sources.jar), or build with -Pspiral.sdkRepository=github"
        )
    }
    return dist.toURI()
}

// AGENT-PLATFORM: where Spiral's LiveKit fork is read from (K1b). As the SDK above: a published tree reads GitHub's releases
// ("github"), Spiral's private tree the sibling working copy's build/dist (../client-sdk-android, Tools/Release/build-dist.sh).
// `-Pspiral.livekitRepository=` overrides it as `spiral.sdkRepository` does the SDK's: "github", a directory (relative to this
// checkout or absolute), or a URL. Without it, `-Pspiral.sdkRepository=github` reads GitHub's for both; any other
// `spiral.sdkRepository` says where the Rust SDK is, not LiveKit, so the build stops and asks for `spiral.livekitRepository`.
// The version and its sha256 are the same whichever serves it.
private fun spiralLiveKitRepository(): java.net.URI {
    val sdk = providers.gradleProperty("spiral.sdkRepository").orNull
    val where = providers.gradleProperty("spiral.livekitRepository").orNull
        ?: when (sdk) {
            null -> "github" // spiral-livekit-default: the published tree reads "github" here
            "github" -> "github"
            else -> throw GradleException(
                "-Pspiral.sdkRepository=$sdk says where Spiral's Rust SDK is; say where its LiveKit fork is too, with " +
                    "-Pspiral.livekitRepository=<github, a directory or a URL>"
            )
        }
    if (where == "github") return uri("https://github.com/spiral-group/client-sdk-android/releases/download")
    val dist = when {
        where.startsWith("file:") -> File(java.net.URI(where))
        Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(where) -> return uri(where)
        File(where).isAbsolute -> File(where)
        else -> File(rootDir, where)
    }.canonicalFile
    val version = Regex("""^livekit_android\s*=.*strictly\s*=\s*"([^"]+)"""", RegexOption.MULTILINE)
        .find(File(rootDir, "gradle/libs.versions.toml").readText())?.groupValues?.get(1)
        ?: throw GradleException("gradle/libs.versions.toml pins no strictly version of livekit_android")
    if (!File(dist, "v$version/livekit-android-$version.aar").isFile) {
        throw GradleException(
            "Spiral's LiveKit fork $version isn't in $dist/v$version: run Tools/Release/build-dist.sh in ../client-sdk-android " +
                "(branch spiral/${version.substringBefore("-spiral")}), or build with -Pspiral.livekitRepository=github"
        )
    }
    return dist.toURI()
}
