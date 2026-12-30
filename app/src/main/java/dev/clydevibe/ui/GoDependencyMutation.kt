package dev.clydevibe.ui

/** Produces a reviewable root go.mod diff using only a bounded private snapshot. */
internal object GoDependencyMutation {
    enum class Action { SET, REMOVE }
    data class Request(val module: String, val action: Action, val version: String?)

    private val modulePath = Regex("(?:[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?\\.)+[A-Za-z][A-Za-z0-9-]*(?:/[A-Za-z0-9._~+!-]+)*")
    private val version = Regex("v(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)(?:-[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?")

    fun validate(module: String, action: Action, requestedVersion: String?): Request? {
        if (module.length !in 1..512 || !modulePath.matches(module) || module.split('/').any { it == "." || it == ".." }) return null
        if (action == Action.SET && (requestedVersion == null || requestedVersion.length !in 1..128 || !version.matches(requestedVersion))) return null
        if (action == Action.SET && requestedVersion!!.substringBefore('+').substringAfter('-', "").split('.').any {
                it.length > 1 && it.all(Char::isDigit) && it.startsWith('0')
            }) return null
        if (action == Action.REMOVE && requestedVersion != null) return null
        return Request(module, action, requestedVersion)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.module, request.action, request.version) == request)
        val op = if (request.action == Action.SET) "-require=${request.module}@${request.version}" else "-droprequire=${request.module}"
        return """
            set -eu
            umask 077
            test -f go.mod && test ! -L go.mod || { echo 'Root go.mod must be a regular file.'; exit 1; }
            command -v go >/dev/null 2>&1 || { echo 'Go is required to parse go.mod locally.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/go.mod" "${'$'}tmp/b/go.mod" <<'CV_GO_SNAPSHOT'
            import os, stat, sys
            fd = os.open('go.mod', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > 262144:
                    raise SystemExit('go.mod must be a bounded regular file.')
                data = src.read(262145)
                after = os.fstat(src.fileno())
                if len(data) > 262144 or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('go.mod changed during inspection.')
            if not data or b'\x00' in data:
                raise SystemExit('Malformed go.mod.')
            for path in sys.argv[1:]:
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as out: out.write(data)
            CV_GO_SNAPSHOT
            cd "${'$'}tmp/b"
            export GOTOOLCHAIN=local GOPROXY=off GOSUMDB=off GOWORK=off GOENV=off GOFLAGS=
            go mod edit -json > "${'$'}tmp/before.json"
            python3 -I - "${'$'}tmp/before.json" '${request.module}' '${request.action.name}' <<'CV_GO_VALIDATE'
            import json, sys
            try:
                obj = json.load(open(sys.argv[1], encoding='utf-8'))
                module, action = sys.argv[2:]
                reqs = obj.get('Require') or []
                paths = [r.get('Path') for r in reqs]
                if len(paths) != len(set(paths)) or not isinstance(obj.get('Module', {}).get('Path'), str): raise ValueError()
                if action == 'SET' and paths.count(module) > 1: raise ValueError()
                if action == 'REMOVE' and module not in paths: raise ValueError()
            except (ValueError, TypeError, KeyError, OSError):
                raise SystemExit('Malformed, duplicate, unsupported or missing go.mod declaration.')
            CV_GO_VALIDATE
            go mod edit '${op}'
            test -f go.mod && test ! -L go.mod && test "${'$'}(wc -c < go.mod)" -le 262144 || exit 1
            go mod edit -json > "${'$'}tmp/after.json"
            python3 -I - "${'$'}tmp/before.json" "${'$'}tmp/after.json" '${request.module}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_GO_VERIFY'
            import json, sys
            before, after = [json.load(open(p, encoding='utf-8')) for p in sys.argv[1:3]]
            module, action, version = sys.argv[3:]
            def rows(obj): return {r['Path']: (r['Version'], bool(r.get('Indirect'))) for r in (obj.get('Require') or [])}
            a, b = rows(before), rows(after)
            if {k: v for k, v in before.items() if k != 'Require'} != {k: v for k, v in after.items() if k != 'Require'}:
                raise SystemExit('Unexpected non-requirement go.mod change.')
            expected = dict(a)
            if action == 'SET': expected[module] = (version, a.get(module, (None, False))[1])
            else: expected.pop(module, None)
            if b != expected or len(b) != len(after.get('Require') or []):
                raise SystemExit('go.mod edit did not produce exactly the requested requirement change.')
            if b == a:
                raise SystemExit('No semantic go.mod change is available.')
            CV_GO_VERIFY
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/go.mod b/go.mod > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
