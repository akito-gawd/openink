package io.github.parthkinkar.openink

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.ui.LibraryScreen
import io.github.parthkinkar.openink.ui.LibrarySettingsScreen
import io.github.parthkinkar.openink.ui.OpeninkTheme
import io.github.parthkinkar.openink.ui.PdfImportRequest
import io.github.parthkinkar.openink.ui.PdfOpenFlow
import io.github.parthkinkar.openink.ui.SettingsPage
import io.github.parthkinkar.openink.ui.SettingsPanel
import io.github.parthkinkar.openink.ui.SplitEditor
import io.github.parthkinkar.openink.ui.isDarkUi
import kotlinx.coroutines.launch

/** Opens a notebook in its own separate Android task/window (side-by-side split screen). */
fun openNotebookInNewWindow(context: Context, notebookId: String) {
    val intent = Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        putExtra(MainActivity.EXTRA_OPEN_NOTEBOOK_ID, notebookId)
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
        )
    }
    context.startActivity(intent)
}

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_OPEN_NOTEBOOK_ID = "open_notebook_id"
    }

    /** PDFs another app shared with us or asked us to open, waiting to be imported. */
    private var incomingPdfs by mutableStateOf<List<Uri>>(emptyList())

    /** Notebook requested directly by a new-window / split-screen intent. */
    private var requestedNotebookId by mutableStateOf<String?>(null)

    private fun takeNotebookIntent(intent: Intent?) {
        val id = intent?.getStringExtra(EXTRA_OPEN_NOTEBOOK_ID)
        if (!id.isNullOrBlank()) {
            intent.removeExtra(EXTRA_OPEN_NOTEBOOK_ID)
            requestedNotebookId = id
        }
    }

    private fun takePdfs(intent: Intent?) {
        val uris = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            else -> emptyList()
        }
        if (uris.isNotEmpty()) incomingPdfs = uris.distinct()
    }

    /** A task reminder was tapped: show the Tasks page. */
    private var openTasks by mutableStateOf(false)

    private fun takeTaskIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(io.github.parthkinkar.openink.tasks.TaskReminders.EXTRA_OPEN_TASKS, false) == true) {
            intent.removeExtra(io.github.parthkinkar.openink.tasks.TaskReminders.EXTRA_OPEN_TASKS)
            openTasks = true
        }
    }

    // Drive sync (if switched on): fetch other devices' changes on return, send ours on leaving.
    override fun onStart() {
        super.onStart()
        (application as OpeninkApp).lock.session.returned()
        io.github.parthkinkar.openink.tasks.TaskFormat.use24h = android.text.format.DateFormat.is24HourFormat(this)
        (application as OpeninkApp).originals.setAway(false)
        (application as OpeninkApp).sync.requestSync(0)
        (application as OpeninkApp).todoist.onForeground()
        (application as OpeninkApp).focus.repost()
        (application as OpeninkApp).updates.autoCheckIfDue()
    }

    override fun onResume() {
        super.onResume()
        (application as OpeninkApp).lock.session.resumed()
    }

    /** Pickers (a picture, a PDF, where to save) come through here: locked notebooks wait for their answer. */
    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (requestCode >= 0) (application as OpeninkApp).lock.session.awaitResult() // -1: a plain startActivity
        @Suppress("DEPRECATION")
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onStop() {
        super.onStop() // the open notebook saves itself here
        (application as OpeninkApp).lock.session.left()
        (application as OpeninkApp).sync.requestSync(0)
        (application as OpeninkApp).notesFolder.request(0)
        (application as OpeninkApp).originals.setAway(true)
        (application as OpeninkApp).todoist.onBackground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeNotebookIntent(intent)
        takePdfs(intent)
        takeTaskIntent(intent)
    }

    /**
     * Full screen ("immersive" mode): the status bar and navigation bar are hidden. Swiping in from
     * the top or bottom edge shows them for a moment, then they hide again by themselves.
     */
    private fun enterFullScreen() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Some system UI (keyboard, share sheet, permission prompts) can bring the bars back.
        if (hasFocus) enterFullScreen()
        honorPencil.focusChanged(hasFocus)
    }

    override fun onDestroy() {
        honorPencil.focusChanged(false)
        super.onDestroy()
    }

    private val honorPencil = HonorPencil(this)

    private val samsungPen = SamsungPen()

    // Debug builds log the stylus's buttons here (see PenButtonLog); release builds skip it.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        PenButtonLog.motion(ev, "touch")
        return samsungPen.dispatch(ev) { super.dispatchTouchEvent(it) }
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        PenButtonLog.motion(ev, "hover")
        
