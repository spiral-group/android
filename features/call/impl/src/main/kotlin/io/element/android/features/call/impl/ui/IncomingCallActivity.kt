/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.call.impl.ui

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.Inject
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.features.call.impl.di.CallBindings
import io.element.android.features.call.impl.notifications.CallNotificationData
import io.element.android.features.call.impl.spiral.SpiralIncomingCallScreen
import io.element.android.features.call.impl.spiral.callNotificationData
import io.element.android.features.call.impl.spiral.ringId
import io.element.android.features.call.impl.spiral.toRing
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.features.spiralcall.impl.registry.CallRegistry
import io.element.android.features.spiralcall.impl.registry.CallStart
import io.element.android.features.spiralcall.impl.ui.SpiralCallActivity
import io.element.android.features.spiralcall.impl.ui.openAppSettings
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.designsystem.theme.ElementThemeApp
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Activity that's displayed as a full screen intent when an incoming call is received.
 *
 * AGENT-PLATFORM: Spiral's answer (K1-K3 § 6.5, W7 § 10.2). The microphone is asked for first (after the keyguard on a
 * locked phone, while the ring goes on); the answer happens in [onResume], while this activity is visible, because Android
 * starts a microphone service only from a visible activity; the registry starts the service first and only then answers.
 * Refused, nothing joins and the ring goes on, so another device can answer.
 */
class IncomingCallActivity : AppCompatActivity() {
    companion object {
        /**
         * Extra key for the notification data.
         */
        const val EXTRA_NOTIFICATION_DATA = "EXTRA_NOTIFICATION_DATA"

        /**
         * Answer straight away rather than showing the incoming-call screen.
         *
         * Set by the notification's Answer action, which has already asked the user - showing them
         * the same question again would be the bug. The screen is for the full-screen intent, where
         * the user has not answered anything yet.
         */
        const val EXTRA_ANSWER_IMMEDIATELY = "EXTRA_ANSWER_IMMEDIATELY"

        private const val STATE_ANSWER_WANTED = "answer_wanted" // AGENT-PLATFORM
        private const val STATE_ANSWERING = "answering" // AGENT-PLATFORM

        @VisibleForTesting
        internal var bindingsOf: (Context) -> CallBindings = { it.bindings() } // AGENT-PLATFORM
    }

    @Inject
    lateinit var registry: CallRegistry // AGENT-PLATFORM

    @Inject
    lateinit var appPreferencesStore: AppPreferencesStore

    @Inject
    lateinit var featureFlagService: FeatureFlagService

    @Inject
    lateinit var enterpriseService: EnterpriseService

    @Inject
    lateinit var buildMeta: BuildMeta

    @AppCoroutineScope
    @Inject lateinit var appCoroutineScope: CoroutineScope

    // AGENT-PLATFORM: the ring this screen is for, what the person asked, and what the screen says
    private lateinit var notificationData: CallNotificationData
    private var ringId = ""
    private var isAnswerWanted = false

    /** The answer is under way: Accept, Decline and Back wait for it, so it is never cut in half. */
    private val isAnswering = mutableStateOf(false)

    /** A permission (or the keyguard before it) is being asked: onResume, which follows its dialog, doesn't ask again. */
    private var isAsking = false
    private val alert = mutableStateOf<IncomingCallAlert?>(null)

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        isAsking = false
        if (result[Manifest.permission.RECORD_AUDIO] == true || hasMicrophone()) {
            // onResume follows the permission dialog and answers there, visible
            if (isInFront) answerIfWanted()
        } else {
            isAnswerWanted = false
            alert.value = IncomingCallAlert.MicrophoneDenied
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        bindingsOf(this).inject(this) // AGENT-PLATFORM: a seam for the tests

        // Set flags so it can be displayed in the lock screen
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )

        val data = intent?.callNotificationData(EXTRA_NOTIFICATION_DATA) // AGENT-PLATFORM
        if (data == null) {
            // No data, finish the activity
            finish()
            return
        }
        notificationData = data
        ringId = intent.ringId().orEmpty()
        isAnswerWanted = savedInstanceState?.getBoolean(STATE_ANSWER_WANTED) ?: intent.getBooleanExtra(EXTRA_ANSWER_IMMEDIATELY, false)
        // AGENT-PLATFORM: an answer under way when this screen was recreated runs on in the registry: this one waits for it
        val wasAnswering = savedInstanceState?.getBoolean(STATE_ANSWERING) == true
        // AGENT-PLATFORM: answering from the start, so the ring's end (its answer made the call) doesn't close this screen first
        isAnswering.value = wasAnswering
        // AGENT-PLATFORM: a ring the registry doesn't know (its process died) can't be answered: its notification ends with this screen
        val slots = registry.slots.value
        if (!wasAnswering && slots.ringing?.id != ringId && slots.accepted?.id != ringId) {
            appCoroutineScope.launch { registry.clearUnknownRing(ringId) }
            finish()
            return
        }
        // AGENT-PLATFORM: Back leaves the ring ringing, but never cuts an answer under way in half
        onBackPressedDispatcher.addCallback(this) { if (!isAnswering.value) finish() }
        setContent {
            val colors by remember {
                enterpriseService.semanticColorsFlow(sessionId = data.sessionId)
            }.collectAsState(SemanticColorsLightDark.default)
            ElementThemeApp(
                appPreferencesStore = appPreferencesStore,
                featureFlagService = featureFlagService,
                compoundLight = colors.light,
                compoundDark = colors.dark,
                buildMeta = buildMeta,
            ) {
                SpiralIncomingCallScreen( // AGENT-PLATFORM: iOS's incoming call (W7 § 9)
                    notificationData = data,
                    onAnswer = { onAnswer() },
                    onCancel = ::onCancel,
                    isAnswering = isAnswering.value,
                    alert = alert.value,
                    onDismissAlert = { alert.value = null },
                    onOpenSettings = {
                        alert.value = null
                        openAppSettings()
                    },
                )
            }
        }

        // AGENT-PLATFORM: the screen leaves when its ring is over, unless it is answering it
        lifecycleScope.launch {
            registry.slots.filter { slots -> !isAnswering.value && slots.ringing?.id != ringId && slots.accepted?.id != ringId }.first()
            finish()
        }
        if (wasAnswering) awaitTheAnswer() // AGENT-PLATFORM
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_ANSWER_WANTED, isAnswerWanted)
        outState.putBoolean(STATE_ANSWERING, isAnswering.value) // AGENT-PLATFORM
    }

    /**
     * The Answer action can arrive while this activity is already showing the ringing screen, because
     * the full screen intent put it there and it is `singleTask`. That delivers a new intent instead
     * of recreating the activity, so the answer has to be handled here as well as in [onCreate] - and
     * [setIntent] has to run first, or everything reading `intent` afterwards would still see the one
     * the activity was created with.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // AGENT-PLATFORM: answered in onResume, which follows
        if (intent.getBooleanExtra(EXTRA_ANSWER_IMMEDIATELY, false)) isAnswerWanted = true
    }

    // AGENT-PLATFORM: the lifecycle says RESUMED only after onResume returns: the answer goes by this, set first thing
    private var isInFront = false

    override fun onResume() {
        super.onResume()
        isInFront = true // AGENT-PLATFORM
        answerIfWanted() // AGENT-PLATFORM
    }

    override fun onPause() {
        isInFront = false // AGENT-PLATFORM
        super.onPause()
    }

    private fun onAnswer() {
        isAnswerWanted = true
        answerIfWanted()
    }

    /** AGENT-PLATFORM: the microphone first; then, visible, the registry starts the service and answers (K1-K3 § 6.5). */
    private fun answerIfWanted() {
        // A screen already leaving (a ring the registry doesn't know) answers nothing
        val isFree = !isAnswering.value && !isAsking && !isFinishing
        if (!isAnswerWanted || !isFree || !isInFront) return
        if (!hasMicrophone()) {
            askForMicrophone()
            return
        }
        isAnswerWanted = false
        awaitTheAnswer()
    }

    /** AGENT-PLATFORM: the answer, or the one already under way for this ring (the registry joins them), and its outcome. */
    private fun awaitTheAnswer() {
        isAnswering.value = true
        lifecycleScope.launch {
            when (val answer = registry.answer(ringId)) {
                is CallStart.Started -> {
                    startActivity(SpiralCallActivity.openIntent(this@IncomingCallActivity, answer.id))
                    finish()
                }
                CallStart.ServiceRefused -> {
                    isAnswering.value = false
                    alert.value = IncomingCallAlert.CouldNotConnect
                }
                CallStart.PhoneCallActive, CallStart.Gone -> finish()
            }
        }
    }

    // AGENT-PLATFORM: the microphone before the answer (W7 § 10.2)
    private fun hasMicrophone() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** On a locked phone the keyguard goes first: the system's permission dialog isn't shown over it (W7 § 10.2). */
    private fun askForMicrophone() {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            // A video call's camera, asked with it; refused, the call goes on as audio
            if (!notificationData.audioOnly) add(Manifest.permission.CAMERA)
        }.toTypedArray()
        isAsking = true
        val keyguard = getSystemService<KeyguardManager>()
        if (keyguard?.isKeyguardLocked == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            keyguard.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() = permissions.launch(wanted)

                    override fun onDismissCancelled() {
                        isAsking = false
                        isAnswerWanted = false
                    }

                    override fun onDismissError() = onDismissCancelled()
                }
            )
        } else { // AGENT-PLATFORM
            permissions.launch(wanted)
        }
    }

    private fun onCancel() {
        if (isAnswering.value) return // AGENT-PLATFORM: the answer under way goes first
        // AGENT-PLATFORM: this ring, by its own data: a decline still goes out when the registry forgot it (K1-K3 § 6.3 row 5)
        val ring = notificationData.toRing()
        appCoroutineScope.launch { registry.decline(ringId, ring) }
        finish()
    }
}

/** AGENT-PLATFORM: what the ring's screen may have to say. */
enum class IncomingCallAlert { MicrophoneDenied, CouldNotConnect }
