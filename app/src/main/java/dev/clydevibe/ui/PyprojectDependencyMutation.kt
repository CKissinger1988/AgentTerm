package dev.clydevibe.ui

/** Prepares a reviewable root pyproject.toml [project].dependencies change on a private snapshot. */
internal object PyprojectDependencyMutation {
    enum class Action { SET, REMOVE }
    data class Request(val name: String, val action: Action, val version: String?)

    private val namePattern = Regex("[A-Za-z0-9](?:[A-Za-z0-9._-]{0,211}[A-Za-z0-9])?")
    private val versionPattern = Regex("(?:0|[1-9][0-9]*)(?:\\.(?:0|[1-9][0-9]*))*(?:(?:a|b|rc)(?:0|[1-9][0-9]*))?(?:\\.post(?:0|[1-9][0-9]*))?(?:\\.dev(?:0|[1-9][0-9]*))?")
    private val normalize = Regex("[-_.]+")

    fun normalizedName(name: String): String = normalize.replace(name, "-").lowercase()

    fun validate(name: String, action: Action, version: String?): Request? {
        if (!namePattern.matches(name)) return null
        if (action == Action.SET && (version == null || version.length !in 1..128 || !versionPattern.matches(version))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(name, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.name, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -f pyproject.toml && test ! -L pyproject.toml || { echo 'Root pyproject.toml must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/pyproject.toml" "${'$'}tmp/b/pyproject.toml" '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_PYPROJECT_EDIT'
            import os, re, stat, sys
            try:
                import tomllib
            except ImportError:
                raise SystemExit('Reviewed TOML edits require Python 3.11 or newer.')
            LIMIT = 262144
            fd = os.open('pyproject.toml', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('pyproject.toml must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('pyproject.toml changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text: raise ValueError()
                expected = tomllib.loads(text)
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed pyproject.toml.')
            target, action, version = sys.argv[3:]
            if (chr(34) * 3) in text or "'''" in text:
                raise SystemExit('Multi-line strings are unsupported for reviewed pyproject.toml edits.')
            lines = text.splitlines(keepends=True)
            name_re = r'[A-Za-z0-9](?:[A-Za-z0-9._-]{0,211}[A-Za-z0-9])?'
            version_re = r'(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))*(?:(?:a|b|rc)(?:0|[1-9][0-9]*))?(?:\.post(?:0|[1-9][0-9]*))?(?:\.dev(?:0|[1-9][0-9]*))?'
            dep_re = re.compile(r'^(' + name_re + r')==' + version_re + r'$')
            header_re = re.compile(r'^\s*\[\[?\s*([^\[\]]*?)\s*\]\]?\s*(?:#.*)?$')
            prop_re = re.compile(r'^(\s*)dependencies\s*=\s*(.*?)(?:\r?\n)?$')
            def norm(value): return re.sub(r'[-_.]+', '-', value).lower()
            def scan(value, depth):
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
            depth, table, project_start, project_end, skip_until = 0, None, None, len(lines), -1
            props, seen_props, entries = [], set(), []
            for i, line in enumerate(lines):
                if i <= skip_until: continue
                body = line.rstrip('\r\n')
                stripped = body.strip()
                if depth == 0:
                    hit = header_re.match(body)
                    if hit:
                        if body.count('[') != body.count(']') or '[[' in body:
                            raise SystemExit('Array tables are unsupported for reviewed pyproject.toml edits.')
                        name = re.sub(r'\s*\.\s*', '.', hit.group(1).strip())
                        if name.startswith(('"', "'")):
                            raise SystemExit('Quoted table names are unsupported for reviewed pyproject.toml edits.')
                        if name == 'project':
                            if project_start is not None: raise SystemExit('Duplicate [project] table.')
                            project_start, project_end = i, len(lines)
                        elif table == 'project':
                            project_end = i
                        table = name
                        continue
                if table != 'project':
                    if not stripped or stripped.startswith('#'):
                        continue
                    depth = scan(body, depth)
                    continue
                if not stripped or stripped.startswith('#'):
                    continue
                prop = prop_re.match(line)
                if prop:
                    key = re.sub(r'\s+', '', prop.group(1))
                    if 'dependencies' in seen_props: raise SystemExit('Duplicate project.dependencies.')
                    seen_props.add('dependencies')
                    raw = prop.group(2).strip()
                    if raw == '[]':
                        props.append((i, i, 'empty'))
                        continue
                    if raw != '[':
                        raise SystemExit('Only empty or one-entry-per-line project.dependencies arrays are supported.')
                    end = None
                    for j in range(i + 1, project_end):
                        inner = lines[j].rstrip('\r\n')
                        if inner.strip() == ']':
                            end = j
                            break
                        if inner.strip().startswith('#'):
                            continue
                        hit = re.match(r'^(\s*)(["\'])([^"\'\\]+)\2(\s*,)?(\s*(?:#.*)?)$', inner)
                        if hit:
                            entries.append((j, hit, inner, lines[j][len(inner):]))
                        elif inner.strip().startswith('[') or inner.strip().startswith('{'):
                            raise SystemExit('Nested arrays and inline tables are unsupported in project.dependencies.')
                        else:
                            raise SystemExit('Unsupported project.dependencies entry.')
                    if end is None: raise SystemExit('Unclosed project.dependencies array.')
                    props.append((i, end, 'array'))
                    skip_until = end
                    continue
                if '[' in stripped or ']' in stripped or '{' in stripped or '}' in stripped:
                    raise SystemExit('Nested TOML arrays are unsupported inside [project].')
                continue
            if project_start is None:
                raise SystemExit('Missing [project] table.')
            if len(props) > 1: raise SystemExit('Duplicate project.dependencies.')
            seen, matches = set(), []
            for j, hit, inner, eol in entries:
                dep = hit.group(3)
                req = dep_re.fullmatch(dep)
                if not req: raise SystemExit('Unsupported matching dependency declaration.')
                pkg = req.group(1)
                if norm(pkg) in seen: raise SystemExit('Duplicate dependency name.')
                seen.add(norm(pkg))
                if norm(pkg) != norm(target):
                    continue
                matches.append((j, hit, inner, eol, pkg))
            if len(matches) > 1: raise SystemExit('Duplicate matching dependency.')
            out = list(lines)
            if action == 'SET':
                if matches:
                    j, hit, inner, eol, pkg = matches[0]
                    if pkg == target and inner.split('==', 1)[1].strip('"\'') == version:
                        raise SystemExit('No change.')
                    out[j] = hit.group(1) + hit.group(2) + pkg + '==' + version + hit.group(2) + (hit.group(4) or '') + hit.group(5) + eol
                else:
                    rendered = '"' + target + '==' + version + '"'
                    if props and props[0][2] == 'empty':
                        start, end, _ = props[0]
                        eol = lines[start][len(lines[start].rstrip('\r\n')):] or '\n'
                        out[start:start + 1] = ['dependencies = [' + eol, '    ' + rendered + ',' + eol, ']' + eol]
                    elif props:
                        start, end, _ = props[0]
                        indent, quote = '    ', '"'
                        for j, hit, inner, eol in entries:
                            indent, quote = hit.group(1), hit.group(2)
                        close = lines[end]
                        eol = close[len(close.rstrip('\r\n')):] or '\n'
                        if entries and not entries[-1][1].group(4):
                            last, last_hit, _, last_eol = entries[-1]
                            out[last] = last_hit.group(1) + last_hit.group(2) + last_hit.group(3) + last_hit.group(2) + ',' + last_hit.group(5) + last_eol
                        out.insert(end, indent + quote + target + '==' + version + quote + ',' + eol)
                    else:
                        close = project_end
                        if close > project_start + 1 and not lines[close - 1].endswith(('\n', '\r')):
                            out[close - 1] += '\n'
                        out[close:close] = ['dependencies = [\n', '    "' + target + '==' + version + '",\n', ']\n']
            else:
                if not matches: raise SystemExit('Missing dependency declaration.')
                del out[matches[0][0]]
            rendered_bytes = ''.join(out).encode('utf-8')
            if len(rendered_bytes) > LIMIT: raise SystemExit('pyproject.toml is oversized.')
            if rendered_bytes == data: raise SystemExit('No change.')
            project = expected.get('project')
            if not isinstance(project, dict): raise SystemExit('Missing project table.')
            declared = project.setdefault('dependencies', [])
            if not isinstance(declared, list): raise SystemExit('Unsupported dependency array.')
            indices = [i for i, dep in enumerate(declared) if isinstance(dep, str)
                and dep_re.fullmatch(dep) and norm(dep.split('==', 1)[0]) == norm(target)]
            if len(indices) > 1: raise SystemExit('Duplicate dependency name.')
            if action == 'SET':
                if indices:
                    i = indices[0]
                    declared[i] = declared[i].split('==', 1)[0] + '==' + version
                else:
                    declared.append(target + '==' + version)
            else:
                if not indices: raise SystemExit('Missing dependency declaration.')
                del declared[indices[0]]
            try:
                if tomllib.loads(rendered_bytes.decode('utf-8')) != expected:
                    raise ValueError()
            except (ValueError, RecursionError):
                raise SystemExit('Dependency edit would change unrelated TOML data.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], rendered_bytes)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest: dest.write(content)
            CV_PYPROJECT_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/pyproject.toml b/pyproject.toml > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
