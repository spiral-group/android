/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.element.android.features.spiralcatalog.impl.catalogue.SpiralCatalogMemory
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogLoad
import io.element.android.features.spiralcatalog.impl.data.SpiralCatalogStore
import io.element.android.features.spiralpost.api.SpiralAppPublishException
import io.element.android.features.spiralpost.api.SpiralAppPublisher
import io.element.android.features.spiralpost.api.SpiralPostCode
import io.element.android.features.spiralpost.api.SpiralPostRawSend
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.api.SpiralRefusalAnswer
import io.element.android.features.spiralpost.api.SpiralRefusalSends
import io.element.android.features.spiralpost.api.SpiralSeed
import io.element.android.features.spiralpost.api.SpiralSendNotNowException
import io.element.android.features.spiralpost.api.SpiralSendRefusalSheet
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SpiralSnackbarText
import io.element.android.libraries.designsystem.utils.snackbar.toSnackbarMessage
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.spiral.events.SpiralRawSendException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalog
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusal
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPackRefusedException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * The page of the template [itemId] for [room], named [roomName], of [people] (I7 § 1.4, § 2.3, § 2.4): the pager over its shelf, the post
 * tried live, the facts, and the actions with the person's agent. Packing, the size bound and the shape are the posts crate's; sending is
 * I5's; a thread with the agent is I6's.
 */
class SpiralCatalogPostPresenter(
    private val itemId: String,
    private val people: Int?,
    private val room: BaseRoom,
    private val roomName: String,
    private val store: SpiralCatalogStore,
    private val memory: SpiralCatalogMemory,
    private val files: SpiralCatalogTemplateFiles,
    private val artifacts: SpiralPostArtifacts,
    private val publisher: SpiralAppPublisher,
    private val agentsStore: AgentsStore,
    private val handOffs: SpiralCatalogHandOffs,
    /** The room's running Send, which outlives a recreated page (I7b). */
    private val sends: SpiralCatalogSends,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val refusalSends: SpiralRefusalSends,
    private val sheet: SpiralSendRefusalSheet,
    /** The template is on no shelf of the read catalogue, so it has no page: the catalogue opens instead (§ 2.2 step 4, iOS). */
    private val onNoPage: () -> Unit,
) : Presenter<SpiralCatalogPostState> {
    private val sendKey = SpiralCatalogSends.Key(room.sessionId, room.roomId)

    /**
     * The raw send of [running]'s content: the room's, through its resolve sheet, which says while it asks (on the page in front, a page
     * made again included): «Publishing…» gives way to it (I6 `SpiralPostHosts`, `&& prompt == null`).
     */
    private fun rawSend(running: SpiralCatalogSends.Running): SpiralPostRawSend =
        refusalSends.rawSend(room, AskingSheet(sheet) { sends.asking(sendKey, running, it) })

    @Composable
    override fun present(): SpiralCatalogPostState {
        val scope = rememberCoroutineScope()
        // The catalogue under the page has read it, unless a link opened the page first: then it is read here, once, for both
        LaunchedEffect(memory.attempt) {
            val attempt = memory.attempt
            if (memory.loadedAttempt == attempt) return@LaunchedEffect
            memory.load = store.load()
            memory.loadedAttempt = attempt
        }
        val catalog = (memory.load as? SpiralCatalogLoad.Loaded)?.catalog
        // The shelf is P4's answer once per open, so nothing moves under a reader
        val shelf = remember(catalog) { catalog?.let { shelfOf(it, itemId, people) } }
        // Read, but no shelf for the page: the template is on none, or the catalogue couldn't be read or needs a newer app. The catalogue
        // under the page opens, with its own error and Retry where there is one
        val load = memory.load
        LaunchedEffect(load, shelf) {
            if (load != null && shelf == null) {
                Timber.i("A catalogue page with no shelf (${load.javaClass.simpleName}): the catalogue opens")
                onNoPage()
            }
        }

        var page by rememberSaveable { mutableStateOf<Int?>(null) }
        val current = page ?: shelf?.opening ?: 0

        // What each page visited packed and opened as, by template: kept while the page lives, so a swipe back finds it ready
        val packings = remember { mutableStateMapOf<String, CatalogPacking>() }
        val currentItem = shelf?.items?.getOrNull(current)
        // Files that didn't arrive are never kept: the page tries again when it is back in front, or on Retry (iOS `loadArtifactIfMissing`)
        var filesAttempt by remember { mutableIntStateOf(0) }
        LaunchedEffect(currentItem?.id, filesAttempt) {
            val item = currentItem ?: return@LaunchedEffect
            val packing = packings[item.id]
            if (packing != null && packing != CatalogPacking.Missing) return@LaunchedEffect
            packings.remove(item.id)
            packings[item.id] = pack(item)
        }

        DisposableEffect(agentsStore) {
            val shown = agentsStore.show(AgentsResource.Spaces)
            onDispose { shown.close() }
        }
        val agents by remember(agentsStore) { agentsStore.read(AgentsResource.Spaces) }.collectAsState()
        val assistant = CatalogAssistant.of(agents)
        // What an event acts on is read when it comes: a page's button may hold the sink of a composition made while another page was in front
        val itemInFront by rememberUpdatedState(currentItem)
        val assistantNow by rememberUpdatedState(assistant)

        val isSending by remember(sends) { sends.isRunning(sendKey) }.collectAsState(sends.isRunningNow(sendKey))
        // A page made again while its Send runs (a font-size or language change) closes the catalogue when the post is in, as its first did
        LaunchedEffect(sends) { sends.takeOver(sendKey, handOffs::published) }
        val isAskingNow by remember(sends) { sends.isAsking(sendKey) }.collectAsState(sends.isAskingNow(sendKey))
        var isStarting by remember { mutableStateOf(false) }
        // The path with the agent waiting for the picker's choice, and the agents it offers
        var waitingPath by remember { mutableStateOf<CatalogAgentPath?>(null) }

        fun toast(resId: Int, vararg arguments: String) {
            snackbarDispatcher.post(SpiralSnackbarText.Text(resId, arguments.toList()).toSnackbarMessage())
        }

        fun startThread(agent: UserId, path: CatalogAgentPath) {
            if (isStarting) return
            isStarting = true
            scope.launch {
                try {
                    // The agent edits the source, never the compiled module (iOS `seed(of:)`)
                    val source = files.source(path.item) ?: return@launch toast(CommonStrings.error_unknown)
                    val seed = SpiralSeed(title = path.item.title, aspect = path.item.aspect, source = source, asks = path.item.ask)
                    handOffs.startThread(agent, SpiralThreadOpeners(seed = seed))
                } finally {
                    isStarting = false
                }
            }
        }

        fun withAgent(item: SpiralCatalogItem) {
            if (isStarting) return
            val available = assistantNow as? CatalogAssistant.Available ?: return
            val path = CatalogAgentPath(item)
            // A choice of one is not a choice; several are asked only now that a path was chosen (decision 129, RFC `chooseAgent`)
            available.agents.singleOrNull()?.let { startThread(it.userId, path) } ?: run { waitingPath = path }
        }

        fun send() {
            val item = itemInFront ?: return
            val ready = packings[item.id] as? CatalogPacking.Ready ?: return
            // One Send at a time in a room, whichever page started it, a page since made again included
            val running = sends.start(sendKey, handOffs::published) ?: return
            // The room's scope: leaving the page never cuts a send short
            room.roomCoroutineScope.launch {
                var published: Pair<String, EventId>? = null
                try {
                    published = publish(item, ready, rawSend(running))
                } finally {
                    // The catalogue goes first, so the room under it says where the post went
                    sends.finish(sendKey, running, published)
                }
                published?.let { (name, _) ->
                    snackbarDispatcher.post(
                        SpiralSnackbarText.Text(SpiralStrings.screen_room_interactive_draft_published_into, listOf(name)).toSnackbarMessage()
                    )
                }
            }.invokeOnCompletion {
                // A scope cancelled before the Send began never runs its `finally`: the room is free again all the same
                sends.finish(sendKey, running, null)
            }
        }

        fun handle(event: SpiralCatalogPostEvent) {
            when (event) {
                is SpiralCatalogPostEvent.ShowPage -> page = event.index
                // A Send from a page that isn't the settled one in front (a page mid-swipe, a stale button) sends nothing
                is SpiralCatalogPostEvent.Send -> if (event.itemId == itemInFront?.id) send()
                SpiralCatalogPostEvent.RetryFiles -> filesAttempt++
                SpiralCatalogPostEvent.Change, SpiralCatalogPostEvent.FillIn -> itemInFront?.let(::withAgent)
                SpiralCatalogPostEvent.CreateAgent -> handOffs.showAgents()
                SpiralCatalogPostEvent.RetryAgents -> agentsStore.refresh(AgentsResource.Spaces)
                is SpiralCatalogPostEvent.PickAgent -> waitingPath?.let { path ->
                    waitingPath = null
                    startThread(event.agent, path)
                }
                SpiralCatalogPostEvent.DismissPicker -> waitingPath = null
            }
        }

        val pages = shelf?.items.orEmpty().mapIndexed { index, item ->
            val packing = packings[item.id]
            CatalogPostPage(
                item = item,
                aspect = shelf?.aspects?.get(index) ?: 1.0,
                choice = choiceFor(item, assistant),
                send = packing?.send ?: CatalogSend.Waiting,
                live = (packing as? CatalogPacking.Ready)?.live?.takeIf { index == current },
            )
        }.toImmutableList()

        return SpiralCatalogPostState(
            sectionTitle = shelf?.title.orEmpty(),
            pages = pages,
            page = current,
            roomName = roomName,
            isSending = isSending && !isAskingNow,
            isStarting = isStarting,
            agentPicker = waitingPath?.let { (assistant as? CatalogAssistant.Available)?.agents },
            eventSink = ::handle,
        )
    }

    /** The template's files, packed and opened by the posts crate (I7 § 2.3): what Send publishes, and the post the page tries. */
    private suspend fun pack(item: SpiralCatalogItem): CatalogPacking {
        val template = when (val fetched = files.files(item)) {
            is SpiralCatalogTemplateFetch.Fetched -> fetched.template
            SpiralCatalogTemplateFetch.Unavailable -> return CatalogPacking.Missing
            SpiralCatalogTemplateFetch.TooLarge -> return CatalogPacking.TooLarge
            SpiralCatalogTemplateFetch.Unusable -> return CatalogPacking.Refused
        }
        return withContext(Dispatchers.Default) {
            val packed = runCatchingExceptions { artifacts.packTemplate(template.manifestJson, template.module, item.title).getOrThrow() }.getOrElse {
                if (it is CancellationException) throw it
                val refusal = (it as? SpiralPackRefusedException)?.refusal
                if (refusal == null) {
                    Timber.w("The SDK failed to pack a catalogue template: ${it.javaClass.simpleName}")
                } else {
                    Timber.i("A catalogue template doesn't pack: $refusal")
                }
                return@withContext if (refusal is SpiralPackRefusal.TooLarge) CatalogPacking.TooLarge else CatalogPacking.Refused
            }
            val opening = runCatchingExceptions { artifacts.open(packed.packed, packed.post.sha256) }.getOrElse {
                Timber.w("The SDK failed to open a catalogue template: ${it.javaClass.simpleName}")
                return@withContext CatalogPacking.Refused
            }
            when (opening) {
                is SpiralArtifactOpening.Opened -> CatalogPacking.Ready(
                    template = template,
                    live = SpiralPostRef(
                        // A row's key in the page's own timeline: no event, as a draft's preview has its draft's
                        eventId = EventId("\$catalog-${item.id}"),
                        sha256 = packed.post.sha256,
                        // Its people are those of the room it would be sent into (I6 § 2.5)
                        code = SpiralPostCode.Preview(opening.artifact) { Result.success(room.roomId) },
                        runtime = packed.post.runtime,
                        senderId = room.sessionId,
                        title = item.title,
                        isRehearsal = true,
                    ),
                )
                is SpiralArtifactOpening.TooLarge -> CatalogPacking.TooLarge
                is SpiralArtifactOpening.Refused -> {
                    Timber.i("A catalogue template doesn't open: ${opening.reason}")
                    CatalogPacking.Refused
                }
            }
        }
    }

    /**
     * Send (I7 § 2.4, iOS `publishInteractiveTemplate`): I5's chain; on success the room's name and the post, for the hand-back that closes
     * the catalogue ([SpiralCatalogSends.finish]), and the room says where it went; null when nothing went.
     */
    private suspend fun publish(item: SpiralCatalogItem, ready: CatalogPacking.Ready, send: SpiralPostRawSend): Pair<String, EventId>? {
        val template = ready.template
        return publisher.publishTemplate(template.manifestJson, template.module, item.title, room, send).fold(
            onSuccess = { postId -> roomName to postId },
            onFailure = { failure ->
                val resId = when {
                    failure is SpiralAppPublishException.TooLarge -> SpiralStrings.screen_room_interactive_post_too_large
                    failure is SpiralAppPublishException.ContentTooLarge -> SpiralStrings.screen_room_interactive_post_publish_too_large
                    // «Not now» on the sheet: nothing more is said
                    failure is SpiralAppPublishException.Send && failure.cause is SpiralSendNotNowException -> return null
                    else -> CommonStrings.error_unknown
                }
                Timber.w("A catalogue template wasn't published: ${failure.javaClass.simpleName}")
                snackbarDispatcher.post(SpiralSnackbarText.Text(resId).toSnackbarMessage())
                null
            },
        )
    }

    private fun choiceFor(item: SpiralCatalogItem, assistant: CatalogAssistant): CatalogChoice {
        val ask = item.ask ?: return CatalogChoice.Publish(canChange = assistant is CatalogAssistant.Available)
        return when (assistant) {
            is CatalogAssistant.Available -> CatalogChoice.FillIn(ask)
            CatalogAssistant.None -> CatalogChoice.CreateAgent
            CatalogAssistant.SettingUp -> CatalogChoice.AgentSettingUp
            is CatalogAssistant.Unknown -> CatalogChoice.AgentUnknown(isReading = assistant.isReading)
        }
    }

    /**
     * The shelf [itemId] lives in as a room of [people] sees it (iOS `homeSection`), opened on it, each page sized as the posts crate shapes
     * it; a template on no shelf (a link's) is a shelf of its own. None when the catalogue doesn't know it.
     */
    private fun shelfOf(catalog: SpiralCatalog, itemId: String, people: Int?): CatalogShelf? {
        // Only a template on a shelf has a page (§ 2.2 step 4; iOS opens the catalogue for any other): no shelf is made up for it
        val section = catalog.sections(people).firstOrNull { section -> section.items.any { it.id == itemId } } ?: return null
        val (title, items) = section.title to section.items
        val aspects = items.map { item -> runCatchingExceptions { artifacts.displayAspect(item.aspect) }.getOrElse { 1.0 } }
        return CatalogShelf(title, items.toImmutableList(), opening = items.indexOfFirst { it.id == itemId }.coerceAtLeast(0), aspects)
    }
}

private class CatalogShelf(val title: String, val items: ImmutableList<SpiralCatalogItem>, val opening: Int, val aspects: List<Double>)

/** A template's packing, as the posts crate answered it. */
private sealed interface CatalogPacking {
    val send: CatalogSend

    class Ready(val template: SpiralCatalogTemplate, val live: SpiralPostRef) : CatalogPacking {
        override val send = CatalogSend.Ready
    }

    data object TooLarge : CatalogPacking {
        override val send = CatalogSend.TooLarge
    }

    data object Refused : CatalogPacking {
        override val send = CatalogSend.Refused
    }

    /** The files didn't arrive: tried again, never kept as an answer. */
    data object Missing : CatalogPacking {
        override val send = CatalogSend.Missing
    }
}

/** «Change» or «Fill in» on [item], waiting for an agent. */
private data class CatalogAgentPath(val item: SpiralCatalogItem)

/** The room's resolve sheet, saying to [isAsking] while one of its questions is up. */
private class AskingSheet(private val sheet: SpiralSendRefusalSheet, private val isAsking: (Boolean) -> Unit) : SpiralSendRefusalSheet by sheet {
    override suspend fun ask(refusal: SpiralRawSendException, room: BaseRoom): SpiralRefusalAnswer {
        isAsking(true)
        return try {
            sheet.ask(refusal, room)
        } finally {
            isAsking(false)
        }
    }
}
