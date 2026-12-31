package io.github.parthkinkar.openink.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.SearchHit
import io.github.parthkinkar.openink.help.Feature
import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.settings.LibrarySort
import io.github.parthkinkar.openink.settings.LibraryView
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NaturalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The six quick folder colours (⋯ menu, New folder); the first is the default. */
internal val FolderColors = listOf(
    Color(0xFF62A0FF), // blue (default)
    Color(0xFFDD6BF5), // purple
    Color(0xFFF2615D), // red
    Color(0xFFFF9A3D), // orange
    Color(0xFFF2C230), // yellow
    Color(0xFF45C27A), // green
)

/** A folder's colour: its first coloured tag, else its own colour, else the default blue. */
internal fun LibraryRepository.State.folderColor(folder: Folder): Color =
    folderColorArgb(folder)?.let { Color(it) } ?: FolderColors[0]

/** One card or row. [key] is also its key in the lazy grid. */
private sealed interface Entry {
    val key: String
    data class FolderEntry(val folder: Folder) : Entry {
        override val key get() = "f:" + folder.id
    }
    data class NotebookEntry(val notebook: NotebookMeta) : Entry {
        override val key get() = "n:" + notebook.id
    }
}

private fun sortFolders(list: List<Folder>, sort: LibrarySort, state: LibraryRepository.State): List<Folder> = when (sort) {
    LibrarySort.MODIFIED -> list.sortedByDescending { state.folderModifiedAt(it.id) }
    LibrarySort.CREATED -> list.sortedByDescending { it.createdAt }
    LibrarySort.NAME_ASC -> list.sortedWith(compareBy(NaturalOrder) { it.name })
    LibrarySort.NAME_DESC -> list.sortedWith(compareBy(NaturalOrder) { it.name }).reversed()
    LibrarySort.CUSTOM -> list.sortedWith(compareBy({ it.position }, { it.createdAt }))
}

private fun sortNotebooks(list: List<NotebookMeta>, sort: LibrarySort): List<NotebookMeta> = when (sort) {
    LibrarySort.MODIFIED -> list.sortedByDescending { it.modifiedAt }
    LibrarySort.CREATED -> list.sortedByDescending { it.createdAt }
    LibrarySort.NAME_ASC -> list.sortedWith(compareBy(NaturalOrder) { it.title })
    LibrarySort.NAME_DESC -> list.sortedWith(compareBy(NaturalOrder) { it.title }).reversed()
    LibrarySort.CUSTOM -> list.sortedWith(compareBy({ it.position }, { it.createdAt }))
}

private val SortLabels = mapOf(
    LibrarySort.MODIFIED to (Sym.Schedule to "Last modified"),
    LibrarySort.CREATED to (Sym.CalendarAddOn to "Date created"),
    LibrarySort.NAME_ASC to (Sym.SortByAlpha to "Name A–Z"),
    LibrarySort.NAME_DESC to (Sym.SortByAlpha to "Name Z–A"),
    LibrarySort.CUSTOM to (Sym.DragIndicator to "Custom (drag)"),
)

/** "p. 3 · “…the words around the first match…” +2 more". */
private fun matchSummary(hits: List<SearchHit>, query: String): String {
    val first = hits.first()
    val line = first.line.trim()
    val at = line.indexOf(query.trim(), ignoreCase = true)
    val from = (at - 24).coerceAtLeast(0)
    val to = (from + 70).coerceAtMost(line.length)
    val snippet = (if (from > 0) "…" else "") + line.substring(from, to) + (if (to < line.length) "…" else "")
    val where = first.page?.let { "p. ${it + 1} · " }.orEmpty()
    val more = if (hits.size > 1) "  +${hits.size - 1} more" else ""
    return "$where“$snippet”$more"
}

/** Scroll spots of the library's views ("view key" → first visible item, its offset), as one saveable string. */
private val ScrollSpotsSaver = Saver<MutableMap<String, IntArray>, String>(
    save = { m -> m.entries.joinToString("\n") { (k, v) -> "$k\t${v[0]}\t${v[1]}" } },
    restore = { s ->
        s.lines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size == 3) p[0] to intArrayOf(p[1].toIntOrNull() ?: 0, p[2].toIntOrNull() ?: 0) else null
        }.toMap(mutableMapOf())
    },
)

/** The last search inside notebooks, so a search the user comes back to shows its results at once. */
private object LastSearch {
    var query = ""
    var hits: Map<String, List<SearchHit>> = emptyMap()
}

@Composable
fun LibraryScreen(
    folderId: String?,
    onOpenFolder: (String?) -> Unit,
    onOpenNotebook: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onImportPdfs: (List<Uri>, folderId: String?) -> Unit,
    onImportFolder: (android.net.Uri, String?) -> Unit,
    onOpenSettingsAt: (SettingsCategory) -> Unit = { onOpenSettings() },
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val library = app.library
    val state by library.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    val c = Oi.colors
    var dialog by remember { mutableStateOf<DialogState?>(null) }

    // Where we are: a folder (when [folderId] points at one), else one of the sidebar's pages.
    val folder = state.folder(folderId)
    val currentId = folder?.id
    var pageName by rememberSaveable { mutableStateOf(LibraryPage.HOME.name) }
    val page = LibraryPage.valueOf(pageName)

    var query by rememberSaveable { mutableStateOf("") }
    var tagFilter by rememberSaveable { mutableStateOf(listOf<String>()) }
    val taskState by app.tasks.state.collectAsState()
    var tasksView by rememberSaveable { mutableStateOf(TaskViews.TODAY) }
    // Home's "See all", a task on Home, or a reminder: open the Tasks page.
    val askedTasks = TaskJump.openPage
    LaunchedEffect(askedTasks) {
        if (askedTasks != null) {
            tasksView = askedTasks
            pageName = LibraryPage.TASKS.name
            if (folderId != null) onOpenFolder(null)
            TaskJump.openPage = null
        }
    }
    // "Show in graph" in a notebook's Related panel: open the Graph page (which takes the notebook).
    val askedGraph = GraphMemory.focusNext
    LaunchedEffect(askedGraph) {
        if (askedGraph != null) {
            tagFilter = emptyList(); query = ""
            pageName = LibraryPage.GRAPH.name
            if (folderId != null) onOpenFolder(null)
        }
    }
    fun openTaskLink(link: io.github.parthkinkar.openink.model.TaskLink) {
        if (state.notebook(link.notebookId) == null) return
        TaskJump.pending = link
        onOpenNotebook(link.notebookId)
    }
    // "Show in library" on a tab: its folder (or All notebooks), scrolled to it.
    val askedNotebook = LibraryJump.show
    LaunchedEffect(askedNotebook) {
        val nb = askedNotebook?.let { state.notebook(it) } ?: return@LaunchedEffect
        tagFilter = emptyList(); query = ""
        if (nb.folderId == null) pageName = LibraryPage.NOTEBOOKS.name
        if (folderId != nb.folderId) onOpenFolder(nb.folderId)
    }
    // A found feature that is a page of the library.
    val askedPage = FeatureJump.libraryPage
    LaunchedEffect(askedPage) {
        if (askedPage != null) {
            tagFilter = emptyList(); query = ""
            pageName = askedPage
            if (folderId != null) onOpenFolder(null)
            FeatureJump.libraryPage = null
        }
    }
    var shownFeature by remember { mutableStateOf<Feature?>(null) }
    var allFeatures by rememberSaveable { mutableStateOf<String?>(null) }
    shownFeature?.let { f -> FeatureDialog(f, onDismiss = { shownFeature = null }) }
    allFeatures?.let { words -> FeaturesDialog(words) { allFeatures = null } }
    val scrollSpots = rememberSaveable(saver = ScrollSpotsSaver) { mutableMapOf<String, IntArray>() }
    val selectedTags = tagFilter.filter { state.tag(it) != null }.toSet()
    val q = query.trim()

    var pickedSort by remember { mutableStateOf<LibrarySort?>(null) }
    val sort = pickedSort ?: settings.librarySort
    fun chooseSort(s: LibrarySort) { pickedSort = s; app.settings.setLibrarySort(s) }
    val list = settings.libraryView == LibraryView.LIST

    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    fun endSelecting() { selecting = false; picked = emptySet() }
    LaunchedEffect(currentId, page, selectedTags) { endSelecting() }

    val focus = LocalFocusManager.current
    fun clearSearch() { query = ""; focus.clearFocus() }
    fun goPage(p: LibraryPage) {
        clearSearch(); tagFilter = emptyList(); pageName = p.name
        if (folderId != null) onOpenFolder(null)
    }
    fun openFolder(id: String?) { clearSearch(); tagFilter = emptyList(); onOpenFolder(id) }

    // Matches inside notebooks (handwriting, text boxes, PDF text), from the search index.
    val ai by app.ai.state.collectAsState()
    LaunchedEffect(Unit) { app.ai.requestIndex() }
    // Starts from the last result for the same words: coming back from a notebook, the results are
    // there at once, so the list keeps its scroll spot.
    val contentHits by produceState(LastSearch.hits.takeIf { LastSearch.query == q && q.isNotEmpty() } ?: emptyMap(), q, state.notebooks, ai.indexVersion) {
        if (q.isEmpty()) value = emptyMap() else {
            delay(200)
            value = app.ai.search(q, state.notebooks.filterNot { state.isLocked(it.id) }.map { it.id })
            LastSearch.query = q; LastSearch.hits = value
        }
    }

    // What the page shows. Search on Home looks through everything; elsewhere it filters the page.
    // With tags picked, the field filters the tagged items instead of searching.
    val searching = folder == null && page == LibraryPage.HOME && q.isNotEmpty() && selectedTags.isEmpty()
    val tagged = folder == null && selectedTags.isNotEmpty() && !searching
    fun nbMatches(n: NotebookMeta) = q.isEmpty() || n.title.contains(q, true) || n.id in contentHits
    fun folderMatches(f: Folder) = q.isEmpty() || f.name.contains(q, true)

    // Picks of items deleted meanwhile drop out.
    val pickedFolders = state.folders.filter { "f:" + it.id in picked }
    val pickedNotebooks = state.notebooks.filter { "n:" + it.id in picked }
    val pickedCount = pickedFolders.size + pickedNotebooks.size

    BackHandler(enabled = selecting) { endSelecting() }
    BackHandler(enabled = !selecting && (q.isNotEmpty() || selectedTags.isNotEmpty())) { clearSearch(); tagFilter = emptyList() }
    BackHandler(enabled = !selecting && q.isEmpty() && selectedTags.isEmpty() && currentId != null) { openFolder(folder?.parentId) }
    BackHandler(enabled = !selecting && q.isEmpty() && selectedTags.isEmpty() && currentId == null && page != LibraryPage.HOME) { pageName = LibraryPage.HOME.name }

    val pickPdfs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onImportPdfs(uris.distinct(), currentId)
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onImportFolder(uri, currentId)
    }

    val pickNotesFolder = rememberNotesFolderPicker()

    fun openNotebook(n: NotebookMeta) {
        contentHits[n.id]?.firstOrNull()?.takeIf { q.isNotEmpty() }?.let { SearchJump.pending = SearchJump.Target(q, it) }
        onOpenNotebook(n.id)
    }
    fun tap(e: Entry) {
        if (selecting) { picked = if (e.key in picked) picked - e.key else picked + e.key; return }
        when (e) {
            is Entry.FolderEntry -> openFolder(e.folder.id)
            is Entry.NotebookEntry -> openNotebook(e.notebook)
        }
    }
    fun pathLabel(parentId: String?): String = state.pathTo(parentId).joinToString(" › ") { it.name }.ifEmpty { "Not in a folder" }
    val lockContext = LocalContext.current
    fun needsUnlock(d: DialogState): Boolean = when (d) {
        is DialogState.RemoveLock -> true
        is DialogState.Export -> state.isLocked(d.notebook.id)
        is DialogState.ExportMany -> state.anyLocked(emptyList(), d.notebooks.map { it.id })
        is DialogState.Delete -> when (val t = d.target) {
            is Target.FolderItem -> state.anyLocked(listOf(t.id), emptyList())
            is Target.NotebookItem -> state.isLocked(t.id)
        }
        DialogState.DeleteMany -> state.anyLocked(pickedFolders.map { it.id }, pickedNotebooks.map { it.id })
        else -> false
    }
    /** Opens a dialog; exporting, deleting or unlocking something locked asks for the screen lock first. */
    val onAction: (DialogState) -> Unit = { d ->
        val go = { if (d is DialogState.RemoveLock) library.setLocked(d.notebook.id, false) else dialog = d }
        if (!needsUnlock(d)) go()
        else lockContext.activity()?.let { app.lock.unlock(it, if (d is DialogState.RemoveLock) d.notebook.title else "Locked notebooks", go) }
    }

    // Locked again (the user left Openink): a dialog about something locked doesn't stay open.
    val unlocked by app.lock.unlocked.collectAsState()
    LaunchedEffect(unlocked) { if (!unlocked && dialog?.let(::needsUnlock) == true) dialog = null }

    // ---- New menu -----------------------------------------------------------------------
    var newMenu by remember { mutableStateOf(false) }
    var focusCard by remember { mutableStateOf(false) }
    val newMenuContent: @Composable () -> Unit = {
        NewMenuItems(
            onNotebook = { newMenu = false; dialog = DialogState.NewNotebook(currentId, NotebookKind.PAGES) },
            onCanvas = { newMenu = false; dialog = DialogState.NewNotebook(currentId, NotebookKind.CANVAS) },
            onPdf = { newMenu = false; pickPdfs.launch(arrayOf("application/pdf")) },
            onPdfFolder = { newMenu = false; pickFolder.launch(null) },
            onFolder = { newMenu = false; dialog = DialogState.NewFolder(currentId) },
        )
    }

    StylusPreviewHost(Modifier.background(c.bg)) {
        val wide = maxWidth >= 1000.dp
        val sidebar = wide && !settings.sidebarCollapsed
        val navPage = if (folder != null) LibraryPage.FOLDERS else page
        val topFolderCount = state.folders.count { it.parentId == null }
        Row(Modifier.fillMaxSize()) {
            if (sidebar) {
              FocusScope { focus -> Box {
                LibrarySidebar(
                    page = if (tagged) null else navPage,
                    folderCount
                LibrarySidebar(
                    page = if (tagged) null else navPage,
                    folderCount = topFolderCount,
                    notebookCount = state.notebooks.size,
                    favouriteCount = state.notebooks.count { it.favorite },
                    taskCount = taskState.openCount,
                    tags = state.tags,
                    tagCounts = state.tagCounts,
                    selectedTags = selectedTags,
                    onPage = ::goPage,
                    onTag = { id ->
                        tagFilter = if (id in tagFilter) tagFilter - id else tagFilter + id
                        if (folderId != null) onOpenFolder(null)
                    },
                    onManageTags = { dialog = DialogState.ManageTags },
                    onCollapse = { app.settings.setSidebarCollapsed(true) },
                    onSettings = onOpenSettings,
                    newButton = {
                        Box {
                            OiButton("New", { newMenu = true }, sym = Sym.Add)
                            OiMenu(newMenu, { newMenu = false }) { newMenuContent() }
                        }
                    },
                )
              } }
            }
            Box(Modifier.weight(1f).fillMaxSize().statusBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
                Text(
                    text = folder?.name ?: page.label,
                    style = OiType.Section,
                    color = c.text,
                )
            }
        }
    }
}
