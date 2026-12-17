/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package extension

import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.CanMinifyCode
import com.android.build.api.variant.Variant
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Fails a variant's packaging when more of a call reaches it than Spiral's calls need (K1-K3 § 6.2, § 6.5): element-call or
 * its RTC core (whose WebRTC classes clash with LiveKit's), K1's spike, or LiveKit's screen capture, whose service and
 * `FOREGROUND_SERVICE_MEDIA_PROJECTION` would need a Play declaration for a feature Spiral doesn't have. LiveKit itself ships.
 * Since K3-6 it also fails when the calls' own parts aren't exactly what ships ([callManifestProblems]), so Play's
 * foreground-service declarations stay microphone and camera only. Reads the variant's runtime classpath and merged manifest.
 *
 * @param variant a variant that isn't a debug build.
 */
fun Project.failPackagingWithStrayCallParts(variant: Variant) {
    val name = variant.name.replaceFirstChar { it.uppercase() }
    val check = tasks.register("checkCallParts$name", CallPartsCheck::class.java) {
        components.set(variant.runtimeConfiguration.incoming.resolutionResult.rootComponent.map(::componentNames))
        manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        report.set(layout.buildDirectory.file("spiral/checkCallParts$name.txt"))
    }
    val taskNames = setOf("package$name", "package${name}Bundle", "package${name}UniversalApk")
    // A minified variant: what R8 kept of WebRTC's FrameCryptor, read from its seeds, after it ran
    val minify = "minify${name}WithR8"
    val keep = tasks.register("checkCryptorKeep$name", CryptorKeepCheck::class.java) {
        seeds.set(layout.buildDirectory.file("outputs/mapping/${variant.name}/seeds.txt"))
        report.set(layout.buildDirectory.file("spiral/checkCryptorKeep$name.txt"))
        dependsOn(tasks.named { it == minify })
    }
    // AGP 9.3's `optimization { enable = true }` runs R8 but leaves the variant's isMinifyEnabled false: the build type says it
    val isMinified = minifyEnabledOf(variant, name) || optimizationEnabledFor(variant.buildType)
    tasks.named { it in taskNames }.configureEach {
        dependsOn(check)
        if (isMinified) dependsOn(keep)
    }
    // A packaging or R8 task renamed by a new AGP would leave a check unrun: the build says so instead
    gradle.projectsEvaluated {
        if (tasks.names.none { it in taskNames }) {
            throw GradleException("checkCallParts$name guards no packaging task: none of $taskNames exists")
        }
        cryptorKeepWiringProblem(isMinified, tasks.names, minify, "checkCryptorKeep$name")?.let { throw GradleException(it) }
    }
}

/**
 * Whether [variant] is minified. A variant this guard is given that AGP doesn't describe as minify-capable fails the build:
 * read as "not minified", the keep check would be skipped without a word.
 */
internal fun minifyEnabledOf(variant: Any, name: String): Boolean =
    (variant as? CanMinifyCode)?.isMinifyEnabled
        ?: throw GradleException("checkCryptorKeep$name can't tell whether $name is minified: AGP's variant isn't CanMinifyCode")

/** Whether [buildType] turns R8 on through the app's `optimization {}` block, which AGP's variant API doesn't report. */
private fun Project.optimizationEnabledFor(buildType: String?): Boolean =
    buildType != null &&
        extensions.findByType(ApplicationExtension::class.java)?.buildTypes?.findByName(buildType)?.optimization?.enable == true

/**
 * Why a variant's keep check can't run as it should: a minified variant without R8's task where it is looked for, or R8's task
 * in a variant read as not minified, whose check would be left out of the build. Null when neither.
 */
internal fun cryptorKeepWiringProblem(isMinified: Boolean, taskNames: Set<String>, minifyTask: String, checkTask: String): String? =
    when {
        isMinified && minifyTask !in taskNames -> "$checkTask reads R8's seeds, but this minified variant has no $minifyTask"
        !isMinified && minifyTask in taskNames -> "$minifyTask runs R8, but the variant reads as not minified: $checkTask would be skipped"
        else -> null
    }

/** R8's seeds; a file R8 didn't write (its output moved, say) fails the build rather than passing it. */
internal fun readSeeds(file: File): String {
    if (!file.isFile) throw GradleException("No R8 seeds at $file: what R8 kept of FrameCryptor can't be checked")
    return file.readText()
}

/**
 * What R8's seeds lack of the FrameCryptor members LiveKit's fork reaches by reflection (its FrameCryptorObservers): without
 * them each call leaks a cryptor observer again, which nothing else would show.
 */
internal fun cryptorKeepProblems(seeds: String): List<String> = listOf(
    "livekit.org.webrtc.FrameCryptor: long nativeFrameCryptor",
    "livekit.org.webrtc.FrameCryptor: long observerPtr",
    "livekit.org.webrtc.FrameCryptor: long nativeSetObserver(long,livekit.org.webrtc.FrameCryptor\$Observer)",
).filter { member -> seeds.lineSequence().none { it.trim() == member } }

abstract class CryptorKeepCheck : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val seeds: RegularFileProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val missing = cryptorKeepProblems(readSeeds(seeds.get().asFile))
        if (missing.isNotEmpty()) {
            throw GradleException("R8 didn't keep what releases LiveKit's cryptor observers: ${missing.joinToString()}")
        }
        report.get().asFile.writeText("FrameCryptor's members kept\n")
    }
}

private fun componentNames(root: ResolvedComponentResult): List<String> {
    val seen = linkedSetOf<String>()
    val queue = ArrayDeque(listOf(root))
    while (queue.isNotEmpty()) {
        val component = queue.removeFirst()
        if (!seen.add(component.id.displayName)) continue
        component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { queue.add(it.selected) }
    }
    return seen.toList()
}

/** What may not ship, by the component's display name (`group:module:version`, or `project :path`). */
internal fun strayCallComponents(components: List<String>): List<String> = components.filter {
    it.startsWith("io.element.android:element-call") || it.startsWith("io.element.android:matrix-rtc-android") ||
        it.contains("features:spiralcall:spike") || it.contains("features:callnative")
}

/** What may not be in the merged manifest. */
internal fun strayCallManifestEntries(manifest: String): List<String> = listOf(
    "io.livekit.android.room.track.screencapture.ScreenCaptureService",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION",
    "mediaProjection",
    "phoneCall",
    "io.element.android.features.spiralcall.spike",
    "io.element.android.call.",
).filter { it in manifest }

/** The calls' components, every one of which ships, not exported (K1-K3 § 6.5, § 6.7). */
internal val callComponents = listOf(
    "io.element.android.features.spiralcall.impl.service.SpiralCallService",
    "io.element.android.features.spiralcall.impl.service.SpiralCallActionReceiver",
    "io.element.android.features.spiralcall.impl.ui.SpiralCallActivity",
    "io.element.android.features.call.impl.ui.IncomingCallActivity",
    "io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver",
)

/** The foreground-service types the app may declare: the call's two, and the push fetch's short service (no declaration). */
private val allowedServiceTypes = setOf("microphone", "camera", "shortService")

private val callServicePermissions = setOf("FOREGROUND_SERVICE_MICROPHONE", "FOREGROUND_SERVICE_CAMERA")

/**
 * What differs in the merged manifest from what Spiral's calls ship (K3-6): a foreground-service permission besides the
 * microphone's and the camera's, a service type besides those and the push fetch's, the call service without exactly
 * `microphone|camera`, a call component missing or exported, or no full-screen intent permission for the ring.
 */
internal fun callManifestProblems(manifest: String): List<String> = buildList {
    val permissions = Regex("""android:name="android\.permission\.(FOREGROUND_SERVICE_\w+)"""").findAll(manifest).map { it.groupValues[1] }.toSet()
    (permissions - callServicePermissions).forEach { add("permission $it") }
    (callServicePermissions - permissions).forEach { add("no permission $it") }
    if ("android.permission.USE_FULL_SCREEN_INTENT" !in manifest) add("no permission USE_FULL_SCREEN_INTENT")
    val elements = Regex("""<(service|receiver|activity|activity-alias)\b[^>]*>""").findAll(manifest).map { it.value }.toList()
    elements.forEach { element ->
        Regex("""android:foregroundServiceType="([^"]*)"""").find(element)?.groupValues?.get(1)?.split('|')
            ?.filter { it !in allowedServiceTypes }
            ?.forEach { add("service type $it") }
    }
    callComponents.forEach { name ->
        val element = elements.firstOrNull { it.contains("android:name=\"$name\"") }
        when {
            element == null -> add("missing $name")
            !element.contains("android:exported=\"false\"") -> add("$name exported")
            name.endsWith("SpiralCallService") && !element.contains("android:foregroundServiceType=\"microphone|camera\"") ->
                add("$name without exactly microphone|camera")
        }
    }
}

abstract class CallPartsCheck : DefaultTask() {
    @get:Input
    abstract val components: ListProperty<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val found = strayCallComponents(components.get())
        val text = manifest.get().asFile.readText()
        val inManifest = strayCallManifestEntries(text) + callManifestProblems(text)
        if (found.isNotEmpty() || inManifest.isNotEmpty()) {
            throw GradleException(
                "More of a call reached this build than Spiral's calls need: " +
                    (found + inManifest.map { "$it in the merged manifest" }).joinToString()
            )
        }
        report.get().asFile.writeText("Only Spiral's calls: ${components.get().size} components read\n")
    }
}
