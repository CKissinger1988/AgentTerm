package dev.clydevibe.ui

/** Prepares a reviewable root Cargo.toml dependency change on a private snapshot. */
internal object CargoDependencyMutation {
    enum class Action { SET, REMOVE }
    val sections = listOf("dependencies", "dev-dependencies", "build-dependencies")
    data class Request(val name: String, val action: Action, val version: String?, val section: String = "dependencies")

    private val namePattern = Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")
    // Canonical bounded SemVer subset accepted by Cargo: major.minor.patch with pre-release/build.
    private val versionPattern = Regex("(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)(?:-[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?")

    fun validate(name: String, action: Action, version: String?, section: String = "dependencies"): Request? {
        if (section !in sections) return null
        if (!namePattern.matches(name)) return null
        if (action == Action.SET && (version == null || version.length !in 1..128 || !versionPattern.matches(version))) return null
        if (action == Action.SET && version!!.substringBefore('+').substringAfter('-', "").split('.')
                .any { it.length > 1 && it.all(Char::isDigit) && it.startsWith("0") }) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(name, action, version, section)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.name, request.action, request.version, request.section) == request)
        return """
            set -eu
            umask 077
            test -f Cargo.toml && test ! -L Cargo.toml || { echo 'Root Cargo.toml must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/Cargo.toml" "${'$'}tmp/b/Cargo.toml" '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' '${request.section}' <<'CV_CARGO_EDIT'
            import os, re, stat, sys
            try:
                import tomllib
            except ImportError:
                raise SystemExit('Reviewed TOML edits require Python 3.11 or newer.')
            LIMIT = 262144
            fd = os.open('Cargo.toml', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('Cargo.toml must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('Cargo.toml changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text: raise ValueError()
                expected = tomllib.loads(text)
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed Cargo.toml.')
            target, action, version, section = sys.argv[3:]
            if section not in ("dependencies", "dev-dependencies", "build-dependencies"):
                raise SystemExit("Unsupported dependency section.")
            if (chr(34) * 3) in text or "'''" in text:
                raise SystemExit('Multi-line strings are unsupported for reviewed Cargo edits.')
            lines = text.splitlines(keepends=True)
            semver = re.compile(r'(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?')
            existing_re = re.compile(r'(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){0,2}')
            header_re = re.compile(r'^\s*(\[\[?)\s*([^\[\]]*?)\s*(\]\]?)\s*(?:#.*)?$')
            key_re = re.compile(r'^(\s*)("([^"]+)"|([A-Za-z][A-Za-z0-9_-]*))(\s*=\s*)(.*)$')
            entry_re = re.compile(r'^(\s*)("([^"]+)"|([A-Za-z][A-Za-z0-9_-]*))(\s*=\s*)("([^"\\]*)")[ \t]*(?:#.*)?$')
            def scan_brackets(value, depth):
                i, quote = 0, None
                while i < len(value):
                    ch = value[i]
                    if quote:
                        if ch == '\\': i += 2; continue
                        if ch == quote: quote = None
                    elif ch in '"\'':
                        quote = ch
                    elif ch == '#':
                        break
                    elif ch in '[{': depth += 1
                    elif ch in ']}':
                        depth -= 1
                        if depth < 0: raise SystemExit('Malformed TOML brackets.')
                    i += 1
                return depth
            depth, table, section_start, section_end = 0, None, None, len(lines)
            headers, entries = [], []
            for i, line in enumerate(lines):
                body = line.rstrip('\r\n')
                eol = line[len(body):]
                stripped = body.strip()
                if depth == 0:
                    hit = header_re.match(body)
                    if hit:
                        if len(hit.group(1)) != len(hit.group(3)):
                            raise SystemExit('Malformed TOML table header.')
                        name = re.sub(r'\s*\.\s*', '.', hit.group(2).strip())
                        if name.startswith('"') and name.endswith('"'):
                            raise SystemExit('Quoted table names are unsupported for reviewed Cargo edits.')
                        if name == section:
                            if len(hit.group(1)) != 1:
                                raise SystemExit('Array tables are unsupported for reviewed Cargo edits.')
                            if section_start is not None:
                                raise SystemExit('Duplicate dependency section.')
                            section_start, section_end = i, len(lines)
                        elif table == section:
                            section_end = i
                        headers.append((i, name))
                        table = name
                        continue
                if table == section:
                    if not stripped or stripped.startswith('#'):
                        continue
                    hit = key_re.match(body)
                    if not hit:
                        raise SystemExit('Unsupported dependency line syntax.')
                    if scan_brackets(hit.group(6), depth) != depth:
                        raise SystemExit('Multi-line dependency entries are unsupported.')
                    key = hit.group(3) or hit.group(4)
                    entry = entry_re.match(body)
                    entries.append((i, key, body, entry, eol))
                    continue
                if not stripped or stripped.startswith('#'):
                    continue
                depth = scan_brackets(body, depth)
            if depth != 0:
                raise SystemExit('Unclosed TOML brackets or tables.')
            for i, name in headers:
                parts = name.split('.', 1)
                if len(parts) == 2 and parts[0] == section:
                    child = parts[1]
                    if child.startswith('"') and child.endswith('"'):
                        raise SystemExit('Quoted dependency table names are unsupported.')
                    if child == target:
                        raise SystemExit('Complex dependency table declaration is unsupported.')
            if any(name in ('workspace', 'workspace.dependencies', 'patch', 'replace') or name.startswith(('workspace.', 'patch.', 'replace.')) for _, name in headers):
                raise SystemExit('Workspace, patch and replace manifests are unsupported for reviewed Cargo edits.')
            if not any(name == 'package' for _, name in headers):
                raise SystemExit('Root Cargo.toml must contain a [package] table.')
            seen, matches = set(), []
            for i, key, body, entry, eol in entries:
                if key.lower() in seen:
                    raise SystemExit('Duplicate dependency key.')
                seen.add(key.lower())
                if key != target:
                    continue
                if not entry:
                    raise SystemExit('Complex matching dependency syntax is unsupported.')
                value = entry.group(7)
                plain = value[1:] if value.startswith('=') else value
                if not (semver.fullmatch(plain) or existing_re.fullmatch(plain)):
                    raise SystemExit('Unsupported matching dependency version requirement.')
                matches.append((i, body, entry, eol, value))
            if len(matches) > 1:
                raise SystemExit('Duplicate matching dependency.')
            out = list(lines)
            if action == 'SET':
                exact = '=' + version
                if matches:
                    i, body, entry, eol, value = matches[0]
                    if value == exact:
                        raise SystemExit('No change.')
                    key_text = body[entry.start(2):entry.end(2)]
                    out[i] = entry.group(1) + key_text + entry.group(5) + '"' + exact + '"' + body[entry.end(6):] + eol
                else:
                    rendered_line = target + ' = "' + exact + '"\n'
                    if section_start is None:
                        if out and not out[-1].endswith(('\n', '\r')):
                            out[-1] += '\n'
                        if out and out[-1].strip():
                            out.append('\n')
                        out.extend(['[' + section + ']\n', rendered_line])
                    else:
                        insert = section_start + 1
                        for j in range(section_start + 1, section_end):
                            if lines[j].strip():
                                insert = j + 1
                        if insert > 0 and not out[insert - 1].endswith(('\n', '\r')):
                            out[insert - 1] += '\n'
                        out.insert(insert, rendered_line)
            else:
                if not matches:
                    raise SystemExit('Missing dependency declaration.')
                del out[matches[0][0]]
            rendered = ''.join(out).encode('utf-8')
            if len(rendered) > LIMIT: raise SystemExit('Cargo.toml is oversized.')
            if rendered == data: raise SystemExit('No change.')
            declared = expected.setdefault(section, {})
            if not isinstance(declared, dict): raise SystemExit('Unsupported dependencies table.')
            if action == 'SET':
                declared[target] = '=' + version
            else:
                if target not in declared: raise SystemExit('Missing dependency declaration.')
                del declared[target]
            if 'workspace' in expected or 'patch' in expected or 'replace' in expected:
                raise SystemExit('Workspace, patch and replace manifests are unsupported for reviewed Cargo edits.')
            try:
                if tomllib.loads(rendered.decode('utf-8')) != expected:
                    raise ValueError()
            except (ValueError, RecursionError):
                raise SystemExit('Dependency edit would change unrelated TOML data.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], rendered)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest: dest.write(content)
            CV_CARGO_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/Cargo.toml b/Cargo.toml > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
