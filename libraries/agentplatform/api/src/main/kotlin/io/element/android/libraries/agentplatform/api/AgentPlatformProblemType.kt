/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

/**
 * The class of a platform error: the `type` of its RFC 7807 body.
 *
 * A type this build does not know is [Unknown], never a failure of its own (decision 96): handle it by the status.
 */
sealed interface AgentPlatformProblemType {
    /** As on the wire, e.g. `/errors/feed-duplicate`. */
    val uri: String

    data object ValidationFailed : AgentPlatformProblemType {
        override val uri = "/errors/validation-failed"
    }

    data object UnsupportedMediaType : AgentPlatformProblemType {
        override val uri = "/errors/unsupported-media-type"
    }

    data object InvalidRequestBody : AgentPlatformProblemType {
        override val uri = "/errors/invalid-request-body"
    }

    data object Unauthorized : AgentPlatformProblemType {
        override val uri = "/errors/unauthorized"
    }

    data object Forbidden : AgentPlatformProblemType {
        override val uri = "/errors/forbidden"
    }

    /** The platform's answer for what is not there, and for a path it does not serve. */
    data object NotFound : AgentPlatformProblemType {
        override val uri = "/errors/not-found"
    }

    /** The card is gone: final, unlike [NotFound]. */
    data object ApprovalNotFound : AgentPlatformProblemType {
        override val uri = "/errors/approval-not-found"
    }

    data object MethodNotAllowed : AgentPlatformProblemType {
        override val uri = "/errors/method-not-allowed"
    }

    data object Conflict : AgentPlatformProblemType {
        override val uri = "/errors/conflict"
    }

    /** The owner blocked the person: the card was closed and nothing was sent. */
    data object TargetBlocked : AgentPlatformProblemType {
        override val uri = "/errors/target-blocked"
    }

    data object PersonalAssistantNotDeletable : AgentPlatformProblemType {
        override val uri = "/errors/personal-assistant-not-deletable"
    }

    data object PersonalSpaceNotEditable : AgentPlatformProblemType {
        override val uri = "/errors/personal-space-not-editable"
    }

    /** Nothing was decided; the card stays pending until the resume. */
    data object AgentPaused : AgentPlatformProblemType {
        override val uri = "/errors/agent-paused"
    }

    data object CompanySpacesUnavailable : AgentPlatformProblemType {
        override val uri = "/errors/company-spaces-unavailable"
    }

    /** [ProblemDetails.existingSessionId][io.element.android.libraries.agentplatform.api.model.ProblemDetails.existingSessionId] is the one to join. */
    data object VoiceSessionActive : AgentPlatformProblemType {
        override val uri = "/errors/voice-session-active"
    }

    data object ToolCapReached : AgentPlatformProblemType {
        override val uri = "/errors/tool-cap-reached"
    }

    data object ToolDuplicate : AgentPlatformProblemType {
        override val uri = "/errors/tool-duplicate"
    }

    data object ToolReplacedGone : AgentPlatformProblemType {
        override val uri = "/errors/tool-replaced-gone"
    }

    data object ToolDoesNotFireHere : AgentPlatformProblemType {
        override val uri = "/errors/tool-does-not-fire-here"
    }

    /** The tool's kind needs the caller's AI consent, which they haven't given: nothing was armed or changed. */
    data object AiConsentRequired : AgentPlatformProblemType {
        override val uri = "/errors/ai-consent-required"
    }

    data object TranslationIntentUnavailable : AgentPlatformProblemType {
        override val uri = "/errors/translation-intent-unavailable"
    }

    data object TranslationPaused : AgentPlatformProblemType {
        override val uri = "/errors/translation-paused"
    }

    data object RecordingCovered : AgentPlatformProblemType {
        override val uri = "/errors/recording-covered"
    }

    /** The call ended or is ending: final, and checked before anything else on a session control's write. */
    data object Gone : AgentPlatformProblemType {
        override val uri = "/errors/gone"
    }

    /**
     * A session control turned on while the session's agent is no longer in the call's room: final, nothing changed, and unlike
     * [Conflict] a re-read and retry never helps. Turning the control off, or back to `inherit`, still goes through.
     */
    data object AgentNotInRoom : AgentPlatformProblemType {
        override val uri = "/errors/agent-not-in-room"
    }

    data object UnprocessableEntity : AgentPlatformProblemType {
        override val uri = "/errors/unprocessable-entity"
    }

    data object AgentInviteRequired : AgentPlatformProblemType {
        override val uri = "/errors/agent-invite-required"
    }

    data object PayloadTooLarge : AgentPlatformProblemType {
        override val uri = "/errors/payload-too-large"
    }

    data object GatewayTimeout : AgentPlatformProblemType {
        override val uri = "/errors/gateway-timeout"
    }

    data object TooManyRequests : AgentPlatformProblemType {
        override val uri = "/errors/too-many-requests"
    }

    data object ServiceUnavailable : AgentPlatformProblemType {
        override val uri = "/errors/service-unavailable"
    }

    /** The post or the author is not there for the caller: final. */
    data object FeedNotFound : AgentPlatformProblemType {
        override val uri = "/errors/feed-not-found"
    }

    /** The feed is off. */
    data object FeedUnavailable : AgentPlatformProblemType {
        override val uri = "/errors/feed-unavailable"
    }

    /** Nothing was posted. */
    data object FeedReadOnly : AgentPlatformProblemType {
        override val uri = "/errors/feed-read-only"
    }

    /** Retry after `Retry-After`. */
    data object FeedTemporarilyUnavailable : AgentPlatformProblemType {
        override val uri = "/errors/feed-temporarily-unavailable"
    }

    data object IdempotencyKeyReused : AgentPlatformProblemType {
        override val uri = "/errors/idempotency-key-reused"
    }

    /** [ProblemDetails.rulesVersion][io.element.android.libraries.agentplatform.api.model.ProblemDetails.rulesVersion] is the version to accept. */
    data object FeedRulesNotAccepted : AgentPlatformProblemType {
        override val uri = "/errors/feed-rules-not-accepted"
    }

    data object FeedLinkRefused : AgentPlatformProblemType {
        override val uri = "/errors/feed-link-refused"
    }

    data object FeedDuplicate : AgentPlatformProblemType {
        override val uri = "/errors/feed-duplicate"
    }

    data object FeedSuspended : AgentPlatformProblemType {
        override val uri = "/errors/feed-suspended"
    }

    data object FeedShareBridgedRoom : AgentPlatformProblemType {
        override val uri = "/errors/feed-share-bridged-room"
    }

    data object DisplayNameReserved : AgentPlatformProblemType {
        override val uri = "/errors/display-name-reserved"
    }

    /** The homeserver refused to give the owner their DM back: nothing changed, a retry will not help. */
    data object HomeserverRefused : AgentPlatformProblemType {
        override val uri = "/errors/homeserver-refused"
    }

    data object PushAppendRequiresClientSecret : AgentPlatformProblemType {
        override val uri = "/errors/push-append-requires-client-secret"
    }

    data object PushAppendSecretTooShort : AgentPlatformProblemType {
        override val uri = "/errors/push-append-secret-too-short"
    }

    /** With `append`, `taker_client_secret` is missing or isn't the secret of the account that last took the push key. */
    data object PushAppendTakerMismatch : AgentPlatformProblemType {
        override val uri = "/errors/push-append-taker-mismatch"
    }

    data object PushClientSecretTaken : AgentPlatformProblemType {
        override val uri = "/errors/push-client-secret-taken"
    }

    data object PushKeyOwnersCapReached : AgentPlatformProblemType {
        override val uri = "/errors/push-key-owners-cap-reached"
    }

    /** A contact lookup by an account with no number of its own (or one deactivated): offer «Add your number». */
    data object PhoneNumberRequired : AgentPlatformProblemType {
        override val uri = "/errors/phone-number-required"
    }

    /** A service account or an agent: phone numbers are not for it, on every phone route. */
    data object PhoneNotForThisAccount : AgentPlatformProblemType {
        override val uri = "/errors/phone-not-for-this-account"
    }

    /** `POST /me/phone/complete`: another account started the link. Nothing was added to anyone, and the link is dead. */
    data object PhoneLinkOtherAccount : AgentPlatformProblemType {
        override val uri = "/errors/phone-link-other-account"
    }

    /** `POST /me/phone/complete`: no number waits behind this code: unknown, past its ten minutes, or refused before. */
    data object PhoneLinkExpired : AgentPlatformProblemType {
        override val uri = "/errors/phone-link-expired"
    }

    /** `PATCH /me/phone` with no number on the account. */
    data object PhoneNotFound : AgentPlatformProblemType {
        override val uri = "/errors/phone-not-found"
    }

    /** More than [ProblemDetails.maxBatch][io.element.android.libraries.agentplatform.api.model.ProblemDetails.maxBatch] hashes; nothing counted. */
    data object LookupBatchTooLarge : AgentPlatformProblemType {
        override val uri = "/errors/lookup-batch-too-large"
    }

    /**
     * The batch is more than what is left of the day, and nothing was counted: send
     * [ProblemDetails.remaining][io.element.android.libraries.agentplatform.api.model.ProblemDetails.remaining] hashes, the rest after
     * [ProblemDetails.resetsAt][io.element.android.libraries.agentplatform.api.model.ProblemDetails.resetsAt].
     */
    data object LookupQuotaReached : AgentPlatformProblemType {
        override val uri = "/errors/lookup-quota-reached"
    }

    /** Phone numbers are not configured on this server: hide the feature. */
    data object PhoneLinkUnavailable : AgentPlatformProblemType {
        override val uri = "/errors/phone-link-unavailable"
    }

    data object Internal : AgentPlatformProblemType {
        override val uri = "/errors/internal"
    }

    data class Unknown(override val uri: String) : AgentPlatformProblemType

    companion object {
        private val known: Map<String, AgentPlatformProblemType> by lazy {
            listOf(
                ValidationFailed,
                UnsupportedMediaType,
                InvalidRequestBody,
                Unauthorized,
                Forbidden,
                NotFound,
                ApprovalNotFound,
                MethodNotAllowed,
                Conflict,
                TargetBlocked,
                PersonalAssistantNotDeletable,
                PersonalSpaceNotEditable,
                AgentPaused,
                CompanySpacesUnavailable,
                VoiceSessionActive,
                ToolCapReached,
                ToolDuplicate,
                ToolReplacedGone,
                ToolDoesNotFireHere,
                AiConsentRequired,
                TranslationIntentUnavailable,
                TranslationPaused,
                RecordingCovered,
                Gone,
                AgentNotInRoom,
                UnprocessableEntity,
                AgentInviteRequired,
                PayloadTooLarge,
                GatewayTimeout,
                TooManyRequests,
                ServiceUnavailable,
                FeedNotFound,
                FeedUnavailable,
                FeedReadOnly,
                FeedTemporarilyUnavailable,
                IdempotencyKeyReused,
                FeedRulesNotAccepted,
                FeedLinkRefused,
                FeedDuplicate,
                FeedSuspended,
                FeedShareBridgedRoom,
                DisplayNameReserved,
                HomeserverRefused,
                PushAppendRequiresClientSecret,
                PushAppendSecretTooShort,
                PushAppendTakerMismatch,
                PushClientSecretTaken,
                PushKeyOwnersCapReached,
                PhoneNumberRequired,
                PhoneNotForThisAccount,
                PhoneLinkOtherAccount,
                PhoneLinkExpired,
                PhoneNotFound,
                LookupBatchTooLarge,
                LookupQuotaReached,
                PhoneLinkUnavailable,
                Internal,
            ).associateBy { it.uri }
        }

        fun from(uri: String): AgentPlatformProblemType = known[uri] ?: Unknown(uri)
    }
}
