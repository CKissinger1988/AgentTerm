package dev.agentterm.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.agentterm.env.AppEnv
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Native, offline-first project workspace. Files are edited directly in the selected
 * PRoot project directory; build/test actions are delegated to the existing Linux session.
 */
class ProjectIdeActivity : Activity() {
    private lateinit var env: AppEnv
    private lateinit var projectRoot: File
    private lateinit var explorer: LinearLayout
    private lateinit var tabStrip: LinearLayout
    private lateinit var editor: EditText
    private lateinit var lineNumbers: TextView
    private lateinit var status: TextView
    private val openFiles = linkedMapOf<String, String>()
    private var activeFile: File? = null
    private var savedText = ""
    private var wide = false
    private val density get() = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        env = AppEnv(this)
        val requested = intent.getStringExtra(EXTRA_PROJECT).orEmpty().ifBlank { "/root" }
        val relative = requested.trimStart('/').ifBlank { "root" }
        projectRoot = File(env.rootfs, relative).canonicalFile
        val linuxRoot = env.rootfs.canonicalFile
        if (!projectRoot.path.startsWith(linuxRoot.path + File.separator) && projectRoot != linuxRoot) {
            projectRoot = File(linuxRoot, "root")
        }
        if (!projectRoot.exists()) projectRoot.mkdirs()
        wide = resources.configuration.screenWidthDp >= 720 ||
            (resources.configuration.screenWidthDp >= 600 && resources.configuration.orientation == 2)
        buildWorkspace()
        refreshExplorer()
        val restoredPath = savedInstanceState?.getString(STATE_ACTIVE_FILE)
        if (restoredPath != null) {
            openFile(File(restoredPath))
            savedInstanceState.getString(STATE_BUFFER)?.let { buffer ->
                editor.setText(buffer)
                savedText = savedInstanceState.getString(STATE_SAVED_TEXT).orEmpty()
                updateStatus()
                refreshTabs()
            }
        } else {
            intent.getStringExtra(EXTRA_FILE)?.let { path -> openFile(File(path)) }
        }
    }

    private fun label(text: String, size: Float = 13f, color: Int = 0xffdce6f2.toInt()) =
        TextView(this).apply { this.text = text; textSize = size; setTextColor(color) }

    private fun button(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 12f
        setPadding(dp(8), 0, dp(8), 0)
        setOnClickListener { action() }
    }

    private fun buildWorkspace() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff0b1119.toInt())
        }
        // Keep app-level navigation pinned while the editor actions scroll independently.
        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(3), dp(6), dp(3))
            setBackgroundColor(0xff101a26.toInt())
        }
        navigation.addView(button("← Back") {
            // Reuse the Activity back handler so unsaved edits always get the same guard.
            onBackPressed()
        }.apply {
            contentDescription = "Back to terminal"
        })
        navigation.addView(label("CLYDEVIBE IDE", 14f, 0xff83cfff.toInt()).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        lateinit var ideMenuButton: Button
        ideMenuButton = button("⋮") { showIdeMenu(ideMenuButton) }.apply {
            contentDescription = "IDE navigation and menu"
            textSize = 20f
        }
        navigation.addView(ideMenuButton)
        root.addView(navigation, LinearLayout.LayoutParams(-1, dp(48)))

        val toolbar = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(0xff0e1722.toInt())
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        actions.addView(button("Files") { refreshExplorer() })
        actions.addView(button("Open") { showQuickOpen() })
        actions.addView(button("Find") { showFind() })
        actions.addView(button("Search") { showProjectSearch() })
        actions.addView(button("Save") { saveCurrent() })
        actions.addView(button("Build") { launchTask("build") })
        actions.addView(button("Test") { launchTask("test") })
        actions.addView(button("Terminal") { launchTask("shell") })
        toolbar.addView(actions)
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(42)))

        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        explorer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff101a26.toInt())
        }
        val explorerHeader = label("EXPLORER", 11f, 0xff83cfff.toInt()).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(12), dp(8), dp(8))
        }
        val explorerScroll = ScrollView(this)
        explorerScroll.addView(explorer)
        val explorerPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff101a26.toInt())
        }
        explorerPane.addView(explorerHeader)
        explorerPane.addView(explorerScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xff111c29.toInt())
        }
        val editorColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabStrip)
        }
        editorColumn.addView(tabsScroll, LinearLayout.LayoutParams(-1, dp(42)))
        lineNumbers = label("1", 13f, 0xff66788c.toInt()).apply {
            typeface = Typeface.MONOSPACE
            gravity = android.view.Gravity.TOP or android.view.Gravity.END
            setPadding(dp(5), dp(12), dp(9), dp(24))
            setBackgroundColor(0xff101a26.toInt())
        }
        editor = EditText(this).apply {
            setTextColor(0xffe5edf7.toInt())
            setHintTextColor(0xff718096.toInt())
            setHint("Open a source file from the project explorer…")
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setHorizontallyScrolling(true)
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            setPadding(dp(14), dp(12), dp(14), dp(24))
            setBackgroundColor(0xff0b1119.toInt())
            isSingleLine = false
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    updateStatus()
                    updateLineNumbers()
                    refreshTabs()
                }
                override fun afterTextChanged(s: android.text.Editable?) { applySyntaxHighlighting(s) }
            })
        }
        val codeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        codeRow.addView(lineNumbers, LinearLayout.LayoutParams(dp(46), -1))
        codeRow.addView(editor, LinearLayout.LayoutParams(0, -1, 1f))
        editor.setOnScrollChangeListener { _, _, scrollY, _, _ -> lineNumbers.scrollTo(0, scrollY) }
        editorColumn.addView(codeRow, LinearLayout.LayoutParams(-1, 0, 1f))
        status = label("Ready", 11f, 0xff91a4b8.toInt()).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setBackgroundColor(0xff142131.toInt())
        }
        editorColumn.addView(status)
        if (wide) {
            body.addView(explorerPane, LinearLayout.LayoutParams(dp(248), -1))
        }
        body.addView(editorColumn, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        if (!wide) {
            val bottom = HorizontalScrollView(this)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(button("Project files") { showFilePicker() })
            row.addView(button("Search files") { showProjectSearch() })
            bottom.addView(row)
            root.addView(bottom)
        }
        setContentView(root)
        if (!wide) refreshExplorer()
    }

    private fun showIdeMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add("Back to terminal")
        menu.menu.add("Project files")
        menu.menu.add("Quick open")
        menu.menu.add("Search project")
        menu.menu.add("Find in file")
        menu.menu.add("Save current file")
        menu.menu.add("Build project")
        menu.menu.add("Test project")
        menu.menu.add("Open terminal")
        menu.menu.add("Close IDE")
        menu.setOnMenuItemClickListener { item ->
            when (item.title.toString()) {
                "Back to terminal" -> onBackPressed()
                "Project files" -> showFilePicker()
                "Quick open" -> showQuickOpen()
                "Search project" -> showProjectSearch()
                "Find in file" -> showFind()
                "Save current file" -> saveCurrent()
                "Build project" -> launchTask("build")
                "Test project" -> launchTask("test")
                "Open terminal" -> launchTask("shell")
                "Close IDE" -> onBackPressed()
            }
            true
        }
        menu.show()
    }

    private fun refreshExplorer() {
        if (!::explorer.isInitialized) return
        // Keep the first child as the heading.
        while (explorer.childCount > 0) explorer.removeViewAt(0)
        explorer.addView(label("PROJECT  /  " + projectRoot.name, 11f, 0xff83cfff.toInt()).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(12), dp(8), dp(10))
        })
        addDirectory(projectRoot, 0, 4)
    }

    private fun addDirectory(dir: File, depth: Int, remaining: Int) {
        if (remaining < 0) return
        val children = dir.listFiles()?.filter { it.name != ".git" && it.name != "node_modules" &&
            it.name != "build" && it.name != ".gradle" }?.sortedWith(
            compareBy<File> { it.isFile }.thenBy { it.name.lowercase() }
        ) ?: return
        children.take(250).forEach { file ->
            if (file.isDirectory) {
                explorer.addView(label("▸  " + file.name, 12f).apply {
                    setPadding(dp(10 + depth * 12), dp(7), dp(5), dp(7))
                    setOnClickListener {
                        val nested = file.listFiles()?.filter { it.name != ".git" && it.name != "node_modules" }
                            ?.sortedWith(compareBy<File> { it.isFile }.thenBy { it.name.lowercase() }).orEmpty()
                        if (nested.isEmpty()) Toast.makeText(this@ProjectIdeActivity, "Empty folder", Toast.LENGTH_SHORT).show()
                        else showDirectory(file)
                    }
                })
            } else if (file.length() <= MAX_EDIT_BYTES && isTextFile(file)) {
                explorer.addView(label("  " + file.name, 12f, 0xffb8c8d9.toInt()).apply {
                    setPadding(dp(10 + depth * 12), dp(7), dp(5), dp(7))
                    setOnClickListener { openFile(file) }
                })
            }
        }
    }

    private fun showDirectory(dir: File) {
        val items = dir.listFiles()?.filter { it.name != ".git" && it.name != "node_modules" }
            ?.sortedWith(compareBy<File> { it.isFile }.thenBy { it.name.lowercase() }).orEmpty()
        val names = items.map { if (it.isDirectory) "▸  ${it.name}/" else it.name }.toTypedArray()
        AlertDialog.Builder(this).setTitle(dir.relativeTo(projectRoot).path.ifBlank { projectRoot.name })
            .setItems(names) { _, which ->
                val selected = items[which]
                if (selected.isDirectory) showDirectory(selected) else openFile(selected)
            }.setNegativeButton("Close", null).show()
    }

    private fun showFilePicker() = showDirectory(projectRoot)

    private fun showQuickOpen() {
        val files = collectFiles(projectRoot, 5).take(500)
        val input = EditText(this).apply { hint = "Type a file name"; setSingleLine() }
        val dialog = AlertDialog.Builder(this).setTitle("Quick Open")
            .setView(input).setNegativeButton("Close", null).create()
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s.toString().trim()
                if (query.length >= 2) {
                    val matches = files.filter { it.name.contains(query, true) }.take(8)
                    input.hint = matches.joinToString("  •  ") { it.relativeTo(projectRoot).path }
                }
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        dialog.setButton(AlertDialog.BUTTON_POSITIVE, "Open") { _, _ ->
            val query = input.text.toString().trim()
            val match = files.firstOrNull { it.name.equals(query, true) }
                ?: files.firstOrNull { it.relativeTo(projectRoot).path.contains(query, true) }
            if (match != null) openFile(match) else Toast.makeText(this, "No matching file", Toast.LENGTH_SHORT).show()
        }
        dialog.show()
    }

    private fun showProjectSearch() {
        val input = EditText(this).apply { hint = "Search source contents"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("Search in project").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Search") { _, _ ->
                val query = input.text.toString()
                if (query.isNotBlank()) {
                    val matches = collectFiles(projectRoot, 5).asSequence()
                        .filter { it.length() <= MAX_EDIT_BYTES && isTextFile(it) }
                        .mapNotNull { file -> runCatching {
                            val line = file.readLines().indexOfFirst { it.contains(query, true) }
                            if (line >= 0) "${file.relativeTo(projectRoot).path}: ${line + 1}" to file else null
                        }.getOrNull() }.take(30).toList()
                    val labels = matches.map { it.first }.toTypedArray()
                    AlertDialog.Builder(this).setTitle("Matches (${matches.size})")
                        .setItems(labels) { _, which -> openFile(matches[which].second) }
                        .setPositiveButton("Close", null).show()
                }
            }.show()
    }

    private fun showFind() {
        val input = EditText(this).apply { hint = "Find text"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("Find in current file").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Find") { _, _ ->
                val query = input.text.toString()
                if (query.isNotEmpty()) {
                    val start = editor.text.toString().indexOf(query, editor.selectionStart.coerceAtLeast(0), true)
                        .takeIf { it >= 0 } ?: editor.text.toString().indexOf(query, ignoreCase = true)
                    if (start >= 0) {
                        editor.requestFocus()
                        editor.setSelection(start, start + query.length)
                    } else Toast.makeText(this, "No match", Toast.LENGTH_SHORT).show()
                }
            }.show()
    }

    private fun openFile(file: File) {
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return
        if (!canonical.path.startsWith(projectRoot.path + File.separator) || !canonical.isFile) {
            Toast.makeText(this, "File is outside the project", Toast.LENGTH_SHORT).show()
            return
        }
        if (canonical.length() > MAX_EDIT_BYTES || !isTextFile(canonical)) {
            Toast.makeText(this, "This file is binary or too large to edit here", Toast.LENGTH_LONG).show()
            return
        }
        val text = openFiles[canonical.path] ?: runCatching {
            canonical.readText(StandardCharsets.UTF_8)
        }.getOrElse {
            Toast.makeText(this, "Could not read file: ${it.message}", Toast.LENGTH_LONG).show()
            return
        }
        activeFile = canonical
        savedText = text
        editor.setText(text)
        editor.setSelection(editor.text.length.coerceAtMost(text.length))
        refreshTabs()
        updateStatus()
    }

    private fun refreshTabs() {
        if (!::tabStrip.isInitialized) return
        tabStrip.removeAllViews()
        openFiles.keys.toList().forEach { path ->
            val file = File(path)
            val active = file == activeFile
            tabStrip.addView(label((if (active) "● " else "") + file.name +
                if (active && editor.text.toString() != savedText) "  •" else "", 12f,
                if (active) 0xff83cfff.toInt() else 0xffa9b8c9.toInt()).apply {
                setPadding(dp(12), dp(12), dp(12), dp(8))
                setOnClickListener { openFile(file) }
                setOnLongClickListener {
                    AlertDialog.Builder(this@ProjectIdeActivity).setItems(arrayOf("Close tab")) { _, _ ->
                        openFiles.remove(path)
                        if (activeFile?.path == path) {
                            activeFile = null
                            savedText = ""
                            editor.setText("")
                        }
                        refreshTabs()
                    }.show()
                    true
                }
            })
        }
        activeFile?.let { openFiles[it.path] = editor.text.toString() }
    }

    private fun saveCurrent(): Boolean {
        val file = activeFile ?: run {
            Toast.makeText(this, "Open a file first", Toast.LENGTH_SHORT).show()
            return false
        }
        return runCatching {
            file.writeText(editor.text.toString(), StandardCharsets.UTF_8)
            savedText = editor.text.toString()
            openFiles[file.path] = savedText
            updateStatus()
            refreshTabs()
            Toast.makeText(this, "Saved ${file.name}", Toast.LENGTH_SHORT).show()
            true
        }.getOrElse {
            Toast.makeText(this, "Save failed: ${it.message}", Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun applySyntaxHighlighting(editable: android.text.Editable?) {
        val text = editable ?: return
        val extension = activeFile?.extension?.lowercase().orEmpty()
        if (extension !in setOf("kt", "kts", "java", "js", "jsx", "ts", "tsx", "py", "rs", "go", "json", "xml", "html", "css", "sh")) return
        text.getSpans(0, text.length, android.text.style.ForegroundColorSpan::class.java).forEach { text.removeSpan(it) }
        fun paint(pattern: String, color: Int) {
            Regex(pattern).findAll(text).forEach { match ->
                text.setSpan(android.text.style.ForegroundColorSpan(color), match.range.first,
                    match.range.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        paint("""("(?:\\\\.|[^"\\\\])*"|'(?:\\\\.|[^'\\\\])*')""", 0xffb8d7a8.toInt())
        paint("\\b(?:fun|val|var|class|object|interface|enum|return|if|else|when|for|while|try|catch|throw|import|package|public|private|protected|static|final|new|const|let|async|await|def|from|as|true|false|null|None|self|extends|implements)\\b", 0xff82b6ff.toInt())
        paint("//[^\\n]*|#[^\\n]*", 0xff718096.toInt())
    }

    private fun updateLineNumbers() {
        if (!::lineNumbers.isInitialized || !::editor.isInitialized) return
        val count = editor.text.count { it == '\n' } + 1
        lineNumbers.text = (1..count).joinToString("\n")
    }

    private fun updateStatus() {
        if (!::status.isInitialized) return
        val text = editor.text.toString()
        val cursor = editor.selectionStart.coerceAtLeast(0).coerceAtMost(text.length)
        val line = text.substring(0, cursor).count { it == '\n' } + 1
        val column = cursor - (text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)) + 1) + 1
        status.text = "${activeFile?.relativeTo(projectRoot)?.path ?: "No file"}   Ln $line, Col $column" +
            if (text != savedText) "   • Modified" else "   • Saved"
    }

    private fun launchTask(task: String) {
        if (activeFile != null && editor.text.toString() != savedText) {
            AlertDialog.Builder(this).setTitle("Unsaved changes")
                .setMessage("Save before starting the task?")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Run without saving") { _, _ -> startTask(task) }
                .setPositiveButton("Save and run") { _, _ -> if (saveCurrent()) startTask(task) }.show()
        } else startTask(task)
    }

    private fun startTask(task: String) {
        val command = when (task) {
            "build" -> "if command -v agentterm-test >/dev/null 2>&1; then agentterm-test build; elif [ -x ./gradlew ]; then ./gradlew assembleDebug; elif [ -f package.json ]; then npm run build; elif [ -f Cargo.toml ]; then cargo build; elif [ -f go.mod ]; then go build ./...; elif [ -f CMakeLists.txt ]; then cmake -S . -B build && cmake --build build; else echo 'No supported build target detected'; fi"
            "test" -> "if command -v agentterm-test >/dev/null 2>&1; then agentterm-test test; elif [ -x ./gradlew ]; then ./gradlew test; elif [ -f package.json ]; then npm test; elif [ -f pyproject.toml ] || [ -d tests ]; then python -m pytest; elif [ -f Cargo.toml ]; then cargo test; elif [ -f go.mod ]; then go test ./...; else echo 'No supported test target detected'; fi"
            else -> "pwd"
        }
        val intent = Intent().setClassName(this, "dev.agentterm.MainActivity")
            .putExtra(EXTRA_PROJECT, "/${projectRoot.relativeTo(env.rootfs).path}")
        if (command != null) {
            val linuxPath = "/" + projectRoot.relativeTo(env.rootfs).path
            intent.putExtra(EXTRA_COMMAND, "cd '${linuxPath.replace("'", "'\\''")}' && $command")
        }
        startActivity(intent)
    }

    private fun collectFiles(root: File, depth: Int): List<File> {
        if (depth < 0) return emptyList()
        return root.listFiles()?.filter { it.name !in setOf(".git", "node_modules", "build", ".gradle") }
            ?.flatMap { if (it.isDirectory) collectFiles(it, depth - 1) else listOf(it) }.orEmpty()
    }

    private fun isTextFile(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext in setOf("kt","kts","java","xml","json","md","txt","gradle","properties","toml",
            "yaml","yml","py","js","jsx","ts","tsx","html","css","scss","sh","bash","c","h","cpp",
            "hpp","rs","go","sql","gitignore","env","lock") || file.name in setOf("Dockerfile","Makefile","README")
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_S -> { saveCurrent(); return true }
                KeyEvent.KEYCODE_P -> { showQuickOpen(); return true }
                KeyEvent.KEYCODE_F -> { showFind(); return true }
                KeyEvent.KEYCODE_W -> { finish(); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ACTIVE_FILE, activeFile?.path)
        outState.putString(STATE_BUFFER, if (::editor.isInitialized) editor.text.toString() else null)
        outState.putString(STATE_SAVED_TEXT, savedText)
    }

    override fun onBackPressed() {
        if (activeFile != null && editor.text.toString() != savedText) {
            AlertDialog.Builder(this).setTitle("Unsaved changes")
                .setMessage("Discard unsaved edits and leave the project?")
                .setNegativeButton("Stay", null).setPositiveButton("Discard") { _, _ -> finish() }.show()
        } else super.onBackPressed()
    }

    companion object {
        const val EXTRA_PROJECT = "dev.agentterm.ide.PROJECT"
        const val EXTRA_FILE = "dev.agentterm.ide.FILE"
        const val EXTRA_COMMAND = "dev.agentterm.ide.COMMAND"
        private const val MAX_EDIT_BYTES = 2L * 1024 * 1024
        private const val STATE_ACTIVE_FILE = "ide.active_file"
        private const val STATE_BUFFER = "ide.buffer"
        private const val STATE_SAVED_TEXT = "ide.saved_text"
    }
}
