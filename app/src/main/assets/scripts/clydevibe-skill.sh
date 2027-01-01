#!/bin/sh
# Create shared .agents skills and an OpenCode copy without overwriting existing content.
set -e
cmd="$1"; [ -n "$cmd" ] || cmd=help
case "$cmd" in
  create)
    [ "$#" -eq 2 ] || { echo "Usage: clydevibe-skill create NAME"; exit 2; }
    name="$2"
    case "$name" in *[!a-zA-Z0-9_-]*|'') echo "Use letters, numbers, _ or -"; exit 2;; esac
    dir="$PWD/.agents/skills/$name"
    opencode_dir="$PWD/.opencode/skills/$name"
    mkdir -p "$dir" "$opencode_dir"
    if [ ! -f "$dir/SKILL.md" ]; then
      cat > "$dir/SKILL.md" <<'SKILL'
---
name: SKILL_NAME
description: Describe when this skill should be used.
---
# SKILL_NAME

## Instructions
- Describe the repeatable workflow.
- Include constraints, examples, and verification steps.
SKILL
      sed -i "s/SKILL_NAME/$name/g" "$dir/SKILL.md"
    fi
    if [ ! -f "$opencode_dir/SKILL.md" ]; then cp "$dir/SKILL.md" "$opencode_dir/SKILL.md"; fi
    echo "Created skill files: $dir/SKILL.md and $opencode_dir/SKILL.md"
    ;;
  list) find .agents/skills .opencode/skills -name SKILL.md -print 2>/dev/null || true ;;
  help|-h|--help) echo "Usage: clydevibe-skill create NAME | list" ;;
  *) echo "Unknown command"; exit 2 ;;
esac
