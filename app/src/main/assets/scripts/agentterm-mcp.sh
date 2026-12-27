#!/bin/sh
# MCP bootstrap helper. MCP servers remain user-selected and project-scoped.
set -eu
cmd="$1"; [ -n "$cmd" ] || cmd=help
case "$cmd" in
  init)
    mkdir -p .opencode /root/.config/opencode /root/.agents/skills
    if [ ! -f .opencode/README-MCP.md ]; then
      cat > .opencode/README-MCP.md <<'HELP'
AgentTerm MCP notes:
- OpenCode: add MCP servers to opencode.json under the mcp object.
- Codex: use codex mcp add NAME -- COMMAND ARG... or [mcp_servers.NAME] in ~/.codex/config.toml.
- Node servers can run with npx; Python servers can run with /opt/agentterm/mcp/bin/uvx.
- Store credentials in environment variables; never commit tokens.
- Review server code and permissions before enabling tools.
HELP
    fi
    echo "Created .opencode/README-MCP.md. Use agentterm-mcp list to inspect servers."
    ;;
  list)
    codex mcp list 2>/dev/null || true
    echo "OpenCode MCP servers are configured in opencode.json (project or user config)."
    ;;
  help|-h|--help) echo "Usage: agentterm-mcp init|list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
