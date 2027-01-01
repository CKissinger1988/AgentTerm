package dev.clydevibe.ui

/** Prepares a reviewable root csproj PackageReference change on a private snapshot. */
internal object NuGetDependencyMutation {
    const val MANIFEST = "*.csproj"
    enum class Action { SET, REMOVE }
    data class Request(val name: String, val action: Action, val version: String?)

    private val namePattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
    private val versionPattern = Regex("(?:0|[1-9][0-9]*)(?:\\.[0-9A-Za-z-]+)*(?:\\+[0-9A-Za-z.-]+)?")
    private val csprojName = Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.csproj")

    fun validate(name: String, action: Action, version: String?): Request? {
        if (!namePattern.matches(name)) return null
        if (action == Action.SET && (version == null || version.length !in 1..64 || !versionPattern.matches(version))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(name, action, version)
    }

    fun acceptsPatchPath(path: String): Boolean = csprojName.matches(path)

    fun previewCommand(request: Request): String {
        require(validate(request.name, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test ! -e Directory.Packages.props && test ! -L Directory.Packages.props || { echo 'Central package management is unsupported.'; exit 1; }
            count=0
            csproj=
            for candidate in *.csproj; do
              test -e "${'$'}candidate" || continue
              test -f "${'$'}candidate" && test ! -L "${'$'}candidate" || { echo 'Root csproj must be a regular file.'; exit 1; }
              case "${'$'}candidate" in
                *[!A-Za-z0-9._-]*) echo 'Root csproj name is unsupported.'; exit 1 ;;
              esac
              count=${'$'}((count + 1))
              csproj="${'$'}candidate"
            done
            test "${'$'}count" -eq 1 || { echo 'Expected exactly one root csproj.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/${'$'}csproj" "${'$'}tmp/b/${'$'}csproj" "${'$'}csproj" '${request.name}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_NUGET_EDIT'
            import os, re, stat, sys
            import xml.etree.ElementTree as ET
            LIMIT = 262144
            source_name = sys.argv[3]
            fd = os.open(source_name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('csproj must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('csproj changed during inspection.')
            try:
                text = data.decode('utf-8-sig')
                if '\x00' in text:
                    raise ValueError()
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed csproj.')
            target, action, version = sys.argv[4:]
            upper = text.upper()
            if '<!DOCTYPE' in upper or '<!ENTITY' in upper or '<![CDATA[' in upper:
                raise SystemExit('DOCTYPE, entity and CDATA content are unsupported.')
            exact = re.compile(r'(?:0|[1-9][0-9]*)(?:\.[0-9A-Za-z-]+)*(?:\+[0-9A-Za-z.-]+)?')
            allowed = {'Include', 'Version', 'Condition', 'PrivateAssets', 'IncludeAssets', 'ExcludeAssets', 'GeneratePathProperty', 'Aliases'}
            token_re = re.compile(r'<!--.*?-->|<\?.*?\?>|<[^<>]+>', re.S)
            tag_re = re.compile(r'^<\s*(/?)\s*([A-Za-z_][A-Za-z0-9_.:-]*)(.*?)(/?)\s*>$', re.S)
            attr_re = re.compile(r'''([A-Za-z_][A-Za-z0-9_.:-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')''')
            tokens, pos = [], 0
            for match in token_re.finditer(text):
                if '<' in text[pos:match.start()]:
                    raise SystemExit('Malformed XML markup.')
                raw = match.group(0)
                pos = match.end()
                if raw.startswith('<!--') or raw.startswith('<?'):
                    continue
                hit = tag_re.match(raw)
                if not hit or (hit.group(1) and hit.group(4)):
                    raise SystemExit('Unsupported XML tag syntax.')
                kind = 'close' if hit.group(1) else 'self' if hit.group(4) else 'open'
                tokens.append((hit.group(2), kind, match.start(), match.end(), raw))
            if '<' in text[pos:] or not tokens or tokens[0][0] != 'Project':
                raise SystemExit('Malformed csproj.')

            def attrs_of(raw):
                body = raw[1:-1].strip().rstrip('/').strip()
                rest = body.split(None, 1)[1] if ' ' in body or '\n' in body or '\t' in body else ''
                found = {}
                consumed = 0
                for match in attr_re.finditer(rest):
                    if rest[consumed:match.start()].strip():
                        raise SystemExit('Unsupported PackageReference syntax.')
                    key = match.group(1)
                    if key not in allowed or key in found:
                        raise SystemExit('Unsupported PackageReference attribute.')
                    found[key] = match.group(2) if match.group(2) is not None else match.group(3)
                    consumed = match.end()
                if rest[consumed:].strip():
                    raise SystemExit('Unsupported PackageReference syntax.')
                if 'Include' not in found:
                    raise SystemExit('PackageReference missing Include.')
                return found

            stack = []
            refs = []
            current = None
            capture = None
            item_group = None
            for name, kind, start, end, raw in tokens:
                if kind == 'open':
                    if name == 'ItemGroup' and stack == ['Project']:
                        item_group = {'start': start, 'end': None, 'conditioned': 'Condition' in raw, 'close': None}
                    if name == 'PackageReference':
                        if stack != ['Project', 'ItemGroup'] or current is not None:
                            raise SystemExit('PackageReference outside ItemGroup.')
                        current = {'start': start, 'end': None, 'attrs': attrs_of(raw), 'version_span': None, 'child_version': None, 'conditioned_group': item_group['conditioned'] if item_group else True, 'self': False}
                    elif current is not None:
                        if name != 'Version' or stack[-1] != 'PackageReference' or capture is not None or current['child_version'] is not None or 'Version' in current['attrs']:
                            raise SystemExit('Unsupported PackageReference child.')
                        capture = end
                    stack.append(name)
                elif kind == 'self':
                    if name == 'PackageReference':
                        if stack != ['Project', 'ItemGroup'] or current is not None:
                            raise SystemExit('PackageReference outside ItemGroup.')
                        refs.append({'start': start, 'end': end, 'attrs': attrs_of(raw), 'version_span': None, 'child_version': None, 'conditioned_group': item_group['conditioned'] if item_group else True, 'self': True, 'raw': raw})
                    elif current is not None:
                        raise SystemExit('Unsupported PackageReference child.')
                    if name == 'ItemGroup' and stack == ['Project']:
                        item_group = None
                else:
                    if not stack or stack[-1] != name:
                        raise SystemExit('Malformed XML nesting.')
                    if name == 'Version' and capture is not None and current is not None:
                        value = text[capture:start]
                        if '<' in value or '&' in value:
                            raise SystemExit('Unsupported PackageReference version.')
                        current['child_version'] = value.strip()
                        current['version_span'] = (capture, start)
                        capture = None
                    stack.pop()
                    if name == 'PackageReference' and current is not None:
                        current['end'] = end
                        current['raw'] = text[current['start']:end]
                        refs.append(current)
                        current = None
                    if name == 'ItemGroup' and stack == ['Project']:
                        if item_group is not None:
                            item_group['end'] = end
                            item_group['close'] = start
                        item_group = None
            if stack or current is not None or capture is not None:
                raise SystemExit('Unclosed XML elements.')

            matches = []
            for ref in refs:
                include = ref['attrs']['Include'].strip()
                if include.lower() == target.lower():
                    matches.append(ref)
            if len(matches) > 1:
                raise SystemExit('Duplicate matching PackageReference.')

            def declared_version(ref):
                if 'Condition' in ref['attrs'] or ref['conditioned_group']:
                    raise SystemExit('Conditioned PackageReference requires manual review.')
                value = ref['attrs'].get('Version', ref['child_version'])
                if value is None or not exact.fullmatch(value.strip()):
                    raise SystemExit('Unsupported matching PackageReference version.')
                return value.strip()

            rendered = None
            if action == 'SET':
                if matches:
                    ref = matches[0]
                    current_version = declared_version(ref)
                    if current_version == version:
                        raise SystemExit('No change.')
                    if 'Version' in ref['attrs']:
                        raw = ref['raw']
                        pattern = re.compile(r'''(Version\s*=\s*)(["'])([^"']*)\2''')
                        hit = pattern.search(raw)
                        if not hit or hit.group(3).strip() != current_version:
                            raise SystemExit('Unsupported matching PackageReference version.')
                        updated = raw[:hit.start(3)] + version + raw[hit.end(3):]
                        rendered = text[:ref['start']] + updated + text[ref['end']:]
                    else:
                        start, end = ref['version_span']
                        existing = text[start:end]
                        leading = existing[:len(existing) - len(existing.lstrip())]
                        trailing = existing[len(existing.rstrip()):]
                        rendered = text[:start] + leading + version + trailing + text[end:]
                else:
                    newline = '\r\n' if '\r\n' in text else '\n'
                    insert_at = None
                    indent = '    '
                    for ref in refs:
                        if not ref['conditioned_group'] and 'Condition' not in ref['attrs']:
                            line_start = text.rfind('\n', 0, ref['start']) + 1
                            if not text[line_start:ref['start']].strip():
                                insert_at = line_start
                                indent = text[line_start:ref['start']]
                                break
                    block = indent + '<PackageReference Include="' + target + '" Version="' + version + '" />' + newline
                    if insert_at is None:
                        close = text.rfind('</Project>')
                        if close < 0:
                            raise SystemExit('Missing Project root element.')
                        line_start = text.rfind('\n', 0, close) + 1
                        block = '  <ItemGroup>' + newline + block + '  </ItemGroup>' + newline
                        rendered = text[:line_start] + block + text[line_start:]
                    else:
                        rendered = text[:insert_at] + block + text[insert_at:]
            else:
                if not matches:
                    raise SystemExit('Missing PackageReference declaration.')
                ref = matches[0]
                declared_version(ref)
                line_start = text.rfind('\n', 0, ref['start']) + 1
                line_end = text.find('\n', ref['end'])
                line_end = len(text) if line_end < 0 else line_end + 1
                if text[line_start:ref['start']].strip() or text[ref['end']:line_end].strip():
                    raise SystemExit('PackageReference shares a line with other content.')
                rendered = text[:line_start] + text[line_end:]
            if rendered is None or rendered == text:
                raise SystemExit('No change.')
            try:
                original = ET.fromstring(text)
                updated = ET.fromstring(rendered)
            except ET.ParseError:
                raise SystemExit('Rendered or original csproj is not well-formed.')
            def packages(root):
                found = []
                for node in root.iter('PackageReference'):
                    found.append((node.attrib.get('Include'), node.attrib.get('Version'), (node.findtext('Version') or '').strip() or None, tuple(sorted((k, v) for k, v in node.attrib.items() if k != 'Version'))))
                return found
            before_pkgs = packages(original)
            after_pkgs = packages(updated)
            if action == 'SET' and matches:
                if len(before_pkgs) != len(after_pkgs):
                    raise SystemExit('PackageReference edit changed unrelated entries.')
            elif action == 'SET':
                if len(after_pkgs) != len(before_pkgs) + 1:
                    raise SystemExit('PackageReference edit changed unrelated entries.')
            else:
                if len(after_pkgs) != len(before_pkgs) - 1:
                    raise SystemExit('PackageReference edit changed unrelated entries.')
            out = rendered.encode('utf-8')
            if data.startswith(b'\xef\xbb\xbf'):
                out = b'\xef\xbb\xbf' + out
            if len(out) > LIMIT:
                raise SystemExit('csproj is oversized.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], out)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest:
                    dest.write(content)
            CV_NUGET_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- "a/${'$'}csproj" "b/${'$'}csproj" > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
