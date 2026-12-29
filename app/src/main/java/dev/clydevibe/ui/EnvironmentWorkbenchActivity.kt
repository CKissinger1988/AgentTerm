package dev.clydevibe.ui

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.clydevibe.env.AppEnv
import java.io.File

/** In-app view of the Ubuntu toolchain with explicit, user-triggered optional installs. */
class EnvironmentWorkbenchActivity : Activity() {
    private lateinit var runner: ProjectCommandRunner
    private lateinit var output: TextView
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val env = AppEnv(this)
        val linuxPath = intent.getStringExtra(EXTRA_PROJECT).orEmpty().ifBlank { "/root" }
        val root = env.rootfs.canonicalFile
        val requested = File(root, linuxPath.trimStart('/')).canonicalFile
        val project = if (requested == root || requested.path.startsWith(root.path + File.separator)) requested
            else File(root, "root")
        runner = ProjectCommandRunner(env, project)
        buildUi()
        runTool("doctor")
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(10))
            setBackgroundColor(0xff0b0f14.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Ubuntu environment & toolchains"
            textSize = 17f
            setTextColor(0xff83cfff.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(-1, dp(44)))
        status = TextView(this).apply {
            text = "Checking environment…"
            textSize = 12f
            setTextColor(0xffaebdca.toInt())
        }
        root.addView(status)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(action("Run doctor") { runTool("doctor") }, LinearLayout.LayoutParams(0, dp(38), 1f))
        actions.addView(action("List tools") { runTool("list") }, LinearLayout.LayoutParams(0, dp(38), 1f))
        actions.addView(action("Stop") { runner.stop(); status.text = "Stopping command…" }, LinearLayout.LayoutParams(0, dp(38), 1f))
        root.addView(actions)
        root.addView(TextView(this).apply {
            text = "Install optional toolchains"
            textSize = 13f
            setTextColor(0xff83cfff.toInt())
            setPadding(0, dp(12), 0, dp(4))
        })
        val profiles = listOf(
            "Core CLI" to "core", "Web / Node" to "web", "Python" to "python",
            "Native / C++" to "native", "Go" to "go", "Rust" to "rust",
            "Java / Gradle" to "java", "Databases" to "database",
            "MCP / agent tools" to "mcp", "Local LLM (llama.cpp)" to "llama",
            "Cloud tools" to "cloud",
        )
        profiles.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { (label, profile) ->
                row.addView(action("Install $label") { runTool("install $profile") },
                    LinearLayout.LayoutParams(0, dp(38), 1f))
            }
            if (pair.size == 1) row.addView(TextView(this), LinearLayout.LayoutParams(0, dp(38), 1f))
            root.addView(row)
        }
        output = TextView(this).apply {
            text = "Choose a toolchain to install. Package installation runs inside Ubuntu PRoot."
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xffd5e0eb.toInt())
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(0xff111923.toInt())
        }
        root.addView(ScrollView(this).apply { addView(output) },
            LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun runTool(arguments: String) {
        status.text = "Running clydevibe-tools $arguments…"
        output.text = ""
        runner.run("clydevibe-tools $arguments", object : ProjectCommandRunner.Listener {
            override fun onOutput(text: String) { output.append(text) }
            override fun onFinished(exitCode: Int?, error: String?) {
                status.text = error ?: "Finished with exit code ${exitCode ?: "unknown"}"
            }
        })
    }

    private fun action(label: String, callback: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 11f
        gravity = Gravity.CENTER
        setTextColor(0xffdceeff.toInt())
        setPadding(dp(5), dp(5), dp(5), dp(5))
        setBackgroundColor(0xff1b3448.toInt())
        isClickable = true
        isFocusable = true
        setOnClickListener { callback() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        runner.close()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PROJECT = "dev.clydevibe.ENVIRONMENT_PROJECT"
    }
}
