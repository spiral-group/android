/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.x.spiral

import android.app.ActivityManager
import android.app.ActivityManager.AppTask
import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.zacsweers.metro.createGraphFactory
import io.element.android.features.spiralaccount.impl.phone.PhonePageActivity
import io.element.android.libraries.sessionstorage.impl.di.SessionRemovalCleanupBindings
import io.element.android.x.di.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

/**
 * What an account's calls keep on the phone goes with it also in a process where nothing asked for them: the signed-out notice after the
 * server ended the session in the background, a closed app. The graph is the app's own, and the clean-ups are the ones
 * `DatabaseSessionStore.removeSession` runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SpiralSignOutLeavesNothingTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun `an account's call words go with it though no call was made in this process`() = runBlocking {
        val files = mapOf(
            "spiral_picked_assistants" to { account: String -> "$account !chat:spiral.test" },
            "spiral_listening_languages" to { account: String -> "$account !chat:spiral.test" },
            "spiral_neighbour_languages" to { account: String -> account },
            "spiral_owed_ends" to { account: String -> account },
            "spiral_ai_not_nows" to { account: String -> account },
        )
        files.forEach { (file, key) -> keptByAnEarlierProcess(file, listOf(key(ME), key(OTHER))) }

        val graph = createGraphFactory<AppGraph.Factory>().create(context) as SessionRemovalCleanupBindings
        graph.sessionRemovalCleanups().forEach { it.onSessionRemoved(ME) }

        for (file in files.keys) {
            val kept = context.preferencesDataStoreFile(file).readBytes().decodeToString()
            assertWithMessage(file).that(kept).doesNotContain(ME)
            assertWithMessage(file).that(kept).contains(OTHER)
        }
    }

    @Test
    fun `the browser's page that confirms an account's phone number goes with it, and another account's stays`() = runBlocking {
        fun page(account: String): AppTask = Shadow.newInstanceOf(AppTask::class.java).also { task ->
            val base = PhonePageActivity.intent(context, "https://id.spiral.test/phone/link?ticket=Hc", account, openedAtMs = 0)
            shadowOf(task).setTaskInfo(ActivityManager.RecentTaskInfo().apply { baseIntent = base })
        }
        val mine = page(ME)
        val others = page(OTHER)
        shadowOf(context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).setAppTasks(listOf(mine, others))

        val graph = createGraphFactory<AppGraph.Factory>().create(context) as SessionRemovalCleanupBindings
        graph.sessionRemovalCleanups().forEach { it.onSessionRemoved(ME) }

        assertThat(shadowOf(mine).isFinishedAndRemoved).isTrue()
        assertThat(shadowOf(others).isFinishedAndRemoved).isFalse()
    }

    /** DataStore refuses two over one file: this one is closed before the app's is made. */
    private suspend fun keptByAnEarlierProcess(file: String, keys: List<String>) {
        val job = Job()
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { context.preferencesDataStoreFile(file) }
        store.edit { words -> keys.forEach { words[stringPreferencesKey(it)] = "uk" } }
        job.cancelAndJoin()
    }

    private companion object {
        const val ME = "@me:spiral.test"
        const val OTHER = "@other:spiral.test"
    }
}
