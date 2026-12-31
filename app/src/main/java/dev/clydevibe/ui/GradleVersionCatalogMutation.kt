package dev.clydevibe.ui

/** Prepares a reviewable [versions] edit for gradle/libs.versions.toml on a private snapshot. */
internal object GradleVersionCatalogMutation {
    const val PATH = "gradle/libs.versions.toml"
    enum class Action { SET, REMOVE }
    data class Request(val alias: String, val action: Action, val version: String?)

    private val aliasPattern = Regex("[A-Za-z][A-Za-z0-9._-]{0,63}")
    // Gradle catalog versions include date-based values such as Compose BOM 2024.09.03.
    private val versionPattern = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?")

    fun validate(alias: String, action: Action, version: String?): Request? {
        if (!aliasPattern.matches(alias)) return null
        if (action == Action.SET && (version == null || version.length !in 1..128 || !versionPattern.matches(version))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(alias, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.alias, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -d gradle && test ! -L gradle || { echo 'Root gradle directory must be a regular directory.'; exit 1; }
            test -f gradle/libs.versions.toml && test ! -L gradle/libs.versions.toml || { echo 'gradle/libs.versions.toml must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir -p "${'$'}tmp/a/gradle" "${'$'}tmp/b/gradle"
            python3 -I - "${'$'}tmp/a/gradle/libs.versions.toml" "${'$'}tmp/b/gradle/libs.versions.toml" '${request.alias}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_CATALOG_EDIT'
            import os, re, stat, sys
            try:
                import tomllib
            except ImportError:
                raise SystemExit('Reviewed Gradle catalog changes require Python 3.11 or newer.')
            LIMIT = 262144
            fd = os.open('gradle/libs.versions.toml', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('Version catalog must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('Version catalog changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text: raise ValueError()
                expected = tomllib.loads(text)
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed version catalog.')
            target, action, version = sys.argv[3:]
            actual_versions = expected.get('versions', {})
            if not isinstance(actual_versions, dict):
                raise SystemExit('Unsupported versions table.')
            def normalized_alias(value):
                return re.sub(r'[._-]+', '.', value).lower()
            def references_alias(value):
                if isinstance(value, dict):
                    version = value.get('version')
                    if isinstance(version, dict):
                        ref = version.get('ref')
                        if isinstance(ref, str) and normalized_alias(ref) == normalized_alias(target):
                            return True
                    return any(references_alias(v) for v in value.values())
                if isinstance(value, list):
                    return any(references_alias(v) for v in value)
                return False
            if any(normalized_alias(key) == normalized_alias(target) and key != target for key in actual_versions):
                raise SystemExit('An equivalent catalog alias already exists.')
            if action == 'REMOVE' and references_alias(expected):
                raise SystemExit('Version alias is still referenced in this catalog; update or remove those references first.')
            if (chr(34) * 3) in text or "'''" in text:
                raise SystemExit('Multi-line strings are unsupported for reviewed catalog edits.')
            lines = text.splitlines(keepends=True)
            alias_re = re.compile(r'^[A-Za-z][A-Za-z0-9._-]{0,63}$')
            version_re = re.compile(r'^[0-9][0-9A-Za-z._+-]{0,127}$')
            header_re = re.compile(r'^\s*(\[\[?)\s*([^\[\]]*?)\s*(\]\]?)\s*(?:#.*)?$')
            entry_re = re.compile(r'^(\s*)("?)([A-Za-z][A-Za-z0-9._-]{0,63})\2(\s*=\s*)"([^"\\]*)"([ \t]*(?:#.*)?)$')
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
            headers, entries, first_header = [], [], len(lines)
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
                        if name.startswith('"') or name.startswith("'"):
                            raise SystemExit('Quoted table names are unsupported for reviewed catalog edits.')
                        first_header = min(first_header, i)
                        if name == 'versions':
                            if section_start is not None:
                                raise SystemExit('Duplicate [versions] table.')
                            section_start, section_end = i, len(lines)
                        elif table == 'versions':
                            section_end = i
                        headers.append((i, name))
                        table = name
                        continue
                if table == 'versions':
                    if not stripped or stripped.startswith('#'):
                        continue
                    entry = entry_re.match(body)
                    if not entry:
                        raise SystemExit('Unsupported [versions] entry syntax.')
                    entries.append((i, entry.group(3), entry, eol))
                    continue
                if not stripped or stripped.startswith('#'):
                    continue
                depth = scan_brackets(body, depth)
            if depth != 0:
                raise SystemExit('Unclosed TOML brackets or tables.')
            for i, name in headers:
                if name.startswith('versions.'):
                    raise SystemExit('Version subtables are unsupported.')
            seen, matches = set(), []
            for i, key, entry, eol in entries:
                if normalized_alias(key) in seen:
                    raise SystemExit('Duplicate version alias.')
                seen.add(normalized_alias(key))
                if key != target:
                    continue
                value = entry.group(5)
                if not version_re.fullmatch(value):
                    raise SystemExit('Unsupported matching version value.')
                if not alias_re.fullmatch(target):
                    raise SystemExit('Invalid version alias.')
                matches.append((i, entry, eol, value))
            if len(matches) > 1:
                raise SystemExit('Duplicate matching version alias.')
            out = list(lines)
            if action == 'SET':
                if matches:
                    i, entry, eol, value = matches[0]
                    if value == version:
                        raise SystemExit('No change.')
                    key_text = entry.group(2) + entry.group(3) + entry.group(2)
                    out[i] = entry.group(1) + key_text + entry.group(4) + '"' + version + '"' + entry.group(6) + eol
                else:
                    rendered_key = '"' + target + '"' if '.' in target else target
                    rendered_line = rendered_key + ' = "' + version + '"\n'
                    if section_start is None:
                        if out and not out[-1].endswith(('\n', '\r')):
                            out[-1] += '\n'
                        if out and out[-1].strip():
                            out.append('\n')
                        out.extend(['[versions]\n', rendered_line])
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
                    raise SystemExit('Missing version alias.')
                del out[matches[0][0]]
            rendered = ''.join(out).encode('utf-8')
            if len(rendered) > LIMIT: raise SystemExit('Version catalog is oversized.')
            if rendered == data: raise SystemExit('No change.')
            # Independently check TOML semantics, not just the line-based formatting edit.
            if action == 'SET':
                expected.setdefault('versions', {})[target] = version
            else:
                if target not in actual_versions: raise SystemExit('Missing version alias.')
                del actual_versions[target]
            try:
                if tomllib.loads(rendered.decode('utf-8')) != expected:
                    raise ValueError('Unexpected catalog change')
            except (ValueError, RecursionError):
                raise SystemExit('Catalog edit would change unrelated TOML data.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], rendered)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest: dest.write(content)
            CV_CATALOG_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/gradle/libs.versions.toml b/gradle/libs.versions.toml > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
