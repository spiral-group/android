/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.api

import android.os.Parcelable
import com.bumble.appyx.core.modality.BuildContext
import com.bumble.appyx.core.node.Node
import com.bumble.appyx.core.plugin.Plugin
import io.element.android.libraries.architecture.FeatureEntryPoint
import io.element.android.libraries.architecture.NodeInputs
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.permalink.PermalinkData
import kotlinx.parcelize.Parcelize

/** The pages of the Feed tab, pushed over Home (W12 § 6, Navigation [A]). Its root is the tab itself. */
interface FeedEntryPoint : FeatureEntryPoint {
    /** Whether this build has the page. A control that opens a page is offered only where this says yes. */
    fun canOpen(target: FeedTarget): Boolean

    /** Only for a [target] it [canOpen]. */
    fun createNode(
        parentNode: Node,
        buildContext: BuildContext,
        target: FeedTarget,
        callback: Callback,
    ): Node

    interface Callback : Plugin {
        /**
         * This page is done: the composer sent its post or was closed, a post was deleted, an author blocked. Only this page goes,
         * wherever it is in the stack: a late answer never closes a page pushed over it.
         */
        fun close()

        /** Another of the Feed's pages, over this one, so that Back returns here; nothing when it is the page on top already. */
        fun open(target: FeedTarget)

        /** A chat, over this page: an author's Message. */
        fun openRoom(roomId: RoomId)

        /**
         * A person, room or message link tapped in a post, a comment or a notice. The feed has no room, so it opens as a link from
         * outside does: a person's profile over Chats, a room in place of the room stack (W12 § 9, W2 § 5.1).
         */
        fun openLink(permalink: PermalinkData)
    }
}

/** Where the Feed's pages open. Only ids and what can't be read again, so that the back stack is restored after a process death. */
sealed interface FeedTarget : NodeInputs, Parcelable {
    /** A new post. */
    @Parcelize
    data object Composer : FeedTarget

    /**
     * One post on its own page; it reads the post when the store doesn't hold it. [commentId]: the comment an activity row is about,
     * scrolled to once it is read (W12 § 6.7).
     */
    @Parcelize
    data class Post(val postId: String, val commentId: String? = null) : FeedTarget

    /**
     * An author's posts. [author] is what the card showed of them: no operation reads a profile, so it is carried (W12 § 6.6), and a
     * page without it draws what the posts it reads say of their author.
     */
    @Parcelize
    data class Author(val userId: String, val author: FeedAuthorRef? = null) : FeedTarget

    /** The person's own posts, in every state: the avatar at the start of the bar (AD39). */
    @Parcelize
    data object OwnPosts : FeedTarget

    /** Who liked a post. */
    @Parcelize
    data class Likers(val postId: String) : FeedTarget

    /** The bell: likes, comments and replies on the person's posts, and the way to the notices (W12 § 6.7). */
    @Parcelize
    data object Activity : FeedTarget

    /** «From Spiral»: the moderation's notices and the receipts of the person's reports (W12 § 6.8). */
    @Parcelize
    data object Notices : FeedTarget

    /** A post shared into chats, as plain text (W12 § 6.10). */
    @Parcelize
    data class Share(val postId: String) : FeedTarget

    /** A post, a comment or a person reported (W12 § 6.9). */
    @Parcelize
    data class Report(val subject: FeedReportSubject) : FeedTarget
}

/** What a report is about. */
@Parcelize
sealed interface FeedReportSubject : Parcelable {
    @Parcelize
    data class Post(val postId: String) : FeedReportSubject

    @Parcelize
    data class Comment(val commentId: String) : FeedReportSubject

    /** A person: their name, bio or conduct. */
    @Parcelize
    data class Author(val userId: String) : FeedReportSubject
}

/** What a card showed of an author, for their page's header. */
@Parcelize
data class FeedAuthorRef(
    val name: String?,
    val avatarUrl: String?,
    val bio: String?,
    val isOfficial: Boolean,
    val isNameWithheld: Boolean,
) : Parcelable
