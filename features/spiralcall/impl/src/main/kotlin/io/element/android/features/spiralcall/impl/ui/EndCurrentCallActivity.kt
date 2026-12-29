/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallTitles
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.ElementThemeApp
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

@ContributesTo(AppScope::class)
interface EndCurrentCallActivityBindings {
    fun inject(activity: EndCurrentCallActivity)
}

/**
 * The question before a call that would end the one the person is in (operator, 2026-12-23; iOS `CallStartQuestion`). A screen of its own,
 * with nothing but the question, because a call is started from other apps' screens too (the contact card, the call log): it stands over
 * whichever the person is on, which is there again after «Cancel». [CallStarts] opens it.
 *
 * One at a time (`singleTask`): a second tap finds it. It stands only while the calls it was asked about are the ones the person is in: one
 * ends, another is answered, the two are swapped, and it goes, with nothing started.
 */
class EndCurrentCallActivity : ComponentActivity() {
    @Inject lateinit var registry: CallRegistry

    @Inject lateinit var titles: CallTitles

    @Inject lateinit var appPreferencesStore: AppPreferencesStore

    @Inject lateinit var featureFlagService: FeatureFlagService

    @Inject lateinit var enterpriseService: EnterpriseService

    @Inject lateinit var buildMeta: BuildMeta

    /** The chat to call, and the calls that would end, as the question's intent says both: a screen made again (a rotation) asks the same. */
    private data class Target(val sessionId: SessionId, val roomId: RoomId, val media: CallMedia, val callIds: List<String>)

    private sealed interface Shown {
        /** The name isn't read yet: nothing shows, for as long as a look into the room takes. */
        data object Nothing : Shown

        data class Question(val name: String?) : Shown
    }

    private var target: Target? = null
    private val shown = MutableStateFlow<Shown>(Shown.Nothing)
    private var askJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // The screen behind shows under the bars too, dimmed as the rest of it: light icons read on that in both themes
        SystemBarStyle.dark(Color.TRANSPARENT).let { enableEdgeToEdge(statusBarStyle = it, navigationBarStyle = it) }
        super.onCreate(savedInstanceState)
        bindingsOf(this).inject(this)
        if (!ask()) return
        setContent {
            val colors by remember { enterpriseService.semanticColorsFlow(sessionId = null) }.collectAsState(SemanticColorsLightDark.default)
            ElementThemeApp(
                appPreferencesStore = appPreferencesStore,
                featureFlagService = featureFlagService,
                compoundLight = colors.light,
                compoundDark = colors.dark,
                buildMeta = buildMeta,
            ) {
                val question = shown.collectAsState().value as? Shown.Question ?: return@ElementThemeApp
                EndCurrentCallDialog(name = question.name, onConfirm = ::endAndCall, onDismiss = ::finish)
            }
        }
    }

    /** Asked again while it is up: a second tap on the same button changes nothing the person sees, another chat's is the latest ask. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ask()
    }

    /** False: there is nothing to ask, and the screen goes. */
    private fun ask(): Boolean {
        val next = targetOf(intent)
        if (next == null || !next.isAsAsked()) {
            finish()
            return false
        }
        val isSameChat = target?.let { it.sessionId == next.sessionId && it.roomId == next.roomId } == true
        target = next
        if (!isSameChat) shown.value = Shown.Nothing
        askJob?.cancel()
        askJob = lifecycleScope.launch {
            launch { registry.followEndedByStart(next.sessionId, next.roomId).first { it != next.callIds }.also { finish() } }
            shown.value = Shown.Question(withTimeoutOrNull(NAME_WAIT) { titles.of(next.sessionId, next.roomId) })
        }
        return true
    }

    private fun Target.isAsAsked() = registry.endedByStart(sessionId, roomId) == callIds

    private fun endAndCall() {
        val target = target?.takeUnless { isFinishing } ?: return
        // The calls may have changed since the last frame
        if (target.isAsAsked()) startActivity(SpiralCallActivity.startIntent(this, target.sessionId, target.roomId, target.media))
        finish()
    }

    companion object {
        private const val EXTRA_SESSION_ID = "md.spiral.EXTRA_SESSION_ID"
        private const val EXTRA_ROOM_ID = "md.spiral.EXTRA_ROOM_ID"
        private const val EXTRA_MEDIA = "md.spiral.EXTRA_MEDIA"
        private const val EXTRA_CALL_IDS = "md.spiral.EXTRA_CALL_IDS"

        /** The room is on this phone, so its name is there at once; a store that hangs doesn't hold the question back for good. */
        private val NAME_WAIT = 1.seconds

        @VisibleForTesting
        internal var bindingsOf: (Context) -> EndCurrentCallActivityBindings = { it.bindings() }

        /** [callIds]: the calls that would end, as they were at the tap. */
        internal fun intent(context: Context, sessionId: SessionId, roomId: RoomId, media: CallMedia, callIds: List<String>): Intent =
            Intent(context, EndCurrentCallActivity::class.java)
                .putExtra(EXTRA_SESSION_ID, sessionId.value)
                .putExtra(EXTRA_ROOM_ID, roomId.value)
                .putExtra(EXTRA_MEDIA, media.name)
                .putStringArrayListExtra(EXTRA_CALL_IDS, ArrayList(callIds))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

        private fun targetOf(intent: Intent): Target? {
            val sessionId = intent.getStringExtra(EXTRA_SESSION_ID) ?: return null
            val roomId = intent.getStringExtra(EXTRA_ROOM_ID) ?: return null
            val media = CallMedia.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_MEDIA) } ?: return null
            val callIds = intent.getStringArrayListExtra(EXTRA_CALL_IDS)?.takeIf { it.isNotEmpty() } ?: return null
            return Target(SessionId(sessionId), RoomId(roomId), media, callIds)
        }
    }
}

@Composable
internal fun EndCurrentCallDialog(name: String?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmationDialog(
        title = stringResource(SpiralStrings.screen_calls_end_current_title),
        // As the lists name a chat without a name
        content = stringResource(SpiralStrings.screen_calls_end_current_message, name ?: stringResource(CommonStrings.common_no_room_name)),
        submitText = stringResource(SpiralStrings.screen_calls_end_current_action),
        destructiveSubmit = true,
        onSubmitClick = onConfirm,
        onDismiss = onDismiss,
    )
}

@PreviewsDayNight
@Composable
internal fun EndCurrentCallDialogPreview() = ElementPreview {
    EndCurrentCallDialog(name = "Olena Koval", onConfirm = {}, onDismiss = {})
}
