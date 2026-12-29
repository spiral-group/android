/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.people

import io.element.android.features.startchat.api.StartDMAction
import io.element.android.features.startchat.test.FakeStartDMAction
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.usersearch.api.PeopleDirectory
import io.element.android.libraries.usersearch.test.FakePeopleDirectory

fun aChatsPeopleSearch(
    directory: PeopleDirectory = FakePeopleDirectory(),
    roomListService: RoomListService = FakeRoomListService(),
    startDMAction: StartDMAction = FakeStartDMAction(),
) = ChatsPeopleSearch(
    directory = directory,
    roomListService = roomListService,
    startDMAction = startDMAction,
)
