package dev.clydevibe.ui

/** Prepares a reviewable root shard.yml exact version change on a private snapshot. */
internal object CrystalDependencyMutation {
    val sections = listOf("dependencies", "development_dependencies")
    enum class Action { SET, REMOVE }
    data class Request(val section: String, val name: String, val action: Action, val version: String?)

    private val namePattern = Regex("[a-z][a-z0-9_-]{0,63}")
    private val versionPattern = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?")

    fun validate(section: String, name: String, action: Action, version: String?): Request? {
        if (section !in sections || !namePattern.matches(name)) return null
        if (action == Action.SET && (version == null || !versionPattern.matches(version))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(section, name, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.section, request.name, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -f shard.yml && test ! -L shard.yml || { echo 'Root shard.yml must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/shard.yml" "${'$'}tmp/b/shard.yml" '${request.section}' '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_CRYSTAL_EDIT'
            import os, re, stat, sys
            LIMIT = 262144
            fd = os.open('shard.yml', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('shard.yml must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('shard.yml changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text or '\t' in text:
                    raise ValueError()
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed shard.yml.')
            section, target, action, version = sys.argv[3:]
            exact = re.compile(r'[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?')
            lines = text.splitlines(keepends=True)
            current = None
            name = None
            start = None
            block = []
            version_line = None
            version_value = None
            matches = []

            def flush():
                global name, start, block, version_line, version_value
                if name == target and current == section:
                    matches.append((start, list(block), version_line, version_value))
                elif name == target:
                    raise SystemExit('Shard is declared in the other section.')
                name = None
                start = None
                block = []
                version_line = None
                version_value = None

            for index, line in enumerate(lines):
                raw = line.rstrip('\r\n')
                content = raw.split('#', 1)[0]
                if not content.strip():
                    if name is not None:
                        block.append(index)
                    continue
                if not content[:1].isspace():
                    flush()
                    current = content.strip()[:-1] if content.strip() in ('dependencies:', 'development_dependencies:') else None
                    continue
                if current is None:
                    continue
                if content.startswith('  ') and not content.startswith('    ') and content.strip().endswith(':'):
                    flush()
                    name = content.strip()[:-1]
                    start = index
                    block = [index]
                    continue
                if name is None or not content.startswith('    '):
                    raise SystemExit('Unsupported shard.yml dependency form.')
                block.append(index)
                field = content.strip()
                if field.startswith('version:'):
                    if version_line is not None:
                        raise SystemExit('Duplicate shard version.')
                    value = field.split(':', 1)[1].strip()
                    if len(value) >= 2 and value[0] == value[-1] and value[0] in '\'"':
                        value = value[1:-1]
                    version_line = index
                    version_value = value
            flush()
            if len(matches) > 1:
                raise SystemExit('Duplicate matching shard.')
            if not matches:
                raise SystemExit('Missing shard declaration.')
            start, block, version_line, version_value = matches[0]
            if version_line is None or version_value is None or not exact.fullmatch(version_value):
                raise SystemExit('Unsupported matching shard version.')
            out = list(lines)
            if action == 'SET':
                if version_value == version:
                    raise SystemExit('No change.')
                raw = lines[version_line]
                body = raw.rstrip('\r\n')
                eol = raw[len(body):]
                prefix, _, tail = body.partition('version:')
                quote = ''
                stripped = tail.strip()
                if len(stripped) >= 2 and stripped[0] == stripped[-1] and stripped[0] in '\'"':
                    quote = stripped[0]
                comment = ''
                if '#' in tail:
                    comment = '  #' + tail.split('#', 1)[1]
                out[version_line] = prefix + 'version: ' + quote + version + quote + comment + eol
            else:
                for index in sorted(block, reverse=True):
                    del out[index]
            rendered = ''.join(out).encode('utf-8')
            if len(rendered) > LIMIT:
                raise SystemExit('shard.yml is oversized.')
            if rendered == data:
                raise SystemExit('No change.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], rendered)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest:
                    dest.write(content)
            CV_CRYSTAL_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/shard.yml b/shard.yml > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
