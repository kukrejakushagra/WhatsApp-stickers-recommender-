package app.stickersearch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.stickersearch.ui.kds.glass
import androidx.compose.ui.graphics.asImageBitmap
import app.stickersearch.ui.kds.KdsIconButton
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.derivedStateOf
import app.stickersearch.ui.kds.KdsProgress
import app.stickersearch.ui.kds.KdsFastScroller
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stickersearch.R
import app.stickersearch.data.StickerRow
import app.stickersearch.ui.kds.ButtonSize
import app.stickersearch.ui.kds.ButtonVariant
import app.stickersearch.ui.kds.CalloutTone
import app.stickersearch.ui.kds.KdsAppBar
import app.stickersearch.ui.kds.KdsButton
import app.stickersearch.ui.kds.KdsCallout
import app.stickersearch.ui.kds.KdsEmptyState
import app.stickersearch.ui.kds.KdsFilterChip
import app.stickersearch.ui.kds.KdsIcon
import app.stickersearch.ui.kds.KdsMediaTile
import app.stickersearch.ui.kds.KdsSearchField
import app.stickersearch.ui.kds.SpinningLoader
import app.stickersearch.ui.kds.theme.Kds

private val EXAMPLES = listOf(
    "something sarcastic but not offensive", "I told you so", "disbelief", "kya bakwas hai",
    "funny reaction to a stupid mistake", "playful frustration", "not impressed", "excited",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchScreen(state: UiState, actions: AppActions, onOpen: (StickerRow) -> Unit, goToSettings: () -> Unit) {
    val s = state.search
    val assist = state.assist
    val ai = state.ai.counts
    val selecting = state.selecting
    // The keyboard gets out of the way as soon as you're done typing: Back, the search key,
    // scrolling, or tapping anything below hides it.
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val imeVisible = androidx.compose.foundation.layout.WindowInsets.isImeVisible
    val imeShown by androidx.compose.runtime.rememberUpdatedState(imeVisible)
    fun dismissKeyboard() { keyboard?.hide(); focus.clearFocus() }
    val hideOnScroll = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (imeShown && source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput && available.y != 0f) {
                    keyboard?.hide(); focus.clearFocus()
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    // Tapping a sticker with sound plays it, as in WhatsApp, and opens it.
    val tap: (StickerRow) -> Unit = if (selecting) { r -> actions.toggleSelected(r.id) } else { r ->
        dismissKeyboard(); if (r.hasSound) actions.playStickerSound(r); onOpen(r)
    }
    // Long-press anywhere sends straight to WhatsApp (not while picking stickers for a pack).
    val send: ((StickerRow) -> Unit)? = if (selecting) null else { r -> dismissKeyboard(); actions.sendViaWhatsApp(r) }
    val all = state.stickers
    // Search first: an empty search box is a home screen (what do you want to say?, recent searches,
    // recently used). The whole library, with its filters, is one tap away under "Browse all".
    var browseAll by rememberSaveable { mutableStateOf(false) }
    val blank = s.query.isBlank() && assist.attachments.isEmpty()
    val home = blank && !browseAll && all.isNotEmpty()
    val browsing = blank && !home
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    // The keyboard comes up once, the first time home shows, so you can just start typing.
    var autoFocused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(home) {
        if (home && !autoFocused) {
            autoFocused = true
            kotlinx.coroutines.delay(150)
            runCatching { searchFocus.requestFocus(); keyboard?.show() }
        }
    }
    val counts = remember(all) { LibraryFilter.entries.associateWith { f -> all.count { f.matches(it) } } }
    val library = remember(all, filter) { all.filter { filter.matches(it) } }
    var naming by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    // The stickers in the grid, top to bottom, for drag-to-select.
    val gridOrder = when {
        assist.attachments.isNotEmpty() -> if (assist.done) assist.suggestions + assist.found else emptyList()
        s.query.isNotBlank() -> s.results + if (s.searching) emptyList() else s.related.map { it.first }
        home -> emptyList()
        else -> library
    }.map { it.id }.distinct()
    val tiles = remember { TileBounds() }
    val byIdForDrag = remember(all) { all.associateBy { it.id } }
    val monthFmt = remember { java.text.SimpleDateFormat("MMM yyyy", java.util.Locale.getDefault()) }
    // Back to the top when switching between browsing and results, or changing the filter.
    LaunchedEffect(browsing, filter) { gridState.scrollToItem(0) }
    // Back first undoes what's on screen (selection, attached images, the search), and only then
    // leaves the app.
    androidx.activity.compose.BackHandler(enabled = imeVisible || selecting || assist.attachments.isNotEmpty() || s.query.isNotEmpty() || browseAll) {
        when {
            imeVisible -> dismissKeyboard()  // first Back: just put the keyboard away; the results stay
            selecting -> actions.stopSelecting()
            assist.attachments.isNotEmpty() -> actions.clearAssist()
            s.query.isNotEmpty() -> actions.onQueryChange("")
            else -> { browseAll = false; filter = LibraryFilter.ALL }
        }
    }
    val scrolled by remember { derivedStateOf { gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0 } }
    // Which tiles are really on screen (not just prepared ahead): only these animate.
    val onScreen by remember { derivedStateOf { gridState.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key } } }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val anim = TileAnim(
        enabled = state.animateGrid && !remember(state.animateGrid) { systemWantsStill(ctx) },
        onScreen = onScreen, scrolling = gridState.isScrollInProgress,
    )
    Column(Modifier.fillMaxSize()) {
    // ---- Pinned: the search box, and the library filters (or the results line) ----
    // Short screens (phones in landscape): a slimmer field, and the filters share its row.
    val compactTop = Adaptive.short(screenHeightDp())
    val filtersInline = compactTop && browsing && all.isNotEmpty()
    val filterChips: @Composable (Modifier) -> Unit = { m ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = m) {
            Row(
                Modifier.weight(1f).fadeEnd().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                LibraryFilter.entries
                    .filter { f -> f == LibraryFilter.ALL || f == filter || counts.getValue(f) > 0 }
                    .forEach { f -> KdsFilterChip(f.label, filter == f, { filter = if (filter == f) LibraryFilter.ALL else f }, counts.getValue(f)) }
            }
            if (!selecting) { Spacer(Modifier.width(8.dp)); SelectButton(actions) }
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = if (compactTop) 8.dp else 12.dp)) {
        if (home && !compactTop) {
            Spacer(Modifier.height(28.dp))
            Text("What do you want to say?", style = Kds.type.titleLg, color = Kds.colors.foreground,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (browseAll && blank) KdsIconButton(R.drawable.ic_kds_chev_l, "Back", { browseAll = false; filter = LibraryFilter.ALL })
            KdsSearchField(
                height = if (compactTop) 40.dp else if (home) 56.dp else 48.dp,
                focusRequester = searchFocus,
                value = s.query, onValueChange = actions.onQueryChange,
                onSearch = { if (assist.attachments.isNotEmpty()) actions.runAssist() else actions.submitSearch(); dismissKeyboard() },
                placeholder = if (assist.attachments.isEmpty()) (if (home) "lol, so done with work, happy bday…" else "Search %,d stickers".format(all.size)).takeIf { all.isNotEmpty() } ?: "Describe what you want to say"
                    else "Add what you want to say (optional)",
                modifier = Modifier.weight(if (filtersInline) 0.45f else 1f),
            )
            if (filtersInline) filterChips(Modifier.weight(0.55f))
            KdsIconButton(R.drawable.ic_kds_image, "Add screenshots or images", actions.attachImages)
        }
        if (browsing && all.isNotEmpty() && !filtersInline) {
            Spacer(Modifier.height(10.dp))
            filterChips(Modifier.fillMaxWidth())
        } else if (s.query.isNotBlank() && assist.attachments.isEmpty()) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.searching) SpinningLoader(14.dp, Kds.colors.mutedForeground)
                Text(modifier = Modifier.weight(1f), text =
                    when {
                        s.searching -> "Searching"
                        !s.searched -> ""
                        s.results.isEmpty() -> "No matches"
                        else -> "%,d matches · %d ms".format(s.results.size, s.millis)
                    },
                    style = Kds.type.caption.copy(fontFeatureSettings = "tnum"), color = Kds.colors.mutedForeground,
                )
                if (s.results.isNotEmpty() && !selecting) SelectButton(actions)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    if (scrolled) androidx.compose.material3.HorizontalDivider(thickness = 1.dp, color = Kds.colors.border)
    // Below the keyboard, nothing is lost: the grid's end padding grows to the keyboard's height.
    val imeBottom = androidx.compose.foundation.layout.WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val bottomRoom = maxOf(BottomClearance, imeBottom + 16.dp)
    Box(Modifier.fillMaxWidth().weight(1f)) {
    LazyVerticalGrid(
        // Three columns on phones, more on tablets and unfolded foldables.
        GridCells.Adaptive(minSize = 96.dp),
        Modifier.fillMaxSize().nestedScroll(hideOnScroll).dragSelect(
            gridState, tiles, gridOrder, state.selected,
            // A long press that stays put: sends (or, while selecting, ticks the sticker).
            onLongPress = { id -> byIdForDrag[id]?.let { r -> if (selecting) actions.toggleSelected(id) else send?.invoke(r) } },
            onSelect = { ids -> dismissKeyboard(); actions.setSelected(ids) },
        ),
        state = gridState,
        // Extra end padding while browsing keeps the fast-scroll handle off the last column.
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomRoom + if (selecting) 112.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // ---- Scrolls away: everything else above the stickers ----
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                state.sendMissed?.let { pack ->
                    KdsCallout(
                        "WhatsApp hasn't picked up the sticker you just sent. Refreshing the pack makes it show up.",
                        CalloutTone.WARNING, title = "Sticker not in WhatsApp yet?",
                    )
                    Row(Modifier.padding(top = 8.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KdsButton("Refresh in WhatsApp", { actions.refreshPackInWhatsApp(pack) }, size = ButtonSize.SM, icon = R.drawable.ic_kds_refresh)
                        KdsButton("Dismiss", actions.dismissSendMissed, variant = ButtonVariant.GHOST, size = ButtonSize.SM)
                    }
                }
                if (assist.attachments.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    AttachmentRow(assist.attachments, actions.removeAttachment)
                    Spacer(Modifier.height(10.dp))
                    KdsButton(
                        if (assist.running) assist.phase ?: "Working" else "Suggest stickers", actions.runAssist,
                        size = ButtonSize.LG, block = true, loading = assist.running, icon = R.drawable.ic_kds_spark,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                when {
                    state.stickers.isEmpty() && state.loaded -> {
                        KdsEmptyState(R.drawable.ic_kds_folder, "No stickers yet",
                            "Pick WhatsApp's Media folder in Settings and run a scan.", actionLabel = "Go to settings", onAction = goToSettings)
                    }
                    !state.models.searchReady -> {
                        val m = state.models
                        KdsCallout(
                            if (m.anyDownloadActive) "Downloading the search models (%,d of %,d MB). Until they're in, only stickers you've described are found."
                                .format(m.searchDone shr 20, m.searchTotal shr 20)
                            else "Download the search models (about 500 MB, free, no sign-in) to search by meaning and by look. Until then, only stickers you've described are found.",
                            CalloutTone.BRAND, title = if (m.anyDownloadActive) "Getting search ready" else "Search needs its models",
                        )
                        if (!m.anyDownloadActive) {
                            KdsButton("Go to downloads", { actions.openSettingsAt("models") }, size = ButtonSize.SM,
                                icon = R.drawable.ic_kds_download, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                        }
                    }
                }
                if (assist.attachments.isNotEmpty()) {
                    AssistHeader(assist, actions, selecting)
                } else if (home) {
                    if (s.recent.isNotEmpty()) {
                        // One line: scroll sideways for more.
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            KdsIcon(R.drawable.ic_kds_history, 14.dp)
                            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                s.recent.forEach { q -> KdsFilterChip(q, false, { dismissKeyboard(); actions.useRecent(q) }) }
                            }
                            KdsButton("Clear", actions.clearRecent, variant = ButtonVariant.GHOST, size = ButtonSize.SM)
                        }
                    } else if (all.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("TRY", style = Kds.type.overline, color = Kds.colors.mutedForeground)
                            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                EXAMPLES.forEach { q -> KdsFilterChip(q, false, { dismissKeyboard(); actions.useRecent(q) }) }
                            }
                        }
                    }
                    if (s.recentlyUsed.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text("RECENTLY USED", style = Kds.type.overline, color = Kds.colors.mutedForeground)
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            s.recentlyUsed.forEach { r ->
                                KdsMediaTile(onClick = { tap(r) }, modifier = Modifier.size(84.dp), label = tileLabel(r), onLongClick = send?.let { f -> { f(r) } },
                                    actionIcon = R.drawable.ic_kds_send, actionLabel = "Send in WhatsApp",
                                    onAction = if (r.isLottie() || r.primaryUri == null) null else send?.let { f -> { f(r) } },
                                    actionBusy = state.sendingId == r.id, selectable = selecting, picked = r.id in state.selected, sound = r.hasSound) {
                                    Thumb(r.thumbnailPath, Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                    if (state.index.running && state.index.total > 0) {
                        Spacer(Modifier.height(10.dp))
                        KdsProgress(state.index.done.toFloat() / state.index.total)
                        Text("Indexing %,d of %,d".format(state.index.done, state.index.total),
                            style = Kds.type.caption.copy(fontFeatureSettings = "tnum"), color = Kds.colors.mutedForeground,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    KdsButton("Browse all %,d stickers".format(all.size), { dismissKeyboard(); browseAll = true },
                        variant = ButtonVariant.GHOST, size = ButtonSize.SM, icon = R.drawable.ic_kds_grid,
                        modifier = Modifier.align(Alignment.CenterHorizontally))
                } else if (browsing) {
                    if (state.index.running && state.index.total > 0) {
                        KdsProgress(state.index.done.toFloat() / state.index.total)
                        Text("Indexing %,d of %,d".format(state.index.done, state.index.total),
                            style = Kds.type.caption.copy(fontFeatureSettings = "tnum"), color = Kds.colors.mutedForeground,
                            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
                    }
                } else if (s.searched && !s.searching && s.results.isEmpty()) {
                    KdsEmptyState(R.drawable.ic_kds_search, "Nothing matched",
                        "Try other words, or fewer of them. Describing a few stickers yourself also helps.")
                }
            }
        }
        if (assist.attachments.isNotEmpty() && assist.done) {
            if (assist.suggestions.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Suggested replies") }
                items(assist.suggestions, key = { "s${it.id}" }) { r -> ResultTile(r, emptyList(), tap, selecting, r.id in state.selected, send, state.sendingId == r.id, anim, "s${r.id}", tiles) }
            }
            if (assist.found.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("In your images") }
                items(assist.found, key = { "f${it.id}" }) { r -> ResultTile(r, emptyList(), tap, selecting, r.id in state.selected, send, state.sendingId == r.id, anim, "f${r.id}", tiles) }
            }
        } else if (s.query.isNotBlank()) {
            val best = s.results.firstOrNull()?.takeIf { !selecting && !s.searching }
            if (best != null) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "best") {
                    BestMatch(best, s.matched[best.id].orEmpty(), state, actions, tap, send, s.query, anim, tiles)
                }
                if (s.results.size > 1) item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("More like it") }
            }
            items(if (best != null) s.results.drop(1) else s.results, key = { it.id }) { r ->
                ResultTile(r, s.matched[r.id].orEmpty().ifEmpty { listOf(" ") }, tap, selecting, r.id in state.selected, send, state.sendingId == r.id, anim, r.id, tiles)
            }
            if (s.related.isNotEmpty() && !s.searching) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Related") }
                items(s.related, key = { "r${it.first.id}" }) { (r, why) -> ResultTile(r, listOf(why), tap, selecting, r.id in state.selected, send, state.sendingId == r.id, anim, "r${r.id}", tiles) }
            }
        } else if (browsing) {
            items(library, key = { "l${it.id}" }) { r -> ResultTile(r, emptyList(), tap, selecting, r.id in state.selected, send, state.sendingId == r.id, anim, "l${r.id}", tiles) }
        }
    }
    if (browsing && library.isNotEmpty()) {
        // Item 0 is the header; items 1.. are stickers, newest first, so the bubble shows their month.
        KdsFastScroller(
            gridState, itemCount = library.size + 1, modifier = Modifier.align(Alignment.TopEnd),
            topInset = 4.dp, bottomInset = bottomRoom,
            label = { i -> library.getOrNull(i - 1)?.newest?.takeIf { it > 0 }?.let { monthFmt.format(java.util.Date(it)) } },
        )
    }
    if (selecting) {
        SelectionBar(
            count = state.selected.size,
            onCancel = actions.stopSelecting,
            onCreate = { choosing = true },
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = bottomRoom - 8.dp),
        )
    }
    }
    }
    if (choosing) {
        val byId = remember(all) { all.associateBy { it.id } }
        ChoosePackSheet(state, state.selected.mapNotNull { byId[it] },
            onPick = { pack -> choosing = false; actions.addSelectionToPack(pack) },
            onNew = { choosing = false; naming = true }, onDismiss = { choosing = false })
    }
    if (naming) {
        val default = s.query.trim().ifBlank { assist.queries.firstOrNull() ?: filter.packName }.replaceFirstChar { it.uppercase() }
        NameDialog(
            title = "Create a sticker pack",
            description = "${state.selected.size} sticker${if (state.selected.size == 1) "" else "s"} selected. Static and animated stickers become separate packs, as WhatsApp requires; each needs at least ${app.stickersearch.share.StickerPacks.MIN}.",
            initial = default, confirmLabel = "Create and add",
            onConfirm = { name -> naming = false; actions.createPacks(name) }, onDismiss = { naming = false },
        )
    }
}

/**
 * The first result, large, with its two actions right there: send it now, or keep it in a pack.
 * The rest of the results follow as "More like it".
 */
@Composable
private fun BestMatch(
    r: StickerRow, why: List<String>, state: UiState, actions: AppActions, onTap: (StickerRow) -> Unit,
    onSend: ((StickerRow) -> Unit)?, query: String, anim: TileAnim, tiles: TileBounds,
) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    val sendable = !r.isLottie() && r.primaryUri != null
    Row(
        Modifier.padding(top = 4.dp).fillMaxWidth().glass(app.stickersearch.ui.kds.Glass.PANEL, shape).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        KdsMediaTile(onClick = { onTap(r) }, label = tileLabel(r), sound = r.hasSound,
            modifier = Modifier.size(132.dp).trackTile(tiles, "best", r.id)) {
            AnimatedTile(r, onScreen = "best" in anim.onScreen, scrolling = anim.scrolling, enabled = anim.enabled)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column {
                Text("BEST MATCH", style = Kds.type.overline, color = Kds.colors.mutedForeground)
                val line = why.filter { it.isNotBlank() }.take(3).joinToString(" · ")
                if (line.isNotBlank()) Text(line, style = Kds.type.bodyStrong, color = Kds.colors.foreground, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (onSend != null && sendable) {
                KdsButton("Send", { onSend(r) }, variant = ButtonVariant.BRAND, size = ButtonSize.MD, icon = R.drawable.ic_kds_send,
                    block = true, loading = state.sendingId == r.id)
            }
            if (sendable) {
                AddToPackButton(r, state, query.trim().replaceFirstChar { it.uppercase() }, actions, size = ButtonSize.MD,
                    modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text.uppercase(), style = Kds.type.overline, color = Kds.colors.mutedForeground,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
}

@Composable
private fun ResultTile(
    r: StickerRow, why: List<String>, onTap: (StickerRow) -> Unit, selecting: Boolean = false, picked: Boolean = false,
    onSend: ((StickerRow) -> Unit)? = null, sending: Boolean = false,
    anim: TileAnim = TileAnim.Off, key: Any? = null, tiles: TileBounds? = null,
) {
    Column {
        // Long press (send, or drag to select) is handled by the grid itself.
        KdsMediaTile(onClick = { onTap(r) }, label = tileLabel(r), selectable = selecting, picked = picked,
            modifier = Modifier.trackTile(tiles, key ?: r.id, r.id), sound = r.hasSound,
            // Lottie stickers can't go into WhatsApp packs, so they get no send button.
            actionIcon = R.drawable.ic_kds_send, actionLabel = "Send in WhatsApp",
            onAction = onSend?.takeIf { !r.isLottie() && r.primaryUri != null }?.let { f -> { f(r) } }, actionBusy = sending) {
            AnimatedTile(r, onScreen = key != null && key in anim.onScreen, scrolling = anim.scrolling, enabled = anim.enabled)
        }
        if (why.isNotEmpty()) {
            Text(why.take(2).joinToString(" · "), style = Kds.type.labelXs, color = Kds.colors.mutedForeground, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp, top = 2.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistHeader(assist: AssistState, actions: AppActions, selecting: Boolean) {
    if (!assist.done) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        assist.reading?.let { KdsCallout(it, CalloutTone.BRAND, title = "What's going on") }
        if (assist.queries.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                assist.queries.forEach { q -> KdsFilterChip(q, false, { actions.clearAssist(); actions.useRecent(q) }) }
            }
        }
        assist.note?.let { KdsCallout(it, CalloutTone.NEUTRAL) }
        if (assist.suggestions.isEmpty() && assist.found.isEmpty()) {
            KdsEmptyState(R.drawable.ic_kds_search, "Nothing fitting yet",
                "Add a few words about what you want to say. As more stickers get described (while charging, over several nights), suggestions get better.")
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("%d ms".format(assist.millis), style = Kds.type.caption.copy(fontFeatureSettings = "tnum"),
                    color = Kds.colors.mutedForeground, modifier = Modifier.weight(1f))
                if (!selecting) SelectButton(actions)
            }
        }
    }
}

/** Thumbnails of the attached images, each with a remove button. */
@Composable
private fun AttachmentRow(uris: List<android.net.Uri>, onRemove: (android.net.Uri) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        uris.forEach { u ->
            val bmp by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, u) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, u)) { d, info, _ ->
                            val sc = 192f / maxOf(info.size.width, info.size.height)
                            if (sc < 1f) d.setTargetSize((info.size.width * sc).toInt().coerceAtLeast(1), (info.size.height * sc).toInt().coerceAtLeast(1))
                        }.asImageBitmap()
                    }.getOrNull()
                }
            }
            Box(Modifier.size(72.dp)) {
                KdsMediaTile(onClick = {}, modifier = Modifier.fillMaxSize()) {
                    bmp?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize()) }
                        ?: KdsIcon(R.drawable.ic_kds_image, 20.dp)
                }
                Box(
                    Modifier.align(Alignment.TopEnd).padding(2.dp).size(24.dp)
                        .background(Kds.colors.mediaOverlay, androidx.compose.foundation.shape.CircleShape)
                        .clickable { onRemove(u) },
                    contentAlignment = Alignment.Center,
                ) { KdsIcon(R.drawable.ic_kds_x, 12.dp, androidx.compose.ui.graphics.Color.White) }
            }
        }
    }
}

/** The library filters shown under an empty search box. */
internal enum class LibraryFilter(val label: String, val packName: String) {
    ALL("All", "My stickers"),
    ANIMATED("Animated", "Animated"),
    DESCRIBED("Described", "Described"),
    NOT_DESCRIBED("Not described", "New stickers"),
    SOUND("Sound", "Sound stickers"),
    ATTENTION("Need a look", "My stickers");

    fun matches(s: StickerRow) = when (this) {
        ALL -> true
        ANIMATED -> s.isAnimated // Lottie stickers too: they're animated, just not sendable as WhatsApp stickers
        DESCRIBED -> s.status == app.stickersearch.data.StickerStatus.INDEXED
        NOT_DESCRIBED -> s.status == app.stickersearch.data.StickerStatus.PENDING
        ATTENTION -> s.needsAttention()
        SOUND -> s.hasSound
    }
}

/** What a grid tile needs to decide whether to animate. */
internal data class TileAnim(val enabled: Boolean, val onScreen: Set<Any>, val scrolling: Boolean) {
    companion object { val Off = TileAnim(false, emptySet(), false) }
}

/** Fades the last 24dp of a sideways-scrolling row, so chips that don't fit trail off instead of being cut. */
private fun Modifier.fadeEnd(): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val w = 24.dp.toPx()
        drawRect(
            androidx.compose.ui.graphics.Brush.horizontalGradient(
                listOf(androidx.compose.ui.graphics.Color.Black, androidx.compose.ui.graphics.Color.Transparent),
                startX = size.width - w, endX = size.width,
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }
