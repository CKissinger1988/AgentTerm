package dev.clydevibe.ui

/** Produces a Git-reviewable manifest diff on a private copy only. */
internal object NpmDependencyMutation {
    val sections = listOf("dependencies", "devDependencies", "optionalDependencies", "peerDependencies")
    enum class Action { SET, REMOVE }
    data class Request(val section: String, val name: String, val action: Action, val version: String?)
    private val name = Regex("(?:@[A-Za-z0-9][A-Za-z0-9._-]*/)?[A-Za-z0-9][A-Za-z0-9._-]*")
    private val semver = Regex("(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)(?:-[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?")

    fun validate(section: String, packageName: String, action: Action, version: String?): Request? {
        if (section !in sections || packageName.length !in 1..214 || !name.matches(packageName)) return null
        if (action == Action.SET && (version == null || version.length !in 1..128 || !semver.matches(version))) return null
        if (action == Action.SET && version!!.substringBefore('+').substringAfter('-', "")
                .split('.').any { it.length > 1 && it.all(Char::isDigit) && it.startsWith('0') }) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(section, packageName, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.section, request.name, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -f package.json && test ! -L package.json || { echo 'Root package.json must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/package.json" "${'$'}tmp/b/package.json" '${request.section}' '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_MANIFEST_SNAPSHOT'
            import decimal, json, os, stat, sys
            fd = os.open("package.json", os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, "rb") as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > 262144:
                    raise SystemExit("Manifest must be a bounded regular file.")
                data = src.read(262145)
                after = os.fstat(src.fileno())
                if len(data) > 262144 or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit("Manifest changed during inspection.")
            def unique(pairs):
                result = {}
                for key, value in pairs:
                    if key in result:
                        raise ValueError("Duplicate key")
                    result[key] = value
                return result
            def invalid_constant(value):
                raise ValueError("Invalid JSON constant")
            try:
                manifest = json.loads(data.decode("utf-8"), object_pairs_hook=unique, parse_constant=invalid_constant)
                exact = json.loads(data.decode("utf-8"), object_pairs_hook=unique, parse_float=decimal.Decimal, parse_constant=invalid_constant)
                if not isinstance(manifest, dict):
                    raise ValueError("Expected object")
                section, name, action, version = sys.argv[3:]
                entries = manifest.get(section, {})
                if not isinstance(entries, dict) or any(not isinstance(v, str) for v in entries.values()):
                    raise ValueError("Unsupported dependency section")
                if action == "SET":
                    if entries.get(name) == version:
                        raise ValueError("No change")
                    manifest.setdefault(section, {})[name] = version
                    exact.setdefault(section, {})[name] = version
                else:
                    if name not in entries:
                        raise ValueError("Missing declaration")
                    del entries[name]
                    del exact[section][name]
                # Preserve all other JSON values; formatting is visible in the complete Git preview.
                rendered = (json.dumps(manifest, ensure_ascii=True, indent=2, allow_nan=False) + "\n").encode("utf-8")
                if json.loads(rendered, parse_float=decimal.Decimal) != exact or len(rendered) > 262144:
                    raise ValueError("Too large")
            except (ValueError, UnicodeError, RecursionError, OverflowError):
                raise SystemExit("Malformed, unsupported, unchanged or oversized manifest.")
            with open(sys.argv[1], "xb") as out:
                out.write(data)
            with open(sys.argv[2], "xb") as out:
                out.write(rendered)
            CV_MANIFEST_SNAPSHOT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/package.json b/package.json > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
