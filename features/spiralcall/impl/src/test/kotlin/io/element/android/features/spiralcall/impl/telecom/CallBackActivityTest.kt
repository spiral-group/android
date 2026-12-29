/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.telecom.TelecomManager
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.impl.ui.CallStarts
import io.element.android.features.spiralcall.impl.ui.EndCurrentCallActivity
import io.element.android.features.spiralcall.impl.ui.FakeCallRegistry
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast
import io.element.android.libraries.spiral.strings.R as SpiralR

/** T3 (§ 3, `android-intent-security`): the dialer's redial. Only `ACTION_CALL_BACK`; a kept call starts, anything else explains. */
class CallBackActivityTest : RobolectricTest() {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val me = SessionId("@me:spiral.md")
    private val room = RoomId("!dm:spiral.md")
    private val uuid = "1775075f-0b6c-4c84-9e33-0f2c7f1f6a10"
    private val table = FakeCallBackTable().apply { calls[uuid] = CallBackTarget(me, room, CallMedia.VIDEO) }
    private val rooms = FakeCallBackRooms()
    private val registry = FakeCallRegistry()
    private var injected = 0

    @Before
    fun setUp() {
        CallBackActivity.bindingsOf = {
            object : CallBackActivityBindings {
                override fun inject(activity: CallBackActivity) {
                    injected++
                    activity.table = table
                    activity.rooms = rooms
                    activity.callStarts = CallStarts(registry)
                }
            }
        }
        // The app's launcher, which an explained redial opens
        shadowOf(app.packageManager).apply {
            val launcher = ComponentName(app.packageName, "io.element.android.x.MainActivity")
            addActivityIfNotPresent(launcher)
            addIntentFilterForActivity(
                launcher,
                android.content.IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
    }

    @After
    fun tearDown() {
        CallBackActivity.bindingsOf = { error("not set") }
    }

    private fun redial(action: String? = TelecomManager.ACTION_CALL_BACK, uuid: String? = this.uuid, extras: Intent.() -> Unit = {}): CallBackActivity {
        val intent = Intent(app, CallBackActivity::class.java).setAction(action).apply {
            uuid?.let { putExtra(TelecomManager.EXTRA_UUID, it) }
            extras()
        }
        val screen = Robolectric.buildActivity(CallBackActivity::class.java, intent).setup().get()
        ShadowLooper.idleMainLooper()
        return screen
    }

    @Test
    fun `a kept call opens the call's screen for its account, room and media, and the redial screen goes`() {
        val screen = redial()
        val started = shadowOf(app).nextStartedActivity
        assertThat(started.component?.className).isEqualTo(SpiralCallActivity::class.java.name)
        val expected = SpiralCallActivity.startIntent(app, me, room, CallMedia.VIDEO)
        assertThat(started.extras!!.keySet().associateWith { started.extras!!.getString(it) })
            .isEqualTo(expected.extras!!.keySet().associateWith { expected.extras!!.getString(it) })
        assertThat(screen.isFinishing).isTrue()
    }

    // Operator, 2026-12-23
    @Test
    fun `a redial that would end the call the person is in asks first`() {
        registry.endedByStart.value = listOf("team")
        val screen = redial()
        val started = shadowOf(app).nextStartedActivity
        assertThat(started.component?.className).isEqualTo(EndCurrentCallActivity::class.java.name)
        assertThat(started.getStringExtra("md.spiral.EXTRA_ROOM_ID")).isEqualTo(room.value)
        assertThat(started.getStringExtra("md.spiral.EXTRA_MEDIA")).isEqualTo(CallMedia.VIDEO.name)
        assertThat(shadowOf(app).nextStartedActivity).isNull()
        assertThat(screen.isFinishing).isTrue()
    }

    @Test
    fun `any other action is refused before anything is read, and nothing opens`() {
        listOf(Intent.ACTION_VIEW, Intent.ACTION_CALL, Intent.ACTION_MAIN, null).forEach { action ->
            val screen = redial(action = action) { putExtra("md.spiral.EXTRA_ROOM_ID", room.value) }
            assertThat(screen.isFinishing).isTrue()
        }
        assertThat(injected).isEqualTo(0)
        assertThat(rooms.asked).isEmpty()
        assertThat(shadowOf(app).nextStartedActivity).isNull()
    }

    @Test
    fun `an unknown UUID opens the app with a short message and no call`() {
        val screen = redial(uuid = "2775075f-0b6c-4c84-9e33-0f2c7f1f6a10")
        assertThat(screen.isFinishing).isTrue()
        val started = shadowOf(app).nextStartedActivity
        assertThat(started.component?.className).isNotEqualTo(SpiralCallActivity::class.java.name)
        assertThat(started.action).isEqualTo(Intent.ACTION_MAIN)
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(app.getString(SpiralR.string.screen_call_back_open_chat))
    }

    @Test
    fun `a signed-out account and a left room open the app with their own message and no call`() {
        rooms.isJoined = false
        redial()
        assertThat(shadowOf(app).nextStartedActivity.component?.className).isNotEqualTo(SpiralCallActivity::class.java.name)
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(app.getString(SpiralR.string.screen_call_back_chat_left))

        rooms.isSignedIn = false
        redial()
        assertThat(shadowOf(app).nextStartedActivity.component?.className).isNotEqualTo(SpiralCallActivity::class.java.name)
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(app.getString(SpiralR.string.screen_call_back_sign_in_to_account))
    }

    @Test
    fun `the manifest exports it for ACTION_CALL_BACK alone`() {
        val info = app.packageManager.getActivityInfo(ComponentName(app, CallBackActivity::class.java), 0)
        assertThat(info.exported).isTrue()
        assertThat(info.launchMode).isEqualTo(ActivityInfo.LAUNCH_MULTIPLE)
        // As startActivity resolves it, with DEFAULT: Telecom's redial is an implicit intent (seen on API 37.2, T3)
        val resolved = app.packageManager.queryIntentActivities(
            Intent(TelecomManager.ACTION_CALL_BACK).setPackage(app.packageName),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        assertThat(resolved.map { it.activityInfo.name }).contains(CallBackActivity::class.java.name)
        val other = app.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW).setPackage(app.packageName), 0)
        assertThat(other.map { it.activityInfo.name }).doesNotContain(CallBackActivity::class.java.name)
    }

    @Test
    fun `only the system can start it, so an app that learnt a row's UUID can't place a call`() {
        // the T3 review: Telecom starts the redial as uid 1000, which holds every permission; no app or shell holds this one
        val info = app.packageManager.getActivityInfo(ComponentName(app, CallBackActivity::class.java), 0)
        assertThat(info.permission).isEqualTo(SYSTEM_ONLY)
    }

    companion object {
        /** Signature|privileged: the system has it, the shell and every installable app don't (checked on API 37.2). */
        const val SYSTEM_ONLY = "android.permission.BIND_INCALL_SERVICE"
    }
}
