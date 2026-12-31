package dev.clydevibe.ui

/** Produces a Git-reviewable root composer.json dependency change on a private copy only. */
internal object ComposerDependencyMutation {
    val sections = listOf("require", "require-dev")
    enum class Action { SET, REMOVE }
    data class Request(val section: String, val name: String, val action: Action, val version: String?)

    private val namePattern = Regex("[a-z0-9](?:[a-z0-9_.-]{0,98}[a-z0-9])?/[a-z0-9](?:[a-z0-9_.-]{0,98}[a-z0-9])?")
    private val versionPattern = Regex("v?(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)(?:-[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?")

    /** Plain exact version: optional v, three numeric parts, optional pre-release/build tags. */
    fun validVersion(version: String): Boolean {
        if (version.length !in 1..64 || !versionPattern.matches(version)) return false
        val prerelease = version.removePrefix("v").substringBefore('+').substringAfter('-', "")
        return prerelease.split('.').none { part ->
            part.length > 1 && part.startsWith("0") && part.all(Char::isDigit)
        }
    }

    fun validate(section: String, name: String, action: Action, version: String?): Request? {
        if (section !in sections || !namePattern.matches(name)) return null
        if (action == Action.SET && (version == null || !validVersion(version))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(section, name, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.section, request.name, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -f composer.json && test ! -L composer.json || { echo 'Root composer.json must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/composer.json" "${'$'}tmp/b/composer.json" '${request.section}' '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_COMPOSER_SNAPSHOT'
            import decimal, json, os, re, stat, sys
            fd = os.open('composer.json', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > 262144:
                    raise SystemExit('Manifest must be a bounded regular file.')
                data = src.read(262145)
                after = os.fstat(src.fileno())
                if len(data) > 262144 or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('Manifest changed during inspection.')
            def unique(pairs):
                result = {}
                for key, value in pairs:
                    if key in result:
                        raise ValueError('Duplicate key')
                    result[key] = value
                return result
            def invalid_constant(value):
                raise ValueError('Invalid JSON constant')
            try:
                manifest = json.loads(data.decode('utf-8'), object_pairs_hook=unique, parse_constant=invalid_constant)
                exact = json.loads(data.decode('utf-8'), object_pairs_hook=unique, parse_float=decimal.Decimal, parse_constant=invalid_constant)
                if not isinstance(manifest, dict):
                    raise ValueError('Expected object')
                section, name, action, version = sys.argv[3:]
                entries = manifest.get(section, {})
                if not isinstance(entries, dict) or any(not isinstance(v, str) for v in entries.values()):
                    raise ValueError('Unsupported dependency section')
                if action == 'SET':
                    if entries.get(name) == version:
                        raise ValueError('No change')
                    if name in entries:
                        exact_version = re.compile(r'v?(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?')
                        existing = entries[name]
                        prerelease = existing.removeprefix('v').split('+', 1)[0].partition('-')[2]
                        if not exact_version.fullmatch(existing) or any(len(p) > 1 and p.startswith('0') and p.isdigit() for p in prerelease.split('.')):
                            raise ValueError('Unsupported matching requirement')
                    manifest.setdefault(section, {})[name] = version
                    exact.setdefault(section, {})[name] = version
                else:
                    if name not in entries:
                        raise ValueError('Missing declaration')
                    del entries[name]
                    del exact[section][name]
                rendered = (json.dumps(manifest, ensure_ascii=True, indent=2, allow_nan=False) + '\n').encode('utf-8')
                if json.loads(rendered, parse_float=decimal.Decimal) != exact or len(rendered) > 262144:
                    raise ValueError('Too large')
            except (ValueError, UnicodeError, RecursionError, OverflowError):
                raise SystemExit('Malformed, unsupported, unchanged or oversized manifest.')
            with open(sys.argv[1], 'xb') as out:
                out.write(data)
            with open(sys.argv[2], 'xb') as out:
                out.write(rendered)
            CV_COMPOSER_SNAPSHOT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/composer.json b/composer.json > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
