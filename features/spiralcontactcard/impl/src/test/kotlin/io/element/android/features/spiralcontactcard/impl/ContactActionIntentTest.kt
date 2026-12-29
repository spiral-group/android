/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcontactcard.impl

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContactActionIntentTest {
    private val alias = ComponentName("md.spiral.messenger", ContactActionIntent.CALL_ALIAS)
    private val activity = ComponentName("md.spiral.messenger", ContactActionActivity::class.java.name)

    private fun view(uri: String, type: String? = CardKind.CALL.mimeType) =
        Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), type).setComponent(if (type == CardKind.MESSAGE.mimeType) activity else alias)

    private fun dataIdOf(intent: Intent?) = ContactActionIntent.tapOf(intent)?.dataId

    @Test
    fun `the contacts app's view of one of Spiral's rows gives the row`() {
        // As Google Contacts sends it (T0 record, point 7)
        val intent = view("content://com.android.contacts/data/42").putExtra("third_party_action", CardKind.CALL.mimeType)
        assertThat(dataIdOf(intent)).isEqualTo(42L)
        assertThat(dataIdOf(view("content://com.android.contacts/data/7", CardKind.MESSAGE.mimeType))).isEqualTo(7L)
    }

    @Test
    fun `another action is refused`() {
        val intent = view("content://com.android.contacts/data/42").setAction(Intent.ACTION_CALL)
        assertThat(dataIdOf(intent)).isNull()
        assertThat(dataIdOf(Intent())).isNull()
        assertThat(dataIdOf(null)).isNull()
    }

    @Test
    fun `another type is refused`() {
        assertThat(dataIdOf(view("content://com.android.contacts/data/42", "vnd.android.cursor.item/phone_v2"))).isNull()
    }

    @Test
    fun `a uri of another provider, another table or no row is refused`() {
        listOf(
            "content://com.evil.provider/data/42",
            "content://com.android.contacts/raw_contacts/42",
            "content://com.android.contacts/data",
            "content://com.android.contacts/data/42/entities",
            "content://com.android.contacts/data/abc",
            "content://com.android.contacts/data/-1",
            "file:///com.android.contacts/data/42",
            "https://com.android.contacts/data/42",
        ).forEach { assertThat(dataIdOf(view(it))).isNull() }
    }

    @Test
    fun `a uri with a query that could change what is read is refused`() {
        assertThat(dataIdOf(view("content://com.android.contacts/data/42?caller_is_syncadapter=true"))).isNull()
    }

    @Test
    fun `the call rows come only through the alias, the message row only to the activity`() {
        val call = view("content://com.android.contacts/data/42")
        assertThat(ContactActionIntent.tapOf(call)).isEqualTo(ContactTap(42, CardKind.CALL))
        assertThat(ContactActionIntent.tapOf(view("content://com.android.contacts/data/42", CardKind.VIDEO.mimeType))).isEqualTo(ContactTap(42, CardKind.VIDEO))
        // Around the alias: the activity's own name, which READ_CONTACTS alone may start
        assertThat(ContactActionIntent.tapOf(Intent(call).setComponent(activity))).isNull()
        assertThat(ContactActionIntent.tapOf(view("content://com.android.contacts/data/42", CardKind.VIDEO.mimeType).setComponent(activity))).isNull()
        assertThat(ContactActionIntent.tapOf(Intent(call).setComponent(null))).isNull()
        val message = view("content://com.android.contacts/data/7", CardKind.MESSAGE.mimeType)
        assertThat(ContactActionIntent.tapOf(message)).isEqualTo(ContactTap(7, CardKind.MESSAGE))
        assertThat(ContactActionIntent.tapOf(Intent(message).setComponent(alias))).isNull()
    }
}
