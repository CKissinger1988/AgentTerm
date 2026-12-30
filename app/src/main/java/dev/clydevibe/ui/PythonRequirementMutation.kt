package dev.clydevibe.ui

/** Prepares a reviewable root requirements.txt pin change on a private snapshot. */
internal object PythonRequirementMutation {
    enum class Action { SET, REMOVE }
    data class Request(val name: String, val action: Action, val version: String?)

    private val namePattern = Regex("(?:[A-Za-z0-9]|[A-Za-z0-9][A-Za-z0-9._-]{0,212}[A-Za-z0-9])")
    // Canonical, bounded PEP 440 subset: epoch, release, pre/post/dev, and local segments.
    private val versionPattern = Regex("(?:0|[1-9][0-9]*)!(?:0|[1-9][0-9]*)(?:\\.(?:0|[1-9][0-9]*))*(?:(?:a|b|rc)(?:0|[1-9][0-9]*))?(?:(?:\\.post|-(?:0|[1-9][0-9]*))(?:0|[1-9][0-9]*))?(?:\\.dev(?:0|[1-9][0-9]*))?(?:\\+[A-Za-z0-9]+(?:[._-][A-Za-z0-9]+)*)?" )
    private val ordinaryVersionPattern = Regex("(?:0|[1-9][0-9]*)(?:\\.(?:0|[1-9][0-9]*))*(?:(?:a|b|rc)(?:0|[1-9][0-9]*))?(?:(?:\\.post|-(?:0|[1-9][0-9]*))(?:0|[1-9][0-9]*))?(?:\\.dev(?:0|[1-9][0-9]*))?(?:\\+[A-Za-z0-9]+(?:[._-][A-Za-z0-9]+)*)?")

    fun normalizeName(name: String): String = name.lowercase().replace(Regex("[-_.]+"), "-")

    fun validate(name: String, action: Action, version: String?): Request? {
        if (name.length !in 1..214 || !namePattern.matches(name)) return null
        if (action == Action.SET && (version == null || version.length !in 1..128 ||
                    !(ordinaryVersionPattern.matches(version) || versionPattern.matches(version)))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(name, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.name, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -f requirements.txt && test ! -L requirements.txt || { echo 'Root requirements.txt must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/requirements.txt" "${'$'}tmp/b/requirements.txt" '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_REQUIREMENTS_EDIT'
            import os, re, stat, sys
            LIMIT = 262144
            fd = os.open('requirements.txt', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('requirements.txt must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('requirements.txt changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text: raise ValueError()
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed requirements.txt.')
            target, action, version = sys.argv[3:]
            target = re.sub(r'[-_.]+', '-', target).lower()
            lines = text.splitlines(keepends=True)
            name_re = re.compile(r'^\s*([A-Za-z0-9](?:[A-Za-z0-9._-]{0,212}[A-Za-z0-9])?)(?=$|\s|[\[<>=!~;@])')
            pin_re = re.compile(r'^(\s*)([A-Za-z0-9](?:[A-Za-z0-9._-]{0,212}[A-Za-z0-9])?)==([^\s;#\\]+)([ \t]*(?:#.*)?)(\r?\n?)$')
            version_re = re.compile(r'(?:(?:0|[1-9][0-9]*)!)?(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))*(?:(?:a|b|rc)(?:0|[1-9][0-9]*))?(?:(?:\.post(?:0|[1-9][0-9]*))|-(?:0|[1-9][0-9]*))?(?:\.dev(?:0|[1-9][0-9]*))?(?:\+[A-Za-z0-9]+(?:[._-][A-Za-z0-9]+)*)?')
            seen, matches = set(), []
            for i, line in enumerate(lines):
                stripped = line.lstrip()
                if not stripped or stripped.startswith('#'): continue
                if stripped.startswith('-'):
                    raise SystemExit('Requirement options are unsupported for reviewed pin edits.')
                if stripped.rstrip().endswith('\\'):
                    raise SystemExit('Requirement continuations are unsupported for reviewed pin edits.')
                if re.match(r'(?i)(?:[A-Za-z][A-Za-z0-9+.-]*://|(?:git|hg|svn|bzr)\+|file:|\.{1,2}/|/|[A-Za-z]:[\\/])', stripped):
                    raise SystemExit('Unnamed URL, path, VCS or wheel requirement is unsupported.')
                hit = name_re.match(line)
                if not hit:
                    raise SystemExit('Unnamed or malformed requirement syntax is unsupported.')
                if not re.search(r'\s+@\s+', line) and re.search(r'(?i)(?:^|[\\/])[^\\/]+\.(?:whl|tar\.gz|tar\.bz2|tar\.xz|zip|tgz|gz|bz2|xz)(?:\s|#|$)', stripped):
                    raise SystemExit('Bare archive requirement is unsupported.')
                norm = re.sub(r'[-_.]+', '-', hit.group(1)).lower()
                if norm in seen: raise SystemExit('Duplicate normalized requirement name.')
                seen.add(norm)
                if norm == target:
                    match = pin_re.match(line)
                    if not match:
                        raise SystemExit('Complex matching requirement syntax is unsupported.')
                    if not version_re.fullmatch(match.group(3)):
                        raise SystemExit('Malformed matching exact pin version.')
                    matches.append((i, match))
            if len(matches) > 1: raise SystemExit('Duplicate matching requirement.')
            out = list(lines)
            if action == 'SET':
                if matches:
                    i, match = matches[0]
                    if match.group(3) == version: raise SystemExit('No change.')
                    out[i] = match.group(1) + match.group(2) + '==' + version + match.group(4) + match.group(5)
                else:
                    if out and not out[-1].endswith(('\n', '\r')): out[-1] += '\n'
                    out.append(sys.argv[3] + '==' + version + '\n')
            else:
                if not matches: raise SystemExit('Missing declaration.')
                del out[matches[0][0]]
            rendered = ''.join(out).encode('utf-8')
            if len(rendered) > LIMIT: raise SystemExit('requirements.txt is oversized.')
            if rendered == data: raise SystemExit('No change.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], rendered)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest: dest.write(content)
            CV_REQUIREMENTS_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/requirements.txt b/requirements.txt > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
