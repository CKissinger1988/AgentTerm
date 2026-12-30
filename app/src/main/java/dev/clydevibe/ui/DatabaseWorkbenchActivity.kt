package dev.clydevibe.ui

import android.app.Activity
import dev.clydevibe.voice.WorkbenchWakeNavigation
import android.app.AlertDialog
import android.os.Bundle
import android.database.sqlite.SQLiteDatabase
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

class DatabaseWorkbenchActivity : Activity() {
    private val workbenchWake = WorkbenchWakeNavigation(this) { "/" + projectRoot.relativeTo(java.io.File(filesDir, "rootfs").canonicalFile).path }
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var projectRoot: File
    private lateinit var databasePath: EditText
    private lateinit var query: EditText
    private lateinit var output: TextView
    private lateinit var runButton: TextView
    private lateinit var writeEnabled: CheckBox
    private lateinit var writeButton: TextView

    override fun onResume() { super.onResume(); workbenchWake.resume() }

    override fun onPause() { workbenchWake.pause(); super.onPause() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val linuxPath = intent.getStringExtra(EXTRA_PROJECT).orEmpty().ifBlank { "/root" }
        val rootfs = File(filesDir, "rootfs").canonicalFile
        val relative = linuxPath.trimStart('/').ifBlank { "root" }
        projectRoot = File(rootfs, relative).canonicalFile
        if (!projectRoot.path.startsWith(rootfs.path + File.separator) && projectRoot != rootfs) {
            projectRoot = File(rootfs, "root")
        }
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff0b0f14.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }
        root.addView(TextView(this).apply {
            text = "SQLite database browser · read-only by default"
            textSize = 17f
            setTextColor(0xff83cfff.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(-1, dp(44)))
        databasePath = field("Database path relative to project, e.g. data/app.db")
        query = field("SELECT name, type, sql FROM sqlite_master WHERE type IN ('table','view') ORDER BY name;", true).apply {
            minLines = 4
            maxLines = 8
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        root.addView(databasePath)
        root.addView(query)
        runButton = action("Run read-only query") { runQuery() }
        root.addView(runButton, LinearLayout.LayoutParams(-1, dp(42)))
        writeEnabled = CheckBox(this).apply {
            text = "Enable explicit write transactions (off by default)"
            setTextColor(0xffffc27a.toInt())
            textSize = 12f
            setPadding(dp(4), dp(6), dp(4), dp(6))
            setOnCheckedChangeListener { _, checked ->
                writeButton.isEnabled = checked
            }
        }
        root.addView(writeEnabled)
        writeButton = action("Apply write transaction…") { confirmWriteTransaction() }.apply { isEnabled = false }
        root.addView(writeButton, LinearLayout.LayoutParams(-1, dp(42)))
        output = TextView(this).apply {
            text = "Select a project SQLite database and run a SELECT or EXPLAIN query. The database is read-only unless you explicitly enable and confirm a write transaction."
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xffd5e0eb.toInt())
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(0xff111923.toInt())
        }
        val scroll = ScrollView(this).apply { addView(output) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun runQuery() {
        val relative = databasePath.text.toString().trim()
        val sql = runCatching { DatabaseQuerySupport.validateReadOnlyQuery(query.text.toString()) }.getOrElse {
            output.text = "Query not run: ${it.message}"
            return
        }
        if (relative.isBlank() || File(relative).isAbsolute) {
            output.text = "Enter a relative database path inside the current project."
            return
        }
        val file = runCatching { File(projectRoot, relative).canonicalFile }.getOrElse {
            output.text = "Invalid database path: ${it.message}"
            return
        }
        if (!file.path.startsWith(projectRoot.path + File.separator) || !file.isFile || file.length() > MAX_DATABASE_BYTES ||
            file.extension.lowercase() !in setOf("db", "sqlite", "sqlite3")
        ) {
            output.text = "Database must be an existing .db, .sqlite, or .sqlite3 file inside this project and no larger than 64 MB."
            return
        }
        runButton.isEnabled = false
        writeButton.isEnabled = false
        output.text = "Opening database read-only…"
        executor.execute {
            val result = runCatching {
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
                    db.rawQuery(sql, null).use { cursor ->
                        val columns = (0 until cursor.columnCount).take(MAX_COLUMNS).map { cursor.getColumnName(it) }
                        val rows = mutableListOf<List<String>>()
                        while (cursor.moveToNext() && rows.size < MAX_ROWS) {
                            rows += columns.indices.map { index ->
                                if (cursor.isNull(index)) "NULL" else cursor.getString(index).orEmpty().take(MAX_CELL_CHARS)
                            }
                        }
                        buildString {
                            append("Database: ").append(file.relativeTo(projectRoot).path).append('\n')
                            append("Rows shown: ").append(rows.size)
                            if (rows.size == MAX_ROWS) append(" (limit reached)")
                            append(" · Columns: ").append(columns.size).append('\n').append('\n')
                            append(columns.joinToString(" | ")).append('\n')
                            append(columns.joinToString(" | ") { "—".repeat(it.length.coerceIn(3, 24)) }).append('\n')
                            rows.forEach { row -> append(row.joinToString(" | ")).append('\n') }
                        }
                    }
                }
            }.getOrElse { "Database query failed: ${it.javaClass.simpleName}: ${it.message ?: "unknown error"}" }
            runOnUiThread {
                output.text = result
                runButton.isEnabled = true
                writeButton.isEnabled = writeEnabled.isChecked
            }
        }
    }

    private fun confirmWriteTransaction() {
        if (!writeEnabled.isChecked) {
            output.text = "Enable explicit write transactions before applying changes."
            return
        }
        val relative = databasePath.text.toString().trim()
        val sql = runCatching { DatabaseQuerySupport.validateWriteStatement(query.text.toString()) }.getOrElse {
            output.text = "Transaction not run: ${it.message}"
            return
        }
        if (relative.isBlank() || File(relative).isAbsolute) {
            output.text = "Enter a relative database path inside the current project."
            return
        }
        val file = runCatching { File(projectRoot, relative).canonicalFile }.getOrElse {
            output.text = "Invalid database path: ${it.message}"
            return
        }
        if (!file.path.startsWith(projectRoot.path + File.separator) || !file.isFile ||
            file.length() > MAX_DATABASE_BYTES || file.extension.lowercase() !in setOf("db", "sqlite", "sqlite3")
        ) {
            output.text = "Database must be an existing .db, .sqlite, or .sqlite3 file inside this project and no larger than 64 MB."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Commit SQLite write transaction?")
            .setMessage(
                "Database: ${file.relativeTo(projectRoot).path}\n\nThe statement runs inside one SQLite transaction. It commits only if the statement succeeds; otherwise it rolls back.\n\nSQL:\n${sql.take(1800)}" +
                    if (sql.length > 1800) "\n… (statement truncated in this confirmation)" else ""
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Execute & commit") { _, _ -> executeWriteTransaction(file, sql) }
            .show()
    }

    private fun executeWriteTransaction(file: File, sql: String) {
        runButton.isEnabled = false
        writeButton.isEnabled = false
        output.text = "Executing explicit SQLite transaction…"
        executor.execute {
            val result = runCatching {
                var affected = 0L
                SQLiteDatabase.openDatabase(
                    file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS
                ).use { db ->
                    db.setForeignKeyConstraintsEnabled(true)
                    db.beginTransaction()
                    try {
                        db.execSQL(sql)
                        db.rawQuery("SELECT changes()", null).use { cursor -> affected = if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
                "Transaction committed. SQLite changes(): $affected\n\nRun a read-only query to inspect the updated schema or rows."
            }.getOrElse { "Transaction rolled back: ${it.javaClass.simpleName}: ${it.message ?: "unknown error"}" }
            runOnUiThread {
                output.text = result
                runButton.isEnabled = true
                writeButton.isEnabled = writeEnabled.isChecked
            }
        }
    }

    private fun field(hintText: String, multiline: Boolean = false) = EditText(this).apply {
        hint = hintText
        textSize = 12f
        setTextColor(0xffdce6f2.toInt())
        setHintTextColor(0xff71849a.toInt())
        setPadding(dp(9), dp(7), dp(9), dp(7))
        setBackgroundColor(0xff151e29.toInt())
        inputType = android.text.InputType.TYPE_CLASS_TEXT or (if (multiline) android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        isSingleLine = !multiline
        minHeight = dp(40)
    }

    private fun action(value: String, callback: () -> Unit) = TextView(this).apply {
        text = value; textSize = 12f; gravity = Gravity.CENTER
        setTextColor(0xffdceeff.toInt()); setPadding(dp(12), dp(6), dp(12), dp(6))
        setBackgroundColor(0xff1b3448.toInt()); isClickable = true; isFocusable = true
        setOnClickListener { callback() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PROJECT = "dev.clydevibe.DATABASE_PROJECT"
        private const val MAX_ROWS = 100
        private const val MAX_COLUMNS = 20
        private const val MAX_CELL_CHARS = 256
        private const val MAX_DATABASE_BYTES = 64L * 1024L * 1024L
    }
}
