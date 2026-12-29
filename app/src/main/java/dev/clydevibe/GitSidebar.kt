package dev.clydevibe

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.ToggleButton

/** A compact Git panel. Git commands are executed by MainActivity inside the Ubuntu PRoot. */
class GitSidebar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0,
) : FrameLayout(context, attrs, defStyle) {

    private lateinit var toggleBtn: ToggleButton
    private lateinit var contentView: LinearLayout
    private lateinit var branchText: TextView
    private lateinit var statusText: TextView
    private lateinit var commitInput: EditText
    private lateinit var repoSpinner: Spinner

    var isCollapsed = true
        private set

    var onRefresh: (() -> Unit)? = null
    var onCommit: ((String) -> Unit)? = null
    var onPush: (() -> Unit)? = null
    var onPull: (() -> Unit)? = null
    var onListRepositories: (() -> Unit)? = null
    var onCloneRepository: ((String) -> Unit)? = null
    var onConnectGitHub: (() -> Unit)? = null

    private var collapsedWidthDp = COLLAPSED_PHONE
    private var embeddedInRail = false

    companion object {
        const val COLLAPSED_PHONE = 52
        const val COLLAPSED_DEX = 80
        const val FULL_WIDTH = 320
    }

    init {
        LayoutInflater.from(context).inflate(R.layout.git_sidebar, this, true)
        toggleBtn = findViewById(R.id.git_toggle)
        contentView = findViewById(R.id.git_content)
        branchText = findViewById(R.id.git_branch)
        statusText = findViewById(R.id.git_status)
        commitInput = findViewById(R.id.git_commit_input)
        repoSpinner = findViewById(R.id.git_repo_spinner)
        findViewById<Button>(R.id.git_repos_refresh).setOnClickListener { onListRepositories?.invoke() }
        findViewById<Button>(R.id.git_connect).setOnClickListener { onConnectGitHub?.invoke() }
        findViewById<Button>(R.id.git_clone).setOnClickListener {
            val selected = repoSpinner.selectedItem?.toString().orEmpty()
            if (selected.isNotBlank() && selected != "Select a repository") onCloneRepository?.invoke(selected)
        }

        toggleBtn.setOnCheckedChangeListener { _, expanded ->
            isCollapsed = !expanded
            updateLayout()
        }
        findViewById<Button>(R.id.git_commit).setOnClickListener {
            val message = getCommitText().trim()
            if (message.isNotEmpty()) onCommit?.invoke(message)
        }
        findViewById<Button>(R.id.git_push).setOnClickListener { onPush?.invoke() }
        findViewById<Button>(R.id.git_pull).setOnClickListener { onPull?.invoke() }
        findViewById<Button>(R.id.git_send).apply {
            text = "Refresh"
            setOnClickListener { refreshStatus() }
        }
        updateLayout()
    }

    /** DeX starts expanded; phone starts as a narrow Git tab. */
    fun configure(desktopLayout: Boolean, embeddedInRail: Boolean = false) {
        this.embeddedInRail = embeddedInRail
        collapsedWidthDp = if (desktopLayout) COLLAPSED_DEX else COLLAPSED_PHONE
        isCollapsed = !desktopLayout
        toggleBtn.isChecked = desktopLayout
        updateLayout()
    }

    fun updateLayout() {
        contentView.visibility = if (isCollapsed) GONE else VISIBLE
        val params = layoutParams
        if (params != null && !embeddedInRail) {
            val widthDp = if (isCollapsed) collapsedWidthDp else FULL_WIDTH
            params.width = (widthDp * resources.displayMetrics.density).toInt()
            layoutParams = params
        }
        requestLayout()
    }

    fun showRepositories(repositories: List<String>) {
        val values = listOf("Select a repository") + repositories.distinct().sorted()
        repoSpinner.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, values)
        showStatusMessage(if (repositories.isEmpty()) "No repositories returned. Connect GitHub and refresh." else "${repositories.size} GitHub repositories available")
    }

    fun updateStatus(branch: String, modified: Int, staged: Int) {
        branchText.text = branch
        statusText.text = "Modified: $modified  ·  Staged: $staged"
    }

    fun showStatusMessage(message: String) {
        statusText.text = message
    }

    fun setCommitText(text: String) {
        commitInput.setText(text)
    }

    fun getCommitText(): String = commitInput.text.toString()

    /** Delegates to the Linux runtime; never attempts to run host Android git. */
    fun refreshStatus() {
        onRefresh?.invoke()
    }
}
