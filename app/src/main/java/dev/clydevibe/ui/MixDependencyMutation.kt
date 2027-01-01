package dev.clydevibe.ui

/** Prepares a reviewable root mix.exs exact dependency change on a private snapshot. */
internal object MixDependencyMutation {
    enum class Action { SET, REMOVE }
    data class Request(val name: String, val action: Action, val version: String?)

    private val namePattern = Regex("[a-z][a-z0-9_]{0,63}")
    private val versionPattern = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:[-+][0-9A-Za-z.-]+)?")

    fun validate(name: String, action: Action, version: String?): Request? {
        if (!namePattern.matches(name)) return null
        if (action == Action.SET && (version == null || !versionPattern.matches(version))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(name, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.name, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -f mix.exs && test ! -L mix.exs || { echo 'Root mix.exs must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/mix.exs" "${'$'}tmp/b/mix.exs" '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_MIX_EDIT'
            import os, re, stat, sys
            LIMIT = 262144
            fd = os.open('mix.exs', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('mix.exs must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('mix.exs changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text:
                    raise ValueError()
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed mix.exs.')
            target, action, version = sys.argv[3:]
            exact_tuple = re.compile(r'^(\s*)\{:' + re.escape(target) + r'\s*,\s*"((?:==\s+)?)([0-9]+\.[0-9]+\.[0-9]+(?:[-+][0-9A-Za-z.-]+)?)"\s*\},?\s*(#.*)?$')
            any_target = re.compile(r'^\s*\{:' + re.escape(target) + r'\b')
            deps_fn = re.compile(r'\b(defp|def)\s+deps\b')
            lines = text.splitlines(keepends=True)
            found = False
            depth = 0
            matches = []
            insert_at = None
            indent = '      '
            for index, line in enumerate(lines):
                body = line.rstrip('\r\n')
                code = body.split('#', 1)[0]
                if not found:
                    if not deps_fn.search(code):
                        continue
                    if 'do:' in code:
                        raise SystemExit('Inline deps functions are unsupported.')
                    if ' do' not in code and not code.rstrip().endswith('do'):
                        raise SystemExit('Unsupported deps function form.')
                    found = True
                    depth = 1
                    continue
                depth += len(re.findall(r'(?<![A-Za-z0-9_])do(?![A-Za-z0-9_])', code))
                depth -= len(re.findall(r'(?<![A-Za-z0-9_])end(?![A-Za-z0-9_])', code))
                if depth <= 0:
                    break
                if any_target.match(code):
                    hit = exact_tuple.match(body)
                    if not hit:
                        raise SystemExit('Unsupported matching Mix dependency.')
                    matches.append((index, hit, line[len(body):]))
                    indent = hit.group(1) or indent
                elif code.strip().startswith('{:') and insert_at is None:
                    insert_at = index
                    indent = code[:len(code) - len(code.lstrip())] or indent
                elif code.strip() in (']', '],') and insert_at is not None:
                    insert_at = index
            if not found:
                raise SystemExit('Missing deps function.')
            if len(matches) > 1:
                raise SystemExit('Duplicate matching Mix dependency.')
            out = list(lines)
            if action == 'SET':
                if matches:
                    index, hit, eol = matches[0]
                    if hit.group(3) == version:
                        raise SystemExit('No change.')
                    prefix = '== ' if hit.group(2) else ''
                    comment = (' ' + hit.group(4)) if hit.group(4) else ''
                    comma = ',' if lines[index].split('#', 1)[0].rstrip().endswith(',') else ''
                    out[index] = hit.group(1) + '{:' + target + ', "' + prefix + version + '"}' + comma + comment + eol
                else:
                    if insert_at is None:
                        raise SystemExit('deps list is unsupported for additions.')
                    newline = '\n'
                    rendered = indent + '{:' + target + ', "== ' + version + '"},' + newline
                    out.insert(insert_at, rendered)
            else:
                if not matches:
                    raise SystemExit('Missing Mix dependency.')
                del out[matches[0][0]]
            rendered = ''.join(out).encode('utf-8')
            if len(rendered) > LIMIT:
                raise SystemExit('mix.exs is oversized.')
            if rendered == data:
                raise SystemExit('No change.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], rendered)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest:
                    dest.write(content)
            CV_MIX_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/mix.exs b/mix.exs > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
