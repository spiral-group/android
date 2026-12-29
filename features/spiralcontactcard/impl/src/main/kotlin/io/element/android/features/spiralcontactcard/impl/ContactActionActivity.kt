/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import io.element.android.features.call.api.ElementCallEntryPoint
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.deeplink.api.DeepLinkCreator
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.launch
import timber.log.Timber

@ContributesTo(AppScope::class)
interface ContactActionActivityBindings {
    fun inject(activity: ContactActionActivity)
}

/**
 * A tap on one of Spiral's rows of a contact's card (core-telecom-and-contacts.md § 4; T0 record, point 7): the contacts app sends
 * `ACTION_VIEW` of the row. It starts the call or opens the chat at once (operator, Q3 (a), Q4 (a)); with no direct chat yet, the
 * person's profile in Spiral, which has its own Message and Call; or opens Spiral with a short message when the person is no longer
 * matched or no account is signed in. Anything that isn't one of
 * Spiral's rows of Spiral's account is refused, and nothing is done.
 *
 * It shows nothing of its own, opens over the contacts app's task, and goes once it has acted; it stays until then because only a
 * visible activity may start the next one. A recreation never acts twice.
 */
class ContactActionActivity : ComponentActivity() {
    @Inject lateinit var resolver: ContactActionResolver
    @Inject lateinit var elementCallEntryPoint: ElementCallEntryPoint
    @Inject lateinit var deepLinkCreator: DeepLinkCreator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tap = ContactActionIntent.tapOf(intent)
        if (savedInstanceState != null || tap == null) {
            if (tap == null) Timber.w("A contact row's action was refused")
            finish()
            return
        }
        bindingsOf(this).inject(this)
        lifecycleScope.launch {
            perform(resolver.resolve(tap))
            finish()
        }
    }

    private fun perform(action: ContactAction) = performContactAction(action, elementCallEntryPoint, deepLinkCreator)

    companion object {
        @VisibleForTesting
        internal var bindingsOf: (Context) -> ContactActionActivityBindings = { it.bindings() }
    }
}

/**
 * Does what a tap on a row, or an interaction the system sent (T5), leads to: starts the call or opens Spiral there, or opens Spiral
 * with a short message.
 */
internal fun Activity.performContactAction(action: ContactAction, elementCallEntryPoint: ElementCallEntryPoint, deepLinkCreator: DeepLinkCreator) {
    Timber.i("A contact row's action: ${action.javaClass.simpleName}")
    when (action) {
        is ContactAction.Call -> elementCallEntryPoint.startCall(action.callData)
        is ContactAction.OpenChat -> openApp(deepLinkCreator, action.sessionId, action.roomId)
        is ContactAction.OpenProfile -> openApp(deepLinkCreator, link = action.url)
        ContactAction.Refused -> Unit
        ContactAction.SignedOut -> openApp(deepLinkCreator, message = SpiralStrings.screen_contact_card_signed_out)
        ContactAction.NotMatched -> openApp(deepLinkCreator, message = SpiralStrings.screen_contact_card_not_found)
        is ContactAction.NoChat -> openApp(deepLinkCreator, action.sessionId, message = SpiralStrings.screen_contact_card_no_chat)
        ContactAction.Failed -> openApp(deepLinkCreator, message = CommonStrings.error_unknown)
        ContactAction.Ambiguous -> openApp(deepLinkCreator)
    }
}

/**
 * Spiral's own entry: [link], the app's own link to a person, as a link to them opens; else as a notification opens it, the room,
 * else the account's list; else whatever the app shows first.
 */
private fun Activity.openApp(
    deepLinkCreator: DeepLinkCreator,
    sessionId: SessionId? = null,
    roomId: RoomId? = null,
    @StringRes message: Int? = null,
    link: String? = null,
) {
    message?.let { Toast.makeText(applicationContext, it, Toast.LENGTH_LONG).show() }
    val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
    val uri = link ?: sessionId?.let { deepLinkCreator.create(it, roomId, null, null) }
    val intent = uri?.let { Intent(Intent.ACTION_VIEW, it.toUri()).setComponent(launch.component) } ?: launch
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
