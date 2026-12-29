/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package extension

import com.android.build.api.artifact.SingleArtifact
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

/**
 * Fails a variant's packaging when more of a call reaches it than Spiral's calls need (K1-K3 § 6.2, § 6.5): element-call or
 * its RTC core (whose WebRTC classes clash with LiveKit's), K1's spike, or LiveKit's screen capture, whose service and
 * `FOREGROUND_SERVICE_MEDIA_PROJECTION` would need a Play declaration for a feature Spiral doesn't have. LiveKit itself ships.
 * Since K3-6 it also fails when the calls' own parts aren't exactly what ships ([callManifestProblems]), so Play's
 * foreground-service declarations stay the microphone, the camera and, since 1.0.1, the phone call Telecom has (Core-Telecom). Reads the variant's runtime classpath and merged manifest.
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
    tasks.named { it in taskNames }.configureEach { dependsOn(check) }
    // A packaging task renamed by a new AGP would leave the check unrun: the build says so instead
    gradle.projectsEvaluated {
        if (tasks.names.none { it in taskNames }) {
            throw GradleException("checkCallParts$name guards no packaging task: none of $taskNames exists")
        }
    }
}

internal fun componentNames(root: ResolvedComponentResult): List<String> {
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
    "io.element.android.features.spiralcall.spike",
    "io.element.android.call.",
).filter { it in manifest }

/** The calls' components, every one of which ships, not exported (K1-K3 § 6.5, § 6.7). */
internal val callComponents = listOf(
    "io.element.android.features.spiralcall.impl.service.SpiralCallService",
    "io.element.android.features.spiralcall.impl.service.SpiralCallActionReceiver",
    "io.element.android.features.spiralcall.impl.ui.SpiralCallActivity",
    "io.element.android.features.spiralcall.impl.ui.EndCurrentCallActivity",
    "io.element.android.features.call.impl.ui.IncomingCallActivity",
    "io.element.android.features.call.impl.receivers.DeclineCallBroadcastReceiver",
)

private const val CALL_SERVICE_TYPES = "microphone|camera|phoneCall"

/** The foreground-service types the app may declare, each on its own service alone: the call's, and the push fetch's (no declaration). */
private val serviceTypes = mapOf(
    "io.element.android.features.spiralcall.impl.service.SpiralCallService" to CALL_SERVICE_TYPES.split('|').toSet(),
    "io.element.android.libraries.push.impl.push.FetchPushForegroundService" to setOf("shortService"),
)

private val callServicePermissions = setOf("FOREGROUND_SERVICE_MICROPHONE", "FOREGROUND_SERVICE_CAMERA", "FOREGROUND_SERVICE_PHONE_CALL")

/**
 * What differs in the merged manifest from what Spiral's calls ship (K3-6): a foreground-service permission besides the
 * microphone's, the camera's and the phone call's, a service type on any but its own service ([serviceTypes]), the call service without
 * exactly [CALL_SERVICE_TYPES], a call component missing or exported, no full-screen intent permission for the ring, or no
 * permission for calls of its own in Telecom.
 */
internal fun callManifestProblems(manifest: String): List<String> = buildList {
    val permissions = Regex("""android:name="android\.permission\.(FOREGROUND_SERVICE_\w+)"""").findAll(manifest).map { it.groupValues[1] }.toSet()
    (permissions - callServicePermissions).forEach { add("permission $it") }
    (callServicePermissions - permissions).forEach { add("no permission $it") }
    if ("android.permission.USE_FULL_SCREEN_INTENT" !in manifest) add("no permission USE_FULL_SCREEN_INTENT")
    if ("android.permission.MANAGE_OWN_CALLS" !in manifest) add("no permission MANAGE_OWN_CALLS")
    val elements = Regex("""<(service|receiver|activity|activity-alias)\b[^>]*>""").findAll(manifest).map { it.value }.toList()
    elements.forEach { element ->
        Regex("""android:foregroundServiceType="([^"]*)"""").find(element)?.groupValues?.get(1)?.split('|')
            ?.filter { type -> serviceTypes.none { (service, types) -> type in types && element.contains("android:name=\"$service\"") } }
            ?.forEach { add("service type $it") }
    }
    callComponents.forEach { name ->
        val element = elements.firstOrNull { it.contains("android:name=\"$name\"") }
        when {
            element == null -> add("missing $name")
            !element.contains("android:exported=\"false\"") -> add("$name exported")
            name.endsWith("SpiralCallService") && !element.contains("android:foregroundServiceType=\"$CALL_SERVICE_TYPES\"") ->
                add("$name without exactly $CALL_SERVICE_TYPES")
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
