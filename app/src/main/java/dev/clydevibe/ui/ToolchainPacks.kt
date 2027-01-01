package dev.clydevibe.ui

/** Explicit catalog of Ubuntu toolchain packs. No arbitrary text is interpolated into commands. */
internal object ToolchainPacks {
    data class Pack(val id: String, val label: String, val description: String)
    val all = listOf(
        Pack("core", "Core CLI", "Git, GitHub CLI, editors, search, terminal utilities, lazygit"),
        Pack("web", "Web / Node", "Node.js, pnpm, TypeScript, Vite"),
        Pack("python", "Python", "Python 3, virtual environments, pip, uv"),
        Pack("native", "Native / C++", "Compilers, CMake, Ninja, Make, GDB"),
        Pack("go", "Go", "Go compiler and toolchain"),
        Pack("rust", "Rust", "Rust compiler and Cargo"),
        Pack("java", "Java / Gradle", "OpenJDK, Gradle, Maven"),
        Pack("database", "Databases", "SQLite and database client tools"),
        Pack("mcp", "MCP / agent tools", "Python, Node.js, MCP package, skills directories"),
        Pack("llama", "Local LLM (llama.cpp)", "Build llama.cpp locally; substantial storage, RAM and time required"),
        Pack("cloud", "Cloud tools", "rclone; configure providers separately"),
        Pack("remote", "Remote SSH", "OpenSSH client and rsync; host approval remains interactive"),
    )
    fun checkCommand(id: String): String? = all.firstOrNull { it.id == id }?.let { "check ${it.id}" }
    fun installCommand(id: String): String? = all.firstOrNull { it.id == id }?.let { "clydevibe-tools install ${it.id}" }
}
