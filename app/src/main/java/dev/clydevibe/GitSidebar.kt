package dev.clydevibe

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.ToggleButton

class GitSidebar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(context, attrs, defStyle) {

    // UI components (lateinit - initialized in onFinishInflate)
    private lateinit var toggleBtn: ToggleButton
    private lateinit var branchText: TextView
    private lateinit var statusText: TextView
    private lateinit var commitInput: TextView

    // State (var - can be toggled)
    var isCollapsed = true

    // Width configuration - adjusted for Phone/DeX/external screens
    companion object {
        const val COLLAPSED_PHONE = 52
        const val COLLAPSED_DEX = 80
        const val FULL_WIDTH = 320
    }

    override fun onFinishInflate() {
        super.onFinishInflate()

        // Initialize UI components from inflated layout
        toggleBtn = findViewById(R.id.git_toggle)
        branchText = findViewById(R.id.git_branch)
        statusText = findViewById(R.id.git_status)
        commitInput = findViewById(R.id.git_commit_input)

        // Set up toggle button - starts collapsed (phone) or expanded (DeX)
        toggleBtn.isChecked = isCollapsed
        toggleBtn.setOnCheckedChangeListener { button, isChecked ->
            isCollapsed = isChecked
            updateLayout()
        }

        // Initial layout update
        updateLayout()
    }

    fun updateLayout() {
        val width = if (isCollapsed) COLLAPSED_PHONE else FULL_WIDTH
        val params = layoutParams
        if (params != null) {
            params.width = width
            layoutParams = params
        }
        requestLayout()
    }

    fun updateStatus(branch: String, modified: Int, staged: Int) {
        branchText.text = branch
        statusText.text = "Modified: $modified | Staged: $staged"
    }

    fun setCommitText(text: String) {
        commitInput.text = text
    }

    fun getCommitText(): String {
        return commitInput.text.toString()
    }

    fun refreshStatus() {
        // Try to detect git status from the current environment
        try {
            // Run git status --porcelain from the root directory
            val process = Runtime.getRuntime().exec(
                arrayOf("git", "status", "--porcelain"),
                null,
                java.io.File("/root")
            )
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor()

            if (output.isNotBlank()) {
                // Parse porcelain output line by line
                val lines = output.toString().split("\n").filter { it.isNotBlank() }
                var modifiedCount = 0
                var stagedCount = 0

                for (line in lines) {
                    // Porcelain format: " XY filename" where X=stage, Y=workdir
                    if (line.length >= 2) {
                        val stageChar = line.substring(0, 1)
                        val workChar = line.substring(1, 2)
                        when {
                            stageChar == "A" -> stagedCount++
                            stageChar == "D" -> stagedCount++
                            stageChar == "R" -> stagedCount++
                            stageChar == "M" -> {
                                if (workChar == " ") modifiedCount++
                            }
                            workChar == " " -> modifiedCount++
                        }
                    }
                }

                // Extract branch name from git branch output
                val branchProcess = Runtime.getRuntime().exec(
                    arrayOf("git", "branch", "--show-current"),
                    null,
                    java.io.File("/root")
                )
                val branchOutput = branchProcess.inputStream.bufferedReader().readText()
                branchProcess.waitFor()
                val branch = if (branchOutput.isNotEmpty()) branchOutput.trim() else "no branch"

                updateStatus(branch, modifiedCount, stagedCount)
            } else {
                // Clean working directory - get current branch
                val branchProcess = Runtime.getRuntime().exec(
                    arrayOf("git", "rev-parse", "--abbrev-ref", "HEAD"),
                    null,
                    java.io.File("/root")
                )
                val branchOutput = branchProcess.inputStream.bufferedReader().readText().trim()
                branchProcess.waitFor()
                val branch = if (branchOutput.isNotEmpty()) branchOutput else "no branch"
                updateStatus(branch, 0, 0)
            }
        } catch (e: Exception) {
            // Git not available or not in a git repo - show sensible defaults
            val hasGitDir = java.io.File("/root").listFiles()?.any { it.name == ".git" } == true
            val branch = if (hasGitDir) "repo" else "no branch"
            updateStatus(branch, 0, 0)
        }
    }
}
