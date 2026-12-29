/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl.everyone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.spiralinvite.impl.RetryLine
import io.element.android.features.spiralinvite.impl.localpart
import io.element.android.libraries.designsystem.atomic.atoms.PlaceholderAtom
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.placeholderBackground
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

internal const val EVERYONE_LIST_TAG = "spiral_invite-everyone_list"
internal const val EVERYONE_PERSON_TAG = "spiral_invite-everyone_person"
internal const val EVERYONE_MORE_TAG = "spiral_invite-everyone_more"

private val AVATAR = AvatarSize.RoomListItem
private val ROW_HEIGHT = 72.dp
private val SIDE = 16.dp

/** This many rows before the end, the next page is asked for. */
private const val PREFETCH_ROWS = 10

/** A row flung past sooner than this asks for no profile. */
private val SEEN_AFTER = 60.milliseconds

private const val LARGE_FONT_SCALE = 1.5f
private const val LARGE_FONT_NAME_LINES = 4
private const val LOADING_ROWS = 12
private const val KEY_MORE = "more"

/** Everyone you invited (1.0.1): who came by the person's unlimited link, newest first; a tap opens the profile. */
@Composable
fun EveryoneView(
    state: EveryoneState,
    onOpenUser: (UserId) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                titleStr = stringResource(SpiralStrings.screen_invite_people_everyone),
                navigationIcon = { BackButton(onClick = onBackClick) },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val content = state.content) {
                EveryoneContent.Loading -> LoadingRows()
                EveryoneContent.Failed -> Failure(onRetry = { state.eventSink(EveryoneEvent.Retry) })
                is EveryoneContent.People -> if (content.people.isEmpty()) {
                    Nobody()
                } else {
                    PeopleList(content, onOpenUser, state.eventSink)
                }
            }
        }
    }
}

@Composable
private fun PeopleList(content: EveryoneContent.People, onOpenUser: (UserId) -> Unit, eventSink: (EveryoneEvent) -> Unit) {
    val listState = rememberLazyListState()
    val latestEventSink by rememberUpdatedState(eventSink)
    val newest = content.people.first().userId
    val drawnBefore = remember { DrawnBefore(newest) }
    SideEffect {
        // A list at its top stays there, and shows who just came over it; elsewhere it keeps the person it is at
        if (drawnBefore.newest != newest && !listState.canScrollBackward) listState.requestScrollToItem(0)
        drawnBefore.newest = newest
    }
    LaunchedEffect(listState, content.more, content.people.size) {
        if (content.more != MorePeople.Ready) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.first { it >= content.people.size - PREFETCH_ROWS }
        latestEventSink(EveryoneEvent.LoadMore)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag(EVERYONE_LIST_TAG)) {
        items(content.people, key = { it.userId.value }) { person ->
            LaunchedEffect(person.userId) {
                delay(SEEN_AFTER)
                latestEventSink(EveryoneEvent.PersonShown(person.userId))
            }
            PersonRow(person, onClick = { onOpenUser(person.userId) })
        }
        more(content.more, onRetry = { eventSink(EveryoneEvent.LoadMore) })
    }
}

private class DrawnBefore(var newest: UserId)

private fun LazyListScope.more(more: MorePeople, onRetry: () -> Unit) {
    if (more == MorePeople.None) return
    item(key = KEY_MORE) {
        RetryLine(
            isReading = more != MorePeople.Failed,
            onRetry = onRetry,
            modifier = Modifier
                .testTag(EVERYONE_MORE_TAG)
                .heightIn(min = ROW_HEIGHT)
                .padding(horizontal = SIDE, vertical = 8.dp),
        )
    }
}

@Composable
private fun PersonRow(person: EveryonePerson, onClick: () -> Unit) {
    val user = person.user
    PersonRowLayout(
        name = user?.let { it.displayName ?: localpart(it.userId) },
        day = person.day,
        modifier = Modifier
            .testTag(EVERYONE_PERSON_TAG)
            .clickable(onClickLabel = stringResource(SpiralStrings.spiral_screen_bottom_sheet_manage_room_member_member_user_info), onClick = onClick),
    ) {
        if (user == null) AvatarPlaceholder() else Avatar(avatarData = user.getAvatarData(AVATAR), avatarType = AvatarType.User)
    }
}

/** `null` for what isn't known yet: it has its place at its final size. */
@Composable
private fun PersonRowLayout(
    name: String?,
    day: String?,
    modifier: Modifier = Modifier,
    avatar: @Composable () -> Unit,
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT)
                .padding(horizontal = SIDE, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SIDE),
        ) {
            avatar()
            Column(modifier = Modifier.weight(1f)) {
                Line(
                    text = name,
                    style = ElementTheme.typography.fontBodyLgMedium,
                    color = ElementTheme.colors.textPrimary,
                    placeholderWidth = 128.dp,
                    maxLines = if (LocalDensity.current.fontScale < LARGE_FONT_SCALE) 1 else LARGE_FONT_NAME_LINES,
                )
                Line(
                    text = day,
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                    placeholderWidth = 88.dp,
                )
            }
        }
        HorizontalDivider(modifier = Modifier.padding(start = SIDE + AVATAR.dp + SIDE))
    }
}

/** `null` holds the place of one line. */
@Composable
private fun Line(text: String?, style: TextStyle, color: Color, placeholderWidth: Dp, maxLines: Int = Int.MAX_VALUE) {
    val loading = stringResource(CommonStrings.common_loading)
    Box(
        modifier = if (text == null) Modifier.clearAndSetSemantics { contentDescription = loading } else Modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text = text ?: " ", style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        if (text == null) PlaceholderAtom(width = placeholderWidth, height = 12.dp)
    }
}

@Composable
private fun AvatarPlaceholder() {
    Box(modifier = Modifier.size(AVATAR.dp).background(ElementTheme.colors.placeholderBackground, CircleShape))
}

@Composable
private fun LoadingRows() {
    val loading = stringResource(CommonStrings.common_loading)
    // Read as one «Loading», not as one a row. A list, so that the rows a screen has no place for aren't squeezed into it
    LazyColumn(modifier = Modifier.clearAndSetSemantics { contentDescription = loading }, userScrollEnabled = false) {
        items(LOADING_ROWS) { PersonRowLayout(name = null, day = null) { AvatarPlaceholder() } }
    }
}

/** Nobody is there any more. */
@Composable
private fun Nobody() {
    Text(
        text = stringResource(SpiralStrings.screen_invite_people_nobody_yet),
        style = ElementTheme.typography.fontHeadingSmMedium,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
    )
}

/** As the likes of a post (`FeedEmptyState`): in the middle, scrolled when the font is large. */
@Composable
private fun Failure(onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Icon(imageVector = CompoundIcons.Error(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(32.dp))
        Text(
            text = stringResource(CommonStrings.error_unknown),
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Button(text = stringResource(CommonStrings.action_retry), onClick = onRetry)
    }
}

/** What the page can show; the pictures' names say which state each is. */
internal enum class EveryoneCase { Loading, People, LoadingMore, MoreFailed, Failed }

internal class EveryoneCasePreviewParam : PreviewParameterProvider<EveryoneCase> {
    override val values = EveryoneCase.entries.asSequence()
}

internal fun EveryoneCase.toState(locale: Locale = Locale.UK) = EveryoneState(
    content = when (this) {
        EveryoneCase.Loading -> EveryoneContent.Loading
        EveryoneCase.People -> somePeople(count = 10, more = MorePeople.Ready, locale = locale)
        EveryoneCase.LoadingMore -> somePeople(count = 4, more = MorePeople.Loading, unread = 1, locale = locale)
        EveryoneCase.MoreFailed -> somePeople(count = 4, more = MorePeople.Failed, locale = locale)
        EveryoneCase.Failed -> EveryoneContent.Failed
    },
    eventSink = {},
)

/** An empty one: no display name. */
private val someNames = (
    "Sofia Moroz,Denys Kravchuk,Bartholomew-Maximilian Castellanos de la Fuente,Artem Boiko,,Maksym Hnatiuk,Oleh Lysenko,Nastia Tkach," +
        "Roman Shevchuk,Vira Koval"
    ).split(',')

private val someDay = LocalDate.of(2026, 12, 24)

/** `unread`: how many at the end have no profile yet. */
internal fun somePeople(count: Int, more: MorePeople, unread: Int = 0, locale: Locale = Locale.UK) = EveryoneContent.People(
    people = List(count) { index ->
        val userId = UserId("@person$index:spiral.md")
        EveryonePerson(
            userId = userId,
            user = if (index >= count - unread) null else MatrixUser(userId, someNames[index % someNames.size].ifEmpty { null }),
            day = dayAndMonth(someDay.minusDays(index / 3L), today = someDay, locale = locale),
        )
    }.toImmutableList(),
    more = more,
)

@PreviewsDayNight
@Composable
internal fun EveryoneViewPreview(@PreviewParameter(EveryoneCasePreviewParam::class) case: EveryoneCase) = ElementPreview {
    EveryoneView(state = case.toState(LocalConfiguration.current.locales[0]), onOpenUser = {}, onBackClick = {})
}
