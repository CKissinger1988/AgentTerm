package dev.clydevibe.ui

import android.app.Activity
import dev.clydevibe.voice.WorkbenchWakeNavigation
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.Executors

class ApiWorkbenchActivity : Activity() {
    private val workbenchWake = WorkbenchWakeNavigation(this) { "/" + projectRoot.relativeTo(java.io.File(filesDir, "rootfs").canonicalFile).path }
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var projectRoot: File
    private lateinit var method: Spinner
    private lateinit var name: EditText
    private lateinit var url: EditText
    private lateinit var headers: EditText
    private lateinit var environment: EditText
    private lateinit var environmentStore: ApiEnvironmentStore
    private lateinit var body: EditText
    private lateinit var output: TextView
    private var sendButton: TextView? = null
    private val methods = listOf("GET", "POST", "PUT", "DELETE")

    override fun onResume() { super.onResume(); workbenchWake.resume() }

    override fun onPause() { workbenchWake.pause(); super.onPause() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val linuxPath = intent.getStringExtra(EXTRA_PROJECT).orEmpty().ifBlank { "/root" }
        val rootfs = File(filesDir, "rootfs")
        val relative = linuxPath.trimStart('/').ifBlank { "root" }
        projectRoot = File(rootfs, relative).canonicalFile
        val canonicalRoot = rootfs.canonicalFile
        if (!projectRoot.path.startsWith(canonicalRoot.path + File.separator) && projectRoot != canonicalRoot) {
            projectRoot = File(canonicalRoot, "root")
        }
        if (!projectRoot.exists()) projectRoot.mkdirs()
        environmentStore = ApiEnvironmentStore(this)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff0b0f14.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label("API workbench", 18f, 0xff83cfff.toInt()), LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(action("Envs") { showSavedEnvironments() })
            addView(action("Save env") { saveEnvironmentProfile() })
            addView(action("Saved") { showSavedRequests() })
            addView(action("Save") { saveRequest() })
        }
        root.addView(header)
        val scroll = ScrollView(this)
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        name = field("Request name")
        url = field("https://api.example.com/v1/resource")
        method = Spinner(this).apply {
            adapter = ArrayAdapter(this@ApiWorkbenchActivity, android.R.layout.simple_spinner_dropdown_item, methods)
        }
        val methodRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Method", 12f, 0xff9aabba.toInt()), LinearLayout.LayoutParams(dp(76), dp(42)))
            addView(method, LinearLayout.LayoutParams(0, dp(42), 1f))
        }
        form.addView(methodRow)
        form.addView(name)
        form.addView(url)
        environment = field("SESSION environment (KEY=value; use {{KEY}})", multiline = true).apply { minLines = 2; maxLines = 5 }
        headers = field("Headers (one Name: value per line)", multiline = true).apply { minLines = 3; maxLines = 6 }
        body = field("Request body", multiline = true).apply { minLines = 4; maxLines = 10 }
        form.addView(sectionLabel("SESSION ENVIRONMENT · VALUES ARE NOT SAVED"))
        form.addView(environment)
        form.addView(sectionLabel("HEADERS"))
        form.addView(headers)
        form.addView(sectionLabel("BODY"))
        form.addView(body)
        val send = action("Send request") { sendRequest() }
        sendButton = send
        form.addView(send, LinearLayout.LayoutParams(-1, dp(42)))
        form.addView(sectionLabel("RESPONSE"))
        output = TextView(this).apply {
            text = "Choose an HTTP method, enter an HTTP(S) URL, then send a request. Responses are capped at 1 MB."
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xffd5e0eb.toInt())
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(0xff111923.toInt())
            setTextIsSelectable(true)
        }
        form.addView(output, LinearLayout.LayoutParams(-1, dp(280)))
        scroll.addView(form)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun sendRequest() {
        val requestName = name.text.toString().trim().ifBlank { "Untitled request" }
        val verb = method.selectedItem?.toString() ?: "GET"
        val target = url.text.toString().trim()
        val rawHeaders = headers.text.toString()
        val payload = body.text.toString()
        val variables = runCatching { ApiRequestSupport.parseEnvironment(environment.text.toString()) }.getOrElse {
            output.text = "Request not sent: ${it.message}"
            return
        }
        val expandedTarget = runCatching { ApiRequestSupport.expandTemplate(target, variables) }.getOrElse {
            output.text = "Request not sent: ${it.message}"
            return
        }
        val expandedHeaders = runCatching { ApiRequestSupport.expandTemplate(rawHeaders, variables) }.getOrElse {
            output.text = "Request not sent: ${it.message}"
            return
        }
        val expandedPayload = runCatching { ApiRequestSupport.expandTemplate(payload, variables) }.getOrElse {
            output.text = "Request not sent: ${it.message}"
            return
        }
        val parsedUrl = runCatching { ApiRequestSupport.validateUrl(expandedTarget) }.getOrElse {
            output.text = "Request not sent: ${it.message}"
            return
        }
        val parsedHeaders = runCatching { ApiRequestSupport.parseHeaders(expandedHeaders) }.getOrElse {
            output.text = "Request not sent: ${it.message}"
            return
        }
        sendButton?.isEnabled = false
        output.text = "Sending $verb $parsedUrl …"
        executor.execute {
            val startedAt = System.currentTimeMillis()
        val result = runCatching {
                val connection = (parsedUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = verb
                    connectTimeout = 15000
                    readTimeout = 20000
                    instanceFollowRedirects = false
                    useCaches = false
                }
                try {
                    parsedHeaders.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                    if (verb in setOf("POST", "PUT", "DELETE") && expandedPayload.isNotEmpty()) {
                        connection.doOutput = true
                        connection.setRequestProperty("Content-Type", connection.getRequestProperty("Content-Type") ?: "application/json")
                        connection.outputStream.use { it.write(expandedPayload.toByteArray(Charsets.UTF_8)) }
                    }
                    val code = connection.responseCode
                    val stream = if (code >= 400) connection.errorStream else connection.inputStream
                    val bytes = stream?.use { input ->
                        val buffer = ByteArray(8192)
                        val out = ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_RESPONSE_BYTES) throw IllegalStateException("Response exceeded 1 MB limit.")
                            out.write(buffer, 0, count)
                        }
                        out.toByteArray()
                    } ?: byteArrayOf()
                    buildString {
                        append("HTTP ").append(code).append(" ").append(connection.responseMessage ?: "").append('\n')
                        append("URL: ").append(parsedUrl).append('\n')
                        append("Duration: ").append(System.currentTimeMillis() - startedAt).append(" ms").append('\n')
                        connection.headerFields.filterKeys { it != null }.forEach { (key, values) ->
                            append(key).append(": ").append(values.joinToString(", ")).append('\n')
                        }
                        append('\n')
                        append(bytes.toString(Charsets.UTF_8))
                    }
                } finally {
                    connection.disconnect()
                }
            }.getOrElse { "Request failed: ${it.javaClass.simpleName}: ${it.message ?: "unknown error"}" }
            runOnUiThread {
                output.text = result
                sendButton?.isEnabled = true
            }
        }
    }

    private fun saveEnvironmentProfile() {
        val raw = environment.text.toString()
        runCatching { ApiRequestSupport.parseEnvironment(raw) }.onFailure {
            output.text = "Cannot save environment: ${it.message}"
            return
        }
        if (raw.isBlank()) {
            output.text = "Enter KEY=value pairs before saving an environment."
            return
        }
        val nameField = EditText(this).apply {
            hint = "e.g. Development, Staging, Production"
            setSingleLine(true)
            setTextColor(0xffdce6f2.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle("Save encrypted API environment")
            .setMessage("All environment values are encrypted with an Android Keystore key. They are not stored in the project request collection.")
            .setView(nameField)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                runCatching { environmentStore.save(nameField.text.toString().trim(), raw) }
                    .onSuccess { output.text = "Saved encrypted API environment '${nameField.text.toString().trim()}'. Values remain app-private and are not committed to the project." }
                    .onFailure { output.text = "Could not save environment: ${it.message}" }
            }
            .show()
    }

    private fun showSavedEnvironments() {
        val names = runCatching { environmentStore.names() }.getOrElse {
            output.text = "Could not list saved environments: ${it.message}"
            return
        }
        if (names.isEmpty()) {
            output.text = "No saved API environments. Save one with the Envs / Save env controls."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Encrypted API environments")
            .setItems(names.toTypedArray()) { _, index ->
                val selected = names[index]
                runCatching { environmentStore.load(selected) }.onSuccess { raw ->
                    if (raw == null) output.text = "Environment '$selected' no longer exists."
                    else {
                        environment.setText(raw)
                        output.text = "Loaded encrypted environment '$selected'. Values are available only in this app session and are not written into the request collection."
                    }
                }.onFailure {
                    output.text = "Could not decrypt '$selected': ${it.message}. The Android Keystore key may have been invalidated."
                }
            }
            .setNeutralButton("Delete…") { _, _ -> showDeleteEnvironmentDialog(names) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showDeleteEnvironmentDialog(names: List<String>) {
        if (names.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Delete saved environment")
            .setItems(names.toTypedArray()) { _, index ->
                val selected = names[index]
                AlertDialog.Builder(this)
                    .setTitle("Delete '$selected'?")
                    .setMessage("The encrypted environment values will be removed from app-private storage.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        environmentStore.delete(selected)
                        output.text = "Deleted encrypted environment '$selected'."
                    }
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun collectionFile(): File {
        val directory = File(projectRoot, ".clydevibe").apply { mkdirs() }
        val ignore = File(directory, ".gitignore")
        if (!ignore.exists()) ignore.writeText("*\n!.gitignore\n")
        else if (!ignore.readText().lineSequence().any { it.trim() == "*" }) {
            ignore.appendText("\n*\n!.gitignore\n")
        }
        return File(directory, "api-requests.json")
    }

    private fun saveRequest() {
        val requestName = name.text.toString().trim()
        val target = url.text.toString().trim()
        if (requestName.isBlank()) { output.text = "Enter a request name before saving."; return }
        runCatching {
            val variables = ApiRequestSupport.parseEnvironment(environment.text.toString())
            ApiRequestSupport.validateUrl(ApiRequestSupport.expandTemplate(target, variables))
            ApiRequestSupport.parseHeaders(ApiRequestSupport.expandTemplate(headers.text.toString(), variables))
            ApiRequestSupport.expandTemplate(body.text.toString(), variables)
        }.onFailure { output.text = "Cannot save request: ${it.message}"; return }
        runCatching {
            val file = collectionFile()
            val all = if (file.isFile) JSONArray(file.readText()) else JSONArray()
            val saved = JSONObject()
                .put("name", requestName.take(80))
                .put("method", method.selectedItem.toString())
                .put("url", target)
                .put("headers", ApiRequestSupport.removeSensitiveHeaders(headers.text.toString()))
                .put("body", body.text.toString().take(100000))
            var replaced = false
            for (i in 0 until all.length()) {
                if (all.optJSONObject(i)?.optString("name") == requestName) {
                    all.put(i, saved); replaced = true; break
                }
            }
            if (!replaced) all.put(saved)
            file.writeText(all.toString(2))
            output.text = "Saved '$requestName' in .clydevibe/api-requests.json. Authorization, cookie, and API-key headers are not saved; re-enter them before sending. Request bodies are saved locally in this project's ignored .clydevibe folder, so do not put secrets in the body."
        }.onFailure { output.text = "Could not save request: ${it.message}" }
    }

    private fun showSavedRequests() {
        val file = collectionFile()
        val all = runCatching { if (file.isFile) JSONArray(file.readText()) else JSONArray() }.getOrElse {
            output.text = "Could not read saved requests: ${it.message}"; return
        }
        if (all.length() == 0) { output.text = "No saved API requests in this project."; return }
        val items = (0 until all.length()).mapNotNull { all.optJSONObject(it) }
        AlertDialog.Builder(this)
            .setTitle("Saved API requests")
            .setItems(items.map { "${it.optString("method")}  ·  ${it.optString("name")}" }.toTypedArray()) { _, which ->
                items.getOrNull(which)?.let { saved ->
                    name.setText(saved.optString("name"))
                    method.setSelection(methods.indexOf(saved.optString("method")).coerceAtLeast(0))
                    url.setText(saved.optString("url"))
                    headers.setText(saved.optString("headers"))
                    body.setText(saved.optString("body"))
                    output.text = "Loaded saved request. Re-enter authorization, cookie, or API-key headers and set this session environment before sending; environment values are not saved."
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun field(hintText: String, multiline: Boolean = false) = EditText(this).apply {
        hint = hintText
        textSize = 12f
        setTextColor(0xffdce6f2.toInt())
        setHintTextColor(0xff71849a.toInt())
        setPadding(dp(9), dp(7), dp(9), dp(7))
        setBackgroundColor(0xff151e29.toInt())
        inputType = if (multiline) android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            else android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        isSingleLine = !multiline
        minHeight = dp(40)
    }

    private fun sectionLabel(value: String) = label(value, 10f, 0xff83a0b7.toInt()).apply {
        setPadding(dp(3), dp(10), 0, dp(3))
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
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
        const val EXTRA_PROJECT = "dev.clydevibe.API_PROJECT"
        private const val MAX_RESPONSE_BYTES = 1024 * 1024
    }
}
