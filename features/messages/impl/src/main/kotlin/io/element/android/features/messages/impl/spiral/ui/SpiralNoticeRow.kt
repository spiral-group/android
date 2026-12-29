/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.spiral.content.SpiralWords
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeEvent
import io.element.android.features.messages.impl.spiral.notice.SpiralNoticeState
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.rememberPresenter
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralNoticeContent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.dateformatter.api.spiral.MonthCase
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.ui.messages.rememberRoomMember
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.SpiralNotice
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** A notice card (W3 §§ 10.1, 10.3): the agent telling its owner something, in the reader's words. */
@Composable
internal fun SpiralNoticeRow(
    event: TimelineItem.Event,
    content: SpiralNoticeContent,
    ownUserId: UserId,
    onOpenProfile: (UserId) -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    // Only the cards that read something beyond their event have a presenter: the consent card and the relayed note
    val state = if (content.notice.readsMore()) {
        val presenter: Presenter<SpiralNoticeState> = LocalTimelineItemPresenterFactories.current.rememberPresenter(content)
        presenter.present()
    } else {
        null
    }
    SpiralNoticeCard(event, content, state, ownUserId, onOpenProfile, zone)
}

private fun SpiralNotice.readsMore() = this is SpiralNotice.AiConsentNeeded || this is SpiralNotice.RelayedToOwner

/** The card for a [state] its presenter made; none for a card that reads nothing more. */
@Composable
internal fun SpiralNoticeCard(
    event: TimelineItem.Event,
    content: SpiralNoticeContent,
    state: SpiralNoticeState?,
    ownUserId: UserId,
    onOpenProfile: (UserId) -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val resources = LocalContext.current.resources
    val words = remember(resources) { SpiralWords(resources) }
    val notice = content.notice
    val relayedSender = notice.relayedSender()
    val relayedName = relayedSender?.let { rememberRoomMember(it)?.displayName?.takeIf(String::isNotBlank) }
        ?: state?.relayedPersonName
        ?: (notice as? SpiralNotice.RelayedToOwner)?.fromDisplayName // Until their profile is read, which has a newer name
    val isFromMe = relayedSender == ownUserId
    val profile = notice.profileToOpen(ownUserId)
    // While the reader doesn't allow AI, the whole card opens the setting; the action's own words say it (iOS: no hint). Not before the
    // room's first read answered.
    val opensAiSettings = notice is SpiralNotice.AiConsentNeeded && state?.readerAi == SpiralNoticeState.ReaderAi.NotAllowed
    // A second tap while Privacy opens would push it twice; the guard is let go when the room is in front again, which also reads a consent
    // that failed again (not on the first resume, where the presenter has just read)
    var isOpeningSettings by remember { mutableStateOf(false) }
    var hasResumed by remember { mutableStateOf(false) }
    val eventSink by rememberUpdatedState(state?.eventSink)
    LifecycleResumeEffect(Unit) {
        isOpeningSettings = false
        if (hasResumed) eventSink?.invoke(SpiralNoticeEvent.Resumed)
        hasResumed = true
        onPauseOrDispose {}
    }
    SpiralCard(
        icon = notice.icon(),
        iconDescription = notice.providerName(),
        // The title agrees with the body (iOS `aiConsentTitle`): a reader who has allowed AI is not told that replies need it
        title = if (notice is SpiralNotice.AiConsentNeeded && state?.readerAi == SpiralNoticeState.ReaderAi.Allowed) {
            stringResource(SpiralStrings.notice_ai_consent_needed_allowed_title)
        } else {
            words.title(notice, isFromMe = isFromMe, relayedSenderName = relayedName)
        },
        time = event.sentTime,
        isCritical = notice == SpiralNotice.ReplyFailed,
        onClick = when {
            opensAiSettings -> {
                {
                    if (!isOpeningSettings) {
                        isOpeningSettings = true
                        state.eventSink(SpiralNoticeEvent.OpenAiSettings)
                    }
                }
            }
            else -> profile?.let { { onOpenProfile(it) } }
        },
        onClickLabel = when {
            opensAiSettings -> stringResource(SpiralStrings.notice_ai_consent_needed_action)
            else -> profile?.let { stringResource(SpiralStrings.notice_referral_joined_hint) }
        },
    ) {
        NoticeBody(notice, event, state, zone)
    }
}

/** Who a relayed note is from; null when the id isn't a valid one, as a crafted notice may carry (only its first character was checked). */
internal fun SpiralNotice.relayedSender(): UserId? = (this as? SpiralNotice.RelayedToOwner)?.fromUserId?.toUserIdOrNull()

/** The profile a tap on the card opens: none for my own note, and none for an id that isn't a valid one. */
internal fun SpiralNotice.profileToOpen(ownUserId: UserId): UserId? = when (this) {
    is SpiralNotice.ReferralJoined -> joinedUserId.toUserIdOrNull()
    is SpiralNotice.IntroSuggestion -> candidateAgentId.toUserIdOrNull()
    is SpiralNotice.RelayedToOwner -> relayedSender()?.takeUnless { it == ownUserId }
    else -> null
}

private fun String.toUserIdOrNull(): UserId? = takeIf { MatrixPatterns.isUserId(it) }?.let(::UserId)

@Composable
private fun NoticeBody(notice: SpiralNotice, event: TimelineItem.Event, state: SpiralNoticeState?, zone: ZoneId) {
    when (notice) {
        is SpiralNotice.ReferralJoined -> Text(
            text = notice.joinedDisplayName ?: notice.joinedUserId,
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        is SpiralNotice.Welcome -> Unit
        is SpiralNotice.PhraseChanged -> SpiralCardParagraphs(
            listOfNotNull(
                notice.deviceName?.let { stringResource(SpiralStrings.notice_phrase_changed_on_device, it) },
                stringResource(SpiralStrings.notice_phrase_changed_body),
            ).joinToString(" ")
        )
        SpiralNotice.AppleLinked -> SpiralCardParagraphs(stringResource(SpiralStrings.notice_apple_linked_body))
        SpiralNotice.GoogleLinked -> SpiralCardParagraphs(stringResource(SpiralStrings.notice_google_linked_body))
        SpiralNotice.PhoneNumberMoved -> SpiralCardParagraphs(stringResource(SpiralStrings.notice_phone_number_moved_body))
        SpiralNotice.ReplyFailed -> SpiralCardParagraphs(stringResource(SpiralStrings.notice_reply_failed_body))
        SpiralNotice.ActionDoneReplyFailed -> SpiralCardParagraphs(stringResource(SpiralStrings.notice_action_done_reply_failed_body))
        SpiralNotice.ReplyWithheld -> SpiralCardParagraphs(stringResource(SpiralStrings.notice_reply_withheld_body))
        is SpiralNotice.AiBudgetReached -> {
            val at = notice.resetsAt.atZone(zone)
            val locale = LocalConfiguration.current.locales[0]
            SpiralCardParagraphs(
                stringResource(
                    SpiralStrings.notice_ai_budget_reached_body,
                    DateTimeFormatter.ofPattern("EEEE", locale).format(at),
                    MonthCase.ofLocalized(FormatStyle.MEDIUM, time = null, locale).format(at),
                    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(at),
                )
            )
        }
        is SpiralNotice.AiCategoryPaused -> SpiralCardParagraphs(stringResource(SpiralStrings.notice_ai_category_paused_body))
        is SpiralNotice.MessagePassedToOwner -> {
            notice.greeting?.let { SpiralCardParagraphs(it) }
            SpiralCardParagraphs(stringResource(SpiralStrings.notice_message_passed_body, notice.ownerDisplayName))
        }
        is SpiralNotice.IntroSuggestion -> {
            SpiralCardParagraphs(notice.summary)
            SpiralCardParagraphs(stringResource(SpiralStrings.notice_intro_suggestion_opener, notice.suggestedOpener))
        }
        is SpiralNotice.SummaryMovedToDm -> SpiralCardParagraphs(stringResource(SpiralStrings.notice_summary_moved_body))
        is SpiralNotice.RecordingMovedToDm -> SpiralCardParagraphs(stringResource(SpiralStrings.notice_recording_moved_body))
        is SpiralNotice.RelayedToOwner -> {
            SpiralCardParagraphs(notice.note)
            // The room's name, as the client knows it; never its id
            val room = state?.relayedRoomName
            Text(
                text = if (room != null) {
                    // Isolated: a name in another script direction doesn't reorder the words round it
                    stringResource(SpiralStrings.notice_relayed_to_owner_room, "\u2068$room\u2069")
                } else {
                    stringResource(SpiralStrings.notice_relayed_to_owner_room_unknown)
                },
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        is SpiralNotice.AiConsentNeeded -> {
            // The sender's current name wins
            val name = event.safeSenderName.takeIf { it.isNotBlank() } ?: notice.agentDisplayName
            // Before the room's answer: the place of the body the device expects, empty and silent, so nothing flashes or jumps
            val isUnknown = state?.readerAi == SpiralNoticeState.ReaderAi.Unknown
            val hidden = if (isUnknown) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier
            if (state?.readerAi == SpiralNoticeState.ReaderAi.Allowed || isUnknown && state.isPlaceholderAllowed) {
                Box(hidden) {
                    SpiralCardParagraphs(stringResource(SpiralStrings.notice_ai_consent_needed_allowed_body, name))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = hidden) {
                    SpiralCardParagraphs(stringResource(SpiralStrings.notice_ai_consent_needed_body, name))
                    Text(
                        text = stringResource(SpiralStrings.notice_ai_consent_needed_action),
                        style = ElementTheme.typography.fontBodySmMedium,
                        color = ElementTheme.colors.textLinkExternal,
                    )
                }
            }
        }
    }
}

/** The provider a linked-account card is about, said to TalkBack by its disc; a brand name, the same in every language. */
private fun SpiralNotice.providerName(): String? = when (this) {
    SpiralNotice.AppleLinked -> "Apple"
    SpiralNotice.GoogleLinked -> "Google"
    else -> null
}

/** W3 § 10.1's glyphs. Apple's and Google's own marks wait for their drawables; the disc names the provider to TalkBack meanwhile. */
@Composable
internal fun SpiralNotice.icon(): ImageVector = when (this) {
    is SpiralNotice.ReferralJoined -> CompoundIcons.UserAdd()
    is SpiralNotice.Welcome -> CompoundIcons.UserProfile()
    is SpiralNotice.PhraseChanged -> CompoundIcons.Key()
    SpiralNotice.AppleLinked,
    SpiralNotice.GoogleLinked -> CompoundIcons.Lock()
    SpiralNotice.PhoneNumberMoved -> CompoundIcons.Mobile()
    SpiralNotice.ReplyFailed -> CompoundIcons.Error()
    // Done, so not the failure's red: there is nothing to send again (iOS `checkCircle`)
    SpiralNotice.ActionDoneReplyFailed -> CompoundIcons.CheckCircle()
    SpiralNotice.ReplyWithheld -> CompoundIcons.Info()
    is SpiralNotice.AiBudgetReached -> CompoundIcons.Time()
    is SpiralNotice.AiCategoryPaused -> CompoundIcons.Pause()
    is SpiralNotice.MessagePassedToOwner -> CompoundIcons.Send()
    is SpiralNotice.IntroSuggestion -> CompoundIcons.UserProfile()
    is SpiralNotice.SummaryMovedToDm -> CompoundIcons.Info()
    is SpiralNotice.RecordingMovedToDm -> CompoundIcons.VoiceCall()
    is SpiralNotice.RelayedToOwner -> CompoundIcons.Forward()
    is SpiralNotice.AiConsentNeeded -> CompoundIcons.Lock()
}
