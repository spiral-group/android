/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.accounts.AbstractAccountAuthenticator
import android.accounts.Account
import android.accounts.AccountAuthenticatorResponse
import android.accounts.AccountManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder

/**
 * Spiral's account exists only so that the contacts provider keeps the card's raw contacts (core-telecom-and-contacts.md § 4): it
 * holds no credential and signs nothing in. «Add account» in the phone's settings opens Spiral, where the person signs in, and
 * nothing else; the account itself is added by [ContactCardMirror] when there is a row to write.
 */
class SpiralAccountAuthenticatorService : Service() {
    private lateinit var authenticator: Authenticator

    override fun onCreate() {
        super.onCreate()
        authenticator = Authenticator(this)
    }

    override fun onBind(intent: Intent?): IBinder? = authenticator.iBinder

    private class Authenticator(private val context: Context) : AbstractAccountAuthenticator(context) {
        override fun addAccount(
            response: AccountAuthenticatorResponse?,
            accountType: String?,
            authTokenType: String?,
            requiredFeatures: Array<out String>?,
            options: Bundle?,
        ): Bundle = Bundle().apply {
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { putParcelable(AccountManager.KEY_INTENT, it) }
        }

        override fun editProperties(response: AccountAuthenticatorResponse?, accountType: String?): Bundle = unsupported()

        override fun confirmCredentials(response: AccountAuthenticatorResponse?, account: Account?, options: Bundle?): Bundle = unsupported()

        override fun getAuthToken(response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?): Bundle =
            unsupported()

        override fun getAuthTokenLabel(authTokenType: String?): String = unsupported()

        override fun updateCredentials(response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?): Bundle =
            unsupported()

        override fun hasFeatures(response: AccountAuthenticatorResponse?, account: Account?, features: Array<out String>?): Bundle = unsupported()

        /** The framework answers the caller `ERROR_CODE_UNSUPPORTED_OPERATION`. */
        private fun unsupported(): Nothing = throw UnsupportedOperationException()
    }
}
