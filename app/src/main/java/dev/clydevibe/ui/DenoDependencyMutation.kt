package dev.clydevibe.ui

/** Prepares a reviewable root deno.json import change on a private snapshot. */
internal object DenoDependencyMutation {
    val registries = listOf("npm", "jsr")
    enum class Action { SET, ADD, REMOVE }
    data class Request(val alias: String, val action: Action, val registry: String?, val packageName: String?, val version: String?)

    private val aliasPattern = Regex("[A-Za-z0-9@._/-]{1,214}")
    private val packagePattern = Regex("(?:@[A-Za-z0-9._-]+/)?[A-Za-z0-9._-]+")
    private val versionPattern = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?")

    fun validate(alias: String, action: Action, registry: String?, packageName: String?, version: String?): Request? {
        if (!aliasPattern.matches(alias) || alias.contains("..") || alias.startsWith("/") || '"' in alias) return null
        return when (action) {
            Action.SET -> {
                if (registry != null || packageName != null || version == null || !versionPattern.matches(version)) null
                else Request(alias, action, null, null, version)
            }
            Action.ADD -> {
                if (registry !in registries || packageName == null || !packagePattern.matches(packageName) ||
                    version == null || !versionPattern.matches(version)
                ) null
                else Request(alias, action, registry, packageName, version)
            }
            Action.REMOVE -> {
                if (registry != null || packageName != null || version != null) null
                else Request(alias, action, null, null, null)
            }
        }
    }

    fun previewCommand(request: Request): String {
        require(validate(request.alias, request.action, request.registry, request.packageName, request.version) == request)
        return """
            set -eu
            umask 077
            test -f deno.json && test ! -L deno.json || { echo 'Root deno.json must be a regular file.'; exit 1; }
            test ! -e deno.jsonc && test ! -L deno.jsonc || { echo 'deno.jsonc is unsupported for reviewed edits.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/deno.json" "${'$'}tmp/b/deno.json" '${request.alias}' '${request.action.name}' '${request.registry.orEmpty()}' '${request.packageName.orEmpty()}' '${request.version.orEmpty()}' <<'CV_DENO_EDIT'
            import json, os, re, stat, sys
            LIMIT = 262144
            fd = os.open('deno.json', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('deno.json must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('deno.json changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text:
                    raise ValueError()
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed deno.json.')
            alias, action, registry, package, version = sys.argv[3:]
            exact = re.compile(r'[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?')
            package_re = re.compile(r'(?:@[A-Za-z0-9._-]+/)?[A-Za-z0-9._-]+')

            def unique(pairs):
                result = {}
                for key, value in pairs:
                    if key in result:
                        raise ValueError('duplicate')
                    result[key] = value
                return result
            try:
                manifest = json.loads(text, object_pairs_hook=unique)
            except ValueError:
                raise SystemExit('Malformed or duplicate-key deno.json.')
            if not isinstance(manifest, dict):
                raise SystemExit('deno.json must be an object.')
            if 'workspace' in manifest or 'importMap' in manifest:
                raise SystemExit('Workspace and external import maps are unsupported.')
            imports = manifest.get('imports')
            if imports is None:
                imports = {}
            if not isinstance(imports, dict) or any(not isinstance(k, str) or not isinstance(v, str) for k, v in imports.items()):
                raise SystemExit('Unsupported imports object.')

            def parse_exact(specifier):
                if specifier.startswith('jsr:'):
                    body, kind = specifier[4:], 'jsr'
                elif specifier.startswith('npm:'):
                    body, kind = specifier[4:], 'npm'
                else:
                    return None
                scoped = body.startswith('@')
                slash = body.find('/') if scoped else -1
                if scoped and slash < 0:
                    return None
                at = body.find('@', slash + 1 if scoped else 0)
                if at < 0:
                    return None
                name, ver = body[:at], body[at + 1:]
                if not package_re.fullmatch(name) or not exact.fullmatch(ver) or '/' in ver:
                    return None
                return kind, name, ver

            def replace_once(source, old, new):
                count = source.count(old)
                if count != 1:
                    raise SystemExit('Import entry is not uniquely located.')
                return source.replace(old, new, 1)

            rendered = None
            if action == 'SET':
                current = imports.get(alias)
                if not isinstance(current, str):
                    raise SystemExit('Missing import alias.')
                parsed = parse_exact(current)
                if parsed is None:
                    raise SystemExit('Unsupported matching import specifier.')
                kind, name, current_version = parsed
                if current_version == version:
                    raise SystemExit('No change.')
                updated = kind + ':' + name + '@' + version
                rendered = replace_once(text, json.dumps(current), json.dumps(updated))
            elif action == 'REMOVE':
                current = imports.get(alias)
                if not isinstance(current, str) or parse_exact(current) is None:
                    raise SystemExit('Missing or unsupported import alias.')
                needle = json.dumps(alias) + ': ' + json.dumps(current)
                if text.count(needle) != 1:
                    needle = json.dumps(alias) + ':' + json.dumps(current)
                if text.count(needle) != 1:
                    raise SystemExit('Import entry is not uniquely located.')
                start = text.find(needle)
                end = start + len(needle)
                # drop one adjacent comma and the line when the entry occupies its own line
                line_start = text.rfind('\n', 0, start) + 1
                line_end = text.find('\n', end)
                line_end = len(text) if line_end < 0 else line_end + 1
                before = text[line_start:start]
                after = text[end:line_end]
                if before.strip() == '' and after.strip() in ('', ','):
                    rendered = text[:line_start] + text[line_end:]
                    # if this was the last entry, the previous line may keep a trailing comma
                    prev_end = line_start
                    prev_start = text.rfind('\n', 0, max(prev_end - 1, 0)) + 1
                    if rendered[prev_start:prev_end].rstrip().endswith(','):
                        # only strip when the next nonspace is the imports close
                        rest = rendered[prev_end:].lstrip()
                        if rest.startswith('}'):
                            comma = rendered.rfind(',', prev_start, prev_end)
                            rendered = rendered[:comma] + rendered[comma + 1:]
                else:
                    raise SystemExit('Import entry shares a line with other content.')
            else:
                if alias in imports:
                    raise SystemExit('Import alias already exists.')
                specifier = registry + ':' + package + '@' + version
                entry = json.dumps(alias) + ': ' + json.dumps(specifier)
                marker = '"imports"'
                if text.count(marker) != 1:
                    raise SystemExit('imports object is not uniquely located.')
                brace = text.find('{', text.find(marker))
                if brace < 0:
                    raise SystemExit('imports object is missing.')
                # find matching close
                depth = 0
                in_string = False
                escape = False
                close = None
                for index in range(brace, len(text)):
                    ch = text[index]
                    if in_string:
                        if escape:
                            escape = False
                        elif ch == '\\':
                            escape = True
                        elif ch == '"':
                            in_string = False
                        continue
                    if ch == '"':
                        in_string = True
                    elif ch == '{':
                        depth += 1
                    elif ch == '}':
                        depth -= 1
                        if depth == 0:
                            close = index
                            break
                if close is None:
                    raise SystemExit('imports object is unclosed.')
                inner = text[brace + 1:close]
                newline = '\r\n' if '\r\n' in text else '\n'
                if inner.strip() == '':
                    rendered = text[:brace + 1] + newline + '    ' + entry + newline + '  ' + text[close:]
                else:
                    close_line = text.rfind('\n', 0, close) + 1
                    indent = '    '
                    for line in inner.splitlines():
                        if line.strip():
                            indent = line[:len(line) - len(line.lstrip())] or indent
                            break
                    prefix = text[:close_line]
                    if not prefix.rstrip().endswith(',') and inner.strip():
                        # add comma after the previous entry
                        stripped = prefix.rstrip()
                        prefix = stripped + ',' + prefix[len(stripped):]
                    rendered = prefix + indent + entry + newline + text[close_line:]
                if 'imports' not in manifest:
                    raise SystemExit('deno.json has no imports object.')
            if rendered is None or rendered == text:
                raise SystemExit('No change.')
            try:
                updated_manifest = json.loads(rendered, object_pairs_hook=unique)
            except ValueError:
                raise SystemExit('Rendered deno.json is malformed.')
            if not isinstance(updated_manifest, dict):
                raise SystemExit('Rendered deno.json is malformed.')
            out = rendered.encode('utf-8')
            if len(out) > LIMIT:
                raise SystemExit('deno.json is oversized.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], out)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest:
                    dest.write(content)
            CV_DENO_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/deno.json b/deno.json > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
