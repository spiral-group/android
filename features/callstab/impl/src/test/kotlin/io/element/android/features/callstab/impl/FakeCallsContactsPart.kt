/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.element.android.features.callstab.api.CallsContacts
import io.element.android.features.callstab.api.CallsContactsPart
import io.element.android.features.callstab.api.ContactsAnswer
import io.element.android.features.hometabs.api.HomeTabScope
import io.element.android.libraries.designsystem.theme.components.Text

/** Contacts where [found] says who answers a query, and [isWhole] whether everybody was looked through. */
internal class FakeCallsContactsPart(
    private val isWhole: () -> Boolean = { true },
    private val found: (String) -> List<String> = { emptyList() },
) : CallsContactsPart {
    @Composable
    override fun present(): CallsContacts = remember { FakeCallsContacts(isWhole, found) }
}

internal open class FakeCallsContacts(
    private val isWhole: () -> Boolean = { true },
    private val found: (String) -> List<String> = { emptyList() },
) : CallsContacts {
    @Composable
    override fun Content(scope: HomeTabScope, contentPadding: PaddingValues, modifier: Modifier) = Text("its people")

    @Composable
    override fun rememberAnswer(query: String): ContactsAnswer? = remember(query, isWhole()) {
        if (query.isEmpty()) null else FakeContactsAnswer(query, *found(query).toTypedArray(), isWhole = isWhole())
    }

    @Composable
    override fun Overlay(scope: HomeTabScope) = Unit
}

/** People drawn as their IDs. A tap on one asks whether it may call, and tells [called]. */
internal class FakeContactsAnswer(
    override val query: String,
    vararg ids: String,
    override val isWhole: Boolean = true,
    private val called: MutableList<String> = mutableListOf(),
) : ContactsAnswer {
    override val ids = ids.toList()

    override fun LazyListScope.rows(scope: HomeTabScope, isEnabled: Boolean, mayCall: () -> Boolean, mayCallByName: () -> Boolean) {
        items(ids, key = { it }) { id -> Text("contact $id", modifier = Modifier.clickable(enabled = isEnabled) { if (mayCall()) called += id }) }
    }
}
