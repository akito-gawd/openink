package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.storage.LibraryRepository

/** What a menu or dialog is acting on. */
internal sealed interface Target {
    val id: String
    val name: String
    data class FolderItem(val folder: Folder) : Target {
        override val id get() = folder.id
        override val name get() = folder.name
    }
    data class NotebookItem(val notebook: NotebookMeta) : Target {
        override val id get() = notebook.id
        override val name get() = notebook.title
    }
}

internal sealed interface DialogState {
    data class NewFolder(val parentId: String?) : DialogState
    data class NewNotebook(val folderId: String?, val kind: NotebookKind) : DialogState
    data class Rename(val target: Target) : DialogState
    data class Move(val target: Target) : DialogState
    data class Delete(val target: Target) : DialogState
    data class Export(val notebook: NotebookMeta) : DialogState
    data class Lock(val notebook: NotebookMeta) : DialogState
    data class RemoveLock(val notebook: NotebookMeta) : DialogState
    data class FolderColor(val folder: Folder) : DialogState
    data object MoveMany : DialogState
    data object DeleteMany : DialogState
    data class ExportMany(val notebooks: List<NotebookMeta>) : DialogState
    data class Tags(val target: Target) : DialogState
    data object TagsMany : DialogState
    data object ManageTags : DialogState
}

/** The New menu (sidebar New button, rail + button): notebook, canvas, PDF, folder. */
@Composable
internal fun NewMenuItems(onNotebook: () -> Unit, onCanvas: () -> Unit, onPdf: () -> Unit, onPdfFolder: () -> Unit, onFolder: () -> Unit) {
    Column(Modifier.width(284.dp).padding(vertical = 0.dp)) {
        OiMenuItem("Notebook", Sym.Description, onNotebook, description = "Pages, like a paper notebook", iconBox = Color(0x335C8DF6), iconTint = Color(0xFF86A8FF))
        OiMenuItem("Infinite canvas", Sym.AllOut, onCanvas, description = "Endless space in every direction", iconBox = Color(0x33B86EF0), iconTint = Color(0xFFC98AF5))
        OiMenuItem("Import PDF", Sym.PictureAsPdf, onPdf, description = "Write on slides, papers, books", iconBox = Color(0x33F0616D), iconTint = Color(0xFFFF8A92))
        OiMenuItem("Import folder", Sym.FolderOpen, onPdfFolder, description = "Its subfolders, a notebook per PDF", iconBox = Color(0x333DD68C), iconTint = Color(0xFF5FE3A3))
        OiMenuDivider()
        OiMenuItem("Folder", Sym.CreateNewFolder, onFolder, iconBox = Color(0x33F59E42), iconTint = Color(0xFFFFB46B))
    }
}

/** The ⋯ (folder) or ⋮ (notebook) button on a card, with its menu. */
@Composable
internal fun ItemMenuButton(state: LibraryRepository.State, library: LibraryRepository, target: Target, onAction: (DialogState) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val folder = target is Target.FolderItem
    Box {
        OiIconButton(
            if (folder) Sym.MoreHoriz else Sym.MoreVert, "More options for ${target.name}", { open = true },
            size = 32.dp, iconSize = 20.dp, background = Color.Transparent,
        )
        OiMenu(open, { open = false }) {
            fun act(d: DialogState) { open = false; onAction(d) }
            when (target) {
                is Target.FolderItem -> {
                    val colourTag = state.tagsOf(target.folder.tags).firstOrNull { it.colorArgb != null }
                    if (colourTag != null) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(Color(colourTag.colorArgb!!)))
                            Spacer(Modifier.width(10.dp))
                            Text("Colour from tag “${colourTag.name}”", style = OiType.Meta, color = Oi.colors.textMuted)
                        }
                    } else {
                        val current = state.folderColor(target.folder).toArgb()
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FolderColors.forEachIndexed { i, col ->
                                SwatchDot(col, col.toArgb() == current, 24.dp) {
                                    open = false
                                    library.setFolderColor(target.id, if (i == 0) null else col.toArgb())
                                }
                            }
                            WheelDot(24.dp) { act(DialogState.FolderColor(target.folder)) }
                        }
                    }
                    OiMenuDivider()
                }
                is Target.NotebookItem -> {
                    val fav = target.notebook.favorite
                    OiMenuItem(if (fav) "Remove from favourites" else "Add to favourites", Sym.Star, { open = false; library.setFavorite(target.id, !fav) }, iconTint = OiAccent.Star)
                    OiMenuItem("Open in new window", Sym.AllOut, {
                        open = false
                        io.github.parthkinkar.openink.openNotebookInNewWindow(context, target.id)
                    })
                }
            }
            OiMenuItem("Tags…", Sym.Sell, { act(DialogState.Tags(target)) })
            if (target is Target.NotebookItem) OiMenuDivider()
            OiMenuItem("Rename", Sym.Edit, { act(DialogState.Rename(target)) })
            OiMenuItem("Move to…", Sym.DriveFileMove, { act(DialogState.Move(target)) })
            if (target is Target.NotebookItem) {
                if (state.isLocked(target.id)) OiMenuItem("Remove lock", Sym.LockOpen, { act(DialogState.RemoveLock(target.notebook)) })
                else OiMenuItem("Lock…", Sym.Lock, { act(DialogState.Lock(target.notebook)) })
            }
            if (target is Target.NotebookItem) OiMenuItem("Export…", Sym.IosShare, { act(DialogState.Export(target.notebook)) })
            OiMenuDivider()
            OiMenuItem(if (folder) "Delete folder" else "Delete", Sym.Delete, { act(DialogState.Delete(target)) }, danger = true)
        }
    }
}

@Composable
internal fun SwatchDot(color: Color, selected: Boolean, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(color)
            .then(if (selected) Modifier.border(2.dp, Oi.colors.text, CircleShape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) SymIcon(Sym.Check, size = size * 0.66f, tint = if (color.luminanceLight()) Color(0xFF14151A) else Color.White)
    }
}

@Composable
internal fun WheelDot(size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(Brush.sweepGradient(listOf(Color(0xFFFF5E5E), Color(0xFFFFD84D), Color(0xFF4DFF88), Color(0xFF4DC3FF), Color(0xFFB44DFF), Color(0xFFFF5E5E))))
            .clickable(onClick = onClick),
    )
}

private fun Color.luminanceLight() = (0.299f * red + 0.587f * green + 0.114f * blue) > 0.6f

/** Folder pill ("University ▾") with a menu of every folder: where something new goes. */
@Composable
internal fun Folder
