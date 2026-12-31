package dev.clydevibe.ui

/** Prepares a reviewable root Pipfile dependency change on a private snapshot. */
internal object PipfileDependencyMutation {
    val sections = listOf("packages", "dev-packages")
    enum class Action { SET, REMOVE }
    data class Request(val section: String, val name: String, val action: Action, val version: String?)

    private val namePattern = Regex("[A-Za-z0-9](?:[A-Za-z0-9._-]{0,211}[A-Za-z0-9])?")
    private val versionPattern = Regex("(?:0|[1-9][0-9]*)(?:\\.(?:0|[1-9][0-9]*))*(?:(?:a|b|rc)(?:0|[1-9][0-9]*))?(?:\\.post(?:0|[1-9][0-9]*))?(?:\\.dev(?:0|[1-9][0-9]*))?")
    private val normalize = Regex("[-_.]+")

    fun normalizedName(name: String): String = normalize.replace(name, "-").lowercase()

    fun validate(section: String, name: String, action: Action, version: String?): Request? {
        if (section !in sections || !namePattern.matches(name)) return null
        if (action == Action.SET && (version == null || version.length !in 1..128 || !versionPattern.matches(version))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(section, name, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.section, request.name, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -f Pipfile && test ! -L Pipfile || { echo 'Root Pipfile must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/Pipfile" "${'$'}tmp/b/Pipfile" '${request.section}' '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_PIPFILE_EDIT'
            import os, re, stat, sys
            try:
                import tomllib
            except ImportError:
                raise SystemExit('Reviewed TOML edits require Python 3.11 or newer.')
            LIMIT = 262144
            fd = os.open('Pipfile', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('Pipfile must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('Pipfile changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text: raise ValueError()
                expected = tomllib.loads(text)
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed Pipfile.')
            section, target, action, version = sys.argv[3:]
            if (chr(34) * 3) in text or "'''" in text:
                raise SystemExit('Multi-line strings are unsupported for reviewed Pipfile edits.')
            lines = text.splitlines(keepends=True)
            name_re = r'[A-Za-z0-9](?:[A-Za-z0-9._-]{0,211}[A-Za-z0-9])?'
            header_re = re.compile(r'^\s*(\[\[?)\s*([^\[\]]*?)\s*(\]\]?)\s*(?:#.*)?$')
            entry_re = re.compile(r'^(\s*)(' + r'"' + name_re + r'"|' + name_re + r')(\s*=\s*)"([^"\\]*)"([ \t]*(?:#.*)?)$')
            version_re = re.compile(r'(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))*(?:(?:a|b|rc)(?:0|[1-9][0-9]*))?(?:\.post(?:0|[1-9][0-9]*))?(?:\.dev(?:0|[1-9][0-9]*))?')
            def norm(value): return re.sub(r'[-_.]+', '-', value).lower()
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
            targets = ('packages', 'dev-packages')
            for i, line in enumerate(lines):
                body = line.rstrip('\r\n')
                stripped = body.strip()
                if depth == 0:
                    hit = header_re.match(body)
                    if hit:
                        if len(hit.group(1)) != len(hit.group(3)):
                            raise SystemExit('Malformed TOML table header.')
                        name = re.sub(r'\s*\.\s*', '.', hit.group(2).strip())
                        if name.startswith('"') or name.startswith("'"):
                            raise SystemExit('Quoted table names are unsupported for reviewed Pipfile edits.')
                        if name == section:
                            if len(hit.group(1)) != 1:
                                raise SystemExit('Array tables are unsupported for reviewed Pipfile edits.')
                            if section_start is not None: raise SystemExit('Duplicate target table.')
                            section_start, section_end = i, len(lines)
                        elif table == section:
                            section_end = i
                        headers.append((i, name))
                        table = name
                        continue
                if table == section:
                    if not stripped or stripped.startswith('#'):
                        continue
                    hit = entry_re.match(body)
                    if not hit or scan_brackets('"' + hit.group(4) + '"', depth) != depth:
                        raise SystemExit('Unsupported dependency entry syntax.')
                    entries.append((i, hit, line[len(body):]))
                    continue
                if not stripped or stripped.startswith('#'):
                    continue
                depth = scan_brackets(body, depth)
            if depth != 0:
                raise SystemExit('Unclosed TOML brackets or tables.')
            for i, name in headers:
                parts = name.split('.', 1)
                if len(parts) == 2 and parts[0] in targets:
                    raise SystemExit('Dependency subtables are unsupported.')
            seen, matches = set(), []
            for i, hit, eol in entries:
                key = hit.group(2).strip('"')
                if norm(key) in seen:
                    raise SystemExit('Duplicate dependency name.')
                seen.add(norm(key))
                if norm(key) != norm(target):
                    continue
                requirement = hit.group(4)
                if not requirement.startswith('==') or not version_re.fullmatch(requirement[2:]):
                    raise SystemExit('Unsupported matching dependency version requirement.')
                matches.append((i, hit, eol, requirement[2:]))
            if len(matches) > 1:
                raise SystemExit('Duplicate matching dependency.')
            out = list(lines)
            if action == 'SET':
                if matches:
                    i, hit, eol, current = matches[0]
                    if current == version:
                        raise SystemExit('No change.')
                    out[i] = hit.group(1) + hit.group(2) + hit.group(3) + '"==' + version + '"' + hit.group(5) + eol
                else:
                    rendered_key = '"' + target + '"' if '.' in target else target
                    rendered_line = rendered_key + ' = "==' + version + '"\n'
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
            if len(rendered) > LIMIT: raise SystemExit('Pipfile is oversized.')
            if rendered == data: raise SystemExit('No change.')
            declared = expected.setdefault(section, {})
            if not isinstance(declared, dict): raise SystemExit('Unsupported dependency table.')
            matching_keys = [key for key in declared if norm(key) == norm(target)]
            if len(matching_keys) > 1: raise SystemExit('Duplicate dependency name.')
            key = matching_keys[0] if matching_keys else target
            if action == 'SET':
                declared[key] = '==' + version
            else:
                if key not in declared: raise SystemExit('Missing dependency declaration.')
                del declared[key]
            try:
                if tomllib.loads(rendered.decode('utf-8')) != expected:
                    raise ValueError()
            except (ValueError, RecursionError):
                raise SystemExit('Dependency edit would change unrelated TOML data.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], rendered)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest: dest.write(content)
            CV_PIPFILE_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/Pipfile b/Pipfile > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
