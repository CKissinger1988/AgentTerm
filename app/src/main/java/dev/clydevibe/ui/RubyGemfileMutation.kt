package dev.clydevibe.ui

/** Prepares a reviewable root Gemfile gem version change on a private snapshot. */
internal object RubyGemfileMutation {
    enum class Action { SET, REMOVE }
    data class Request(val name: String, val action: Action, val version: String?)

    private val namePattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
    private val versionPattern = Regex("[0-9][0-9A-Za-z._-]{0,63}")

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
            test -f Gemfile && test ! -L Gemfile || { echo 'Root Gemfile must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/Gemfile" "${'$'}tmp/b/Gemfile" '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_GEMFILE_EDIT'
            import os, re, stat, sys
            LIMIT = 262144
            fd = os.open('Gemfile', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('Gemfile must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('Gemfile changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text: raise ValueError()
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed Gemfile.')
            target, action, version = sys.argv[3:]
            lines = text.splitlines(keepends=True)
            gem_start = re.compile(r'^\s*gem(?:[ \t]+|[ \t]*\([ \t]*)([\'"])([^\'"]+)\1')
            simple = re.compile(r'^(\s*)gem([ \t]+)([\'"])([^\'"]+)\3(?:([ \t]*,[ \t]*)([\'"])([^\'"]*)\6)?([ \t]*(?:#.*)?)$')
            plain_version = re.compile(r'[0-9][0-9A-Za-z._-]{0,63}')
            matches = []
            block_comment = False
            for i, line in enumerate(lines):
                body = line.rstrip('\r\n')
                eol = line[len(body):]
                if re.match(r'^=begin(?:\s|$)', body):
                    block_comment = True
                    continue
                if block_comment:
                    if re.match(r'^=end(?:\s|$)', body): block_comment = False
                    continue
                if body.lstrip().startswith('#'): continue
                if re.match(r'^__END__(?:\s|$)', body) or re.search(r'<<[-~]?[ \t]*[\'"]?[A-Za-z_]', body):
                    raise SystemExit('Gemfiles containing heredocs or data sections require manual review.')
                start = gem_start.match(body)
                if not start:
                    if body.lstrip().startswith('gem '):
                        continue
                    continue
                if start.group(2) != target:
                    continue
                hit = simple.match(body)
                if not hit:
                    raise SystemExit('Complex matching gem declaration is unsupported.')
                if hit.group(7) is not None and not plain_version.fullmatch(hit.group(7)):
                    raise SystemExit('Unsupported matching gem version requirement.')
                matches.append((i, hit, eol))
            if block_comment: raise SystemExit('Unclosed Ruby block comment.')
            if len(matches) > 1:
                raise SystemExit('Duplicate matching gem declaration.')
            out = list(lines)
            if action == 'SET':
                if matches:
                    i, hit, eol = matches[0]
                    if hit.group(7) == version:
                        raise SystemExit('No change.')
                    if hit.group(7) is None:
                        rendered = hit.group(1) + 'gem' + hit.group(2) + hit.group(3) + hit.group(4) + hit.group(3) + \
                            ', ' + hit.group(3) + version + hit.group(3) + hit.group(8) + eol
                    else:
                        rendered = hit.group(1) + 'gem' + hit.group(2) + hit.group(3) + hit.group(4) + hit.group(3) + \
                            hit.group(5) + hit.group(6) + version + hit.group(6) + hit.group(8) + eol
                    out[i] = rendered
                else:
                    if out and not out[-1].endswith(('\n', '\r')):
                        out[-1] += '\n'
                    out.append("gem '" + target + "', '" + version + "'\n")
            else:
                if not matches:
                    raise SystemExit('Missing gem declaration.')
                del out[matches[0][0]]
            rendered = ''.join(out).encode('utf-8')
            if len(rendered) > LIMIT: raise SystemExit('Gemfile is oversized.')
            if rendered == data: raise SystemExit('No change.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], rendered)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest: dest.write(content)
            CV_GEMFILE_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/Gemfile b/Gemfile > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
