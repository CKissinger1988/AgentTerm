package dev.clydevibe.ui

/** Prepares a reviewable root pubspec.yaml dependency change on a private snapshot. */
internal object PubspecDependencyMutation {
    val sections = listOf("dependencies", "dev_dependencies")
    enum class Action { SET, REMOVE }
    data class Request(val section: String, val name: String, val action: Action, val version: String?)

    private val namePattern = Regex("[a-z][a-z0-9_]{0,63}")
    private val versionPattern = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:[-+][0-9A-Za-z.-]+)?")

    fun validate(section: String, name: String, action: Action, version: String?): Request? {
        if (section !in sections || !namePattern.matches(name)) return null
        if (action == Action.SET && (version == null || version.length !in 5..64 || !versionPattern.matches(version))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(section, name, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.section, request.name, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -f pubspec.yaml && test ! -L pubspec.yaml || { echo 'Root pubspec.yaml must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/pubspec.yaml" "${'$'}tmp/b/pubspec.yaml" '${request.section}' '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_PUBSPEC_EDIT'
            import os, re, stat, sys
            LIMIT = 262144
            fd = os.open('pubspec.yaml', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('Manifest must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('Manifest changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text or '\t' in text:
                    raise ValueError()
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed pubspec.yaml.')
            section, target, action, version = sys.argv[3:]
            exact = re.compile(r'[0-9]+\.[0-9]+\.[0-9]+(?:[-+][0-9A-Za-z.-]+)?')
            name_re = re.compile(r'^  ([a-z][a-z0-9_]{0,63}):\s*(.*)$')
            lines = text.splitlines(keepends=True)
            if any(line.rstrip('\r\n').split('#', 1)[0].strip() == 'dependency_overrides:' or
                   line.rstrip('\r\n').split('#', 1)[0].startswith('dependency_overrides:')
                   for line in lines if not line[:1].isspace()):
                raise SystemExit('dependency_overrides requires manual review.')

            def body_of(line):
                raw = line.rstrip('\r\n')
                return raw, line[len(raw):]

            def scalar(raw):
                value = raw.strip()
                if len(value) >= 2 and value[0] == value[-1] and value[0] in '\'"':
                    return value[1:-1], value[0]
                return value, None

            entries = []
            current = None
            index = 0
            while index < len(lines):
                raw, eol = body_of(lines[index])
                content = raw.split('#', 1)[0]
                if not content.strip():
                    index += 1
                    continue
                indent = len(content) - len(content.lstrip(' '))
                trimmed = content.strip()
                if indent == 0:
                    current = trimmed[:-1] if trimmed in ('dependencies:', 'dev_dependencies:') else None
                    index += 1
                    continue
                if current is None:
                    index += 1
                    continue
                if indent != 2:
                    raise SystemExit('Unsupported pubspec indentation.')
                hit = name_re.match(content.rstrip())
                if not hit:
                    raise SystemExit('Unsupported dependency entry.')
                name = hit.group(1)
                rest = hit.group(2).strip()
                start = index
                block = []
                index += 1
                if rest == '':
                    while index < len(lines):
                        next_raw, _ = body_of(lines[index])
                        next_content = next_raw.split('#', 1)[0]
                        if not next_content.strip():
                            block.append(index)
                            index += 1
                            continue
                        next_indent = len(next_content) - len(next_content.lstrip(' '))
                        if next_indent <= 2:
                            break
                        block.append(index)
                        index += 1
                entries.append((current, name, start, rest, block, eol, raw))
            matches = [entry for entry in entries if entry[1] == target]
            if len(matches) > 1:
                raise SystemExit('Duplicate matching dependency.')
            if matches and matches[0][0] != section:
                raise SystemExit('Dependency is declared in the other section.')

            def exact_same_line(rest):
                value, quote = scalar(rest.split('#', 1)[0])
                if not exact.fullmatch(value):
                    raise SystemExit('Unsupported matching dependency version.')
                return value, quote

            def exact_block(block):
                version_lines = []
                for line_index in block:
                    raw, _ = body_of(lines[line_index])
                    content = raw.split('#', 1)[0]
                    if not content.strip():
                        continue
                    indent = len(content) - len(content.lstrip(' '))
                    if indent != 4 or not content.strip().startswith('version:'):
                        raise SystemExit('Complex matching dependency block is unsupported.')
                    version_lines.append(line_index)
                if len(version_lines) != 1:
                    raise SystemExit('Complex matching dependency block is unsupported.')
                raw, eol = body_of(lines[version_lines[0]])
                prefix, _, tail = raw.partition('version:')
                value, quote = scalar(tail.split('#', 1)[0])
                if not exact.fullmatch(value):
                    raise SystemExit('Unsupported matching dependency version.')
                return version_lines[0], prefix, quote, eol, tail

            out = list(lines)
            if action == 'SET':
                if matches:
                    _, _, start, rest, block, eol, raw = matches[0]
                    if rest:
                        current_version, quote = exact_same_line(rest)
                        if current_version == version:
                            raise SystemExit('No change.')
                        comment = ''
                        if '#' in raw:
                            comment = '  #' + raw.split('#', 1)[1]
                        rendered_version = (quote + version + quote) if quote else version
                        out[start] = '  ' + target + ': ' + rendered_version + comment + eol
                    else:
                        line_index, prefix, quote, block_eol, tail = exact_block(block)
                        current_version, _ = scalar(tail.split('#', 1)[0])
                        if current_version == version:
                            raise SystemExit('No change.')
                        comment = ''
                        if '#' in tail:
                            comment = '  #' + tail.split('#', 1)[1]
                        rendered_version = (quote + version + quote) if quote else version
                        out[line_index] = prefix + 'version: ' + rendered_version + comment + block_eol
                else:
                    header = next((i for i, line in enumerate(out) if body_of(line)[0].split('#', 1)[0].strip() == section + ':'), None)
                    rendered = '  ' + target + ': ' + version + '\n'
                    if header is None:
                        if out and not out[-1].endswith(('\n', '\r')):
                            out[-1] += '\n'
                        if out and out[-1].strip():
                            out.append('\n')
                        out.extend([section + ':\n', rendered])
                    else:
                        insert = header + 1
                        while insert < len(out):
                            raw, _ = body_of(out[insert])
                            content = raw.split('#', 1)[0]
                            if content.strip() and not content[:1].isspace():
                                break
                            insert += 1
                        out.insert(insert, rendered)
            else:
                if not matches:
                    raise SystemExit('Missing dependency declaration.')
                _, _, start, rest, block, _, _ = matches[0]
                if rest:
                    exact_same_line(rest)
                else:
                    exact_block(block)
                for line_index in sorted([start] + block, reverse=True):
                    del out[line_index]
            rendered = ''.join(out).encode('utf-8')
            if len(rendered) > LIMIT:
                raise SystemExit('pubspec.yaml is oversized.')
            if rendered == data:
                raise SystemExit('No change.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], rendered)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest:
                    dest.write(content)
            CV_PUBSPEC_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/pubspec.yaml b/pubspec.yaml > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
