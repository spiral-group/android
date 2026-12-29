/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralaccount.impl.phone

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.lockscreen.test.FakeLockScreenService
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.A_SESSION_ID_2
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAppTask
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

private const val PAGE = "https://id.spiral.md/phone/link?ticket=Hc"

class DefaultPhonePagesTest : RobolectricTest() {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val lock = FakeLockScreenService()
    private val pages = DefaultPhonePages(context, lock, PhonePageTasks(context))

    private fun installBrowser() {
        val launcher = ComponentName(context, "Main")
        shadowOf(context.packageManager).addActivityIfNotPresent(launcher)
        shadowOf(context.packageManager).addIntentFilterForActivity(launcher, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        val asked = listOf(
            Intent("android.support.customtabs.action.CustomTabsService").setPackage(BROWSER),
            Intent(Intent.ACTION_VIEW, Uri.parse("http://")),
        )
        val browser = ResolveInfo()
        browser.activityInfo = ActivityInfo()
        browser.activityInfo.packageName = BROWSER
        browser.activityInfo.name = "Tab"
        browser.serviceInfo = ServiceInfo()
        browser.serviceInfo.packageName = BROWSER
        browser.serviceInfo.name = "Tabs"
        asked.forEach { shadowOf(context.packageManager).addResolveInfoForIntent(it, browser) }
    }

    /** The app's task whose root is [base]. */
    private fun task(base: Intent): Pair<ActivityManager.AppTask, ShadowAppTask> {
        val task = Shadow.newInstanceOf(ActivityManager.AppTask::class.java)
        val shadow = shadowOf(task)
        shadow.setTaskInfo(ActivityManager.RecentTaskInfo().apply { baseIntent = base })
        return task to shadow
    }

    private fun setTasks(vararg tasks: ActivityManager.AppTask) {
        shadowOf(context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).setAppTasks(tasks.toList())
    }

    private suspend fun openPage(): Pair<ActivityManager.AppTask, ShadowAppTask> {
        installBrowser()
        assertThat(pages.open(A_SESSION_ID, PAGE)).isTrue()
        return task(shadowOf(context).nextStartedActivity)
    }

    @Test
    fun `an open page is brought back for its account while its link can live`() = runTest {
        val (page, shadow) = openPage()
        val (other, otherShadow) = task(Intent(context, Activity::class.java))
        setTasks(other, page)
        assertThat(pages.isOpen(A_SESSION_ID)).isTrue()
        assertThat(pages.isOpen(A_SESSION_ID_2)).isFalse()
        assertThat(pages.resume(A_SESSION_ID_2)).isFalse()
        assertThat(pages.resume(A_SESSION_ID)).isTrue()
        assertThat(shadow.hasMovedToFront()).isTrue()
        assertThat(otherShadow.hasMovedToFront()).isFalse()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(15))
        assertThat(pages.isOpen(A_SESSION_ID)).isFalse()
    }

    @Test
    fun `a page whose tab is a card can't be brought back from here, and nothing promises it`() = runTest {
        val (page, shadow) = openPage()
        setTasks(page)
        val info = requireNotNull(page.taskInfo)
        info.topActivity = ComponentName(BROWSER, "Tab")
        assertThat(pages.resume(A_SESSION_ID)).isTrue()
        assertThat(shadow.hasMovedToFront()).isTrue()
        // A system that doesn't say what is on top: as a page with its tab
        info.topActivity = null
        assertThat(pages.resume(A_SESSION_ID)).isTrue()
        assertThat(pages.isOpen(A_SESSION_ID)).isTrue()
        info.topActivity = ComponentName(context, PhonePageActivity::class.java)
        assertThat(pages.isOpen(A_SESSION_ID)).isFalse()
        assertThat(pages.resume(A_SESSION_ID)).isFalse()
    }

    @Test
    fun `a page that came back closes, as does the one before a new one, and nothing else of the app`() = runTest {
        val (page, shadow) = openPage()
        val (other, otherShadow) = task(Intent(context, Activity::class.java))
        setTasks(other, page)
        pages.onReturned(A_SESSION_ID_2.value)
        assertThat(shadow.isFinishedAndRemoved).isFalse()
        pages.onReturned(A_SESSION_ID.value)
        assertThat(shadow.isFinishedAndRemoved).isTrue()
        assertThat(otherShadow.isFinishedAndRemoved).isFalse()
        val (older, olderShadow) = task(PhonePageActivity.intent(context, PAGE, A_SESSION_ID.value, 0))
        setTasks(older)
        pages.open(A_SESSION_ID, PAGE)
        assertThat(olderShadow.isFinishedAndRemoved).isTrue()
    }

    @Test
    fun `with the app's PIN the page isn't in the recent apps, and without one it is`() = runTest {
        installBrowser()
        for (hasPin in listOf(false, true)) {
            lock.setIsPinSetup(hasPin)
            pages.open(A_SESSION_ID, PAGE)
            val isExcluded = shadowOf(context).nextStartedActivity.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS != 0
            assertThat(isExcluded).isEqualTo(hasPin)
        }
    }

    @Test
    fun `a browser without tabs opens the page in its own window, and with no browser there is none`() = runTest {
        assertThat(pages.open(A_SESSION_ID, PAGE)).isTrue()
        val opened = shadowOf(context).nextStartedActivity
        assertThat(opened.dataString).isEqualTo(PAGE)
        assertThat(opened.selector?.categories).containsExactly(Intent.CATEGORY_APP_BROWSER)
        assertThat(pages.resume(A_SESSION_ID)).isFalse()
        shadowOf(context).checkActivities(true)
        assertThat(pages.open(A_SESSION_ID, PAGE)).isFalse()
    }

    /** The activity under the tab, as the tab covers it. */
    private fun coveredByItsTab(hasEarlyResult: Boolean = false): ActivityController<PhonePageActivity> {
        installBrowser()
        val intent = PhonePageActivity.intent(context, PAGE, A_SESSION_ID.value, 0)
        assertThat(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isNotEqualTo(0)
        val controller = Robolectric.buildActivity(PhonePageActivity::class.java, intent).setup()
        val tab = shadowOf(controller.get()).peekNextStartedActivityForResult()
        assertThat(tab.intent.dataString).isEqualTo(PAGE)
        assertThat(tab.intent.`package`).isEqualTo(BROWSER)
        assertThat(tab.intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK).isEqualTo(0)
        // The browser says how the tab ended by it
        assertThat(tab.requestCode).isAtLeast(0)
        controller.pause()
        if (hasEarlyResult) {
            controller.closeTab()
            controller.resume()
            assertThat(controller.get().isFinishing).isFalse()
            assertThat(launches()).isEqualTo(0)
            controller.pause()
        }
        controller.stop()
        assertThat(controller.get().isFinishing).isFalse()
        return controller
    }

    private fun ActivityController<PhonePageActivity>.closeTab() = shadowOf(get()).run {
        receiveResult(peekNextStartedActivityForResult().intent, Activity.RESULT_CANCELED, null)
    }

    @Test
    fun `a closed tab ends the page's task, and Spiral comes to the front`() {
        val controller = coveredByItsTab()
        controller.restart().start()
        controller.closeTab()
        controller.resume()
        assertThat(controller.get().isFinishing).isTrue()
        assertThat(launches()).isEqualTo(1)
    }

    @Test
    fun `a minimised tab is still open, so its task stays, out of the recent apps, and Spiral isn't covered by it`() {
        val controller = coveredByItsTab()
        val (task, shadow) = task(PhonePageActivity.intent(context, PAGE, A_SESSION_ID.value, 0))
        val (other, otherShadow) = task(Intent(context, Activity::class.java))
        setTasks(other, task)
        controller.restart().start().resume()
        assertThat(controller.get().isFinishing).isFalse()
        assertThat(launches()).isEqualTo(1)
        assertThat(shadow.isExcludedFromRecents).isTrue()
        assertThat(otherShadow.isExcludedFromRecents).isFalse()
        // Its card was closed since: the browser says so once the person comes back to the page
        controller.pause().stop().restart().start()
        controller.closeTab()
        controller.resume()
        assertThat(controller.get().isFinishing).isTrue()
    }

    @Test
    fun `a browser's result at once leaves its page alone, and coming back from the page ends the task`() {
        val controller = coveredByItsTab(hasEarlyResult = true)
        controller.restart().start().resume()
        assertThat(controller.get().isFinishing).isTrue()
        assertThat(launches()).isEqualTo(1)
    }

    @Test
    fun `an activity made anew remembers a result that came at once`() {
        val state = Bundle().also { coveredByItsTab(hasEarlyResult = true).saveInstanceState(it) }
        val anew = Robolectric.buildActivity(PhonePageActivity::class.java, PhonePageActivity.intent(context, PAGE, A_SESSION_ID.value, 0)).setup(state)
        assertThat(anew.get().isFinishing).isTrue()
    }

    /** How often Spiral itself was brought to the front. */
    private fun launches() = generateSequence { shadowOf(context).nextStartedActivity }.count { it.action == Intent.ACTION_MAIN }

    private companion object {
        const val BROWSER = "com.android.chrome"
    }
}
