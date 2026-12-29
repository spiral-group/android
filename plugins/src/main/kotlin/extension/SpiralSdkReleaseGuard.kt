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
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

private const val SDK = "org.matrix.rustcomponents:sdk-android:"
private const val SDK_LIBRARY = "libmatrix_sdk_ffi.so"

/**
 * Fails a variant's packaging when the Rust SDK in it is one made for developing: a `-dev` version, which has the library of one
 * architecture, or any version without it for an architecture in [abis]. Such an app would install from the store and crash as it
 * starts on every phone of the others. The components' own tools refuse to publish a `-dev` version; this is the last guard.
 *
 * @param variant a variant that can leave this machine.
 * @param abis the architectures it is packaged for.
 */
fun Project.failPackagingWithoutTheWholeSdk(variant: Variant, abis: Set<String>) {
    val name = variant.name.replaceFirstChar { it.uppercase() }
    val check = tasks.register("checkWholeSdk$name", WholeSdkCheck::class.java) {
        components.set(variant.runtimeConfiguration.incoming.resolutionResult.rootComponent.map(::componentNames))
        nativeLibraries.set(variant.artifacts.get(SingleArtifact.MERGED_NATIVE_LIBS))
        architectures.set(abis)
        report.set(layout.buildDirectory.file("spiral/checkWholeSdk$name.txt"))
    }
    val taskNames = setOf("package$name", "package${name}Bundle", "package${name}UniversalApk")
    tasks.named { it in taskNames }.configureEach { dependsOn(check) }
}

/** What keeps the SDK among [components] from shipping for [abis], when [libraries] are the paths of the packaged native libraries. */
internal fun wholeSdkProblems(components: List<String>, libraries: Set<String>, abis: Set<String>): List<String> = buildList {
    val sdks = components.filter { it.startsWith(SDK) }
    if (sdks.isEmpty()) add("no $SDK")
    sdks.filter { it.endsWith("-dev") }.forEach { add("$it is for developing") }
    abis.sorted().filter { abi -> libraries.none { it.endsWith("$abi/$SDK_LIBRARY") } }.forEach { add("no $SDK_LIBRARY for $it") }
}

abstract class WholeSdkCheck : DefaultTask() {
    @get:Input
    abstract val components: ListProperty<String>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nativeLibraries: DirectoryProperty

    @get:Input
    abstract val architectures: SetProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val root = nativeLibraries.get().asFile
        val libraries = root.walk().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toSet()
        val problems = wholeSdkProblems(components.get(), libraries, architectures.get())
        if (problems.isNotEmpty()) {
            throw GradleException("This build can't ship: ${problems.joinToString()}. A release needs a full cut of the SDK, pinned in gradle/libs.versions.toml")
        }
        report.get().asFile.writeText("ok\n")
    }
}
