/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.x

import android.app.Application
import android.os.Build
import android.os.StrictMode
import androidx.compose.material3.ComposeMaterial3Flags.isAnchoredDraggableComponentsStrictOffsetCheckEnabled
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.startup.AppInitializer
import androidx.work.Configuration
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.createGraphFactory
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.di.DependencyInjectionGraphOwner
import io.element.android.libraries.matrix.api.SdkMetadata
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.x.di.AppGraph
import io.element.android.x.di.ApplicationBindings
import io.element.android.x.info.logApplicationInfo
import io.element.android.x.initializer.CacheCleanerInitializer
import io.element.android.x.initializer.CrashInitializer
import io.element.android.x.initializer.PlatformInitializer
import timber.log.Timber

// AGENT-PLATFORM: no element-call screen to host: Spiral's calls are features/spiralcall (K1-K3 § 6.2)
class ElementXApplication : Application(),
    DependencyInjectionGraphOwner,
    Configuration.Provider {
    // AGENT-PLATFORM: lazy, so that nothing of the app is built in the `:posts` process, which never asks for either (W9 § 8, I1b)
    override val graph: AppGraph by lazy { createGraphFactory<AppGraph.Factory>().create(this) }

    // AGENT-PLATFORM: lazy, as the graph
    override val workManagerConfiguration: Configuration by lazy {
        Configuration.Builder()
            .setWorkerFactory(MetroWorkerFactory(graph.workerProviders))
            .build()
    }

    @Inject lateinit var sdkMetadata: SdkMetadata

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate() {
        super.onCreate()
        // AGENT-PLATFORM: the `:posts` process hosts interactive posts' WebViews and nothing else (W9 § 8, I1b): none of the app starts
        // there (no Rust SDK, no Matrix store, no logs to the rageshake files), and its seccomp filter refuses every socket anyway
        if (isPostsProcess()) {
            if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
            return
        }

        enableStrictMode()

        AppInitializer.getInstance(this).apply {
            initializeComponent(CrashInitializer::class.java)
            initializeComponent(PlatformInitializer::class.java)
            initializeComponent(CacheCleanerInitializer::class.java)
        }

        bindings<ApplicationBindings>().inject(this)
        logApplicationInfo(this, sdkMetadata.sdkGitSha)

        // Disable the strict offset check for anchored draggable components, as it can cause issues with bottom sheets.
        // Remove once https://issuetracker.google.com/issues/477038695 is fixed.
        isAnchoredDraggableComponentsStrictOffsetCheckEnabled = false
    }

    // AGENT-PLATFORM: `android:process=":posts"` of features/spiralpost/host's manifest
    private fun isPostsProcess(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && getProcessName().endsWith(":posts")

    private fun enableStrictMode() {
        // Workaround to avoid NetworkOnMainThreadException when using the network on the main thread.
        // This is a temporary solution to rustls doing the certificate verification using blocking network requests.
        // It should be removed once the underlying issue is fixed.
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectNetwork()
                .penaltyLog()
                .build()
        )
    }
}
