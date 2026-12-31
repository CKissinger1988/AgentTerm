package dev.clydevibe.ui

/** Prepares a reviewable root pom.xml dependency change on a private snapshot. */
internal object MavenDependencyMutation {
    enum class Action { SET, REMOVE }
    data class Request(val groupId: String, val artifactId: String, val action: Action, val version: String?)

    private val coordinatePattern = Regex("[A-Za-z0-9_][A-Za-z0-9._-]{0,127}")
    private val versionPattern = Regex("[0-9][0-9A-Za-z._-]{0,63}")

    fun validate(groupId: String, artifactId: String, action: Action, version: String?): Request? {
        if (!coordinatePattern.matches(groupId) || !coordinatePattern.matches(artifactId)) return null
        if (action == Action.SET && (version == null || !versionPattern.matches(version))) return null
        if (action == Action.REMOVE && version != null) return null
        return Request(groupId, artifactId, action, version)
    }

    fun previewCommand(request: Request): String {
        require(validate(request.groupId, request.artifactId, request.action, request.version) == request)
        return """
            set -eu
            umask 077
            test -f pom.xml && test ! -L pom.xml || { echo 'Root pom.xml must be a regular file.'; exit 1; }
            tmp="${'$'}(mktemp -d)"
            trap 'rm -rf -- "${'$'}tmp"' EXIT
            mkdir "${'$'}tmp/a" "${'$'}tmp/b"
            python3 -I - "${'$'}tmp/a/pom.xml" "${'$'}tmp/b/pom.xml" '${request.groupId}' '${request.artifactId}' '${request.action.name}' '${request.version.orEmpty()}' <<'CV_MAVEN_EDIT'
            import os, re, stat, sys
            import xml.etree.ElementTree as ET
            LIMIT = 262144
            fd = os.open('pom.xml', os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
            with os.fdopen(fd, 'rb') as src:
                before = os.fstat(src.fileno())
                if not stat.S_ISREG(before.st_mode) or before.st_size > LIMIT:
                    raise SystemExit('pom.xml must be a bounded regular file.')
                data = src.read(LIMIT + 1)
                after = os.fstat(src.fileno())
                if len(data) > LIMIT or len(data) != before.st_size or (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
                    raise SystemExit('pom.xml changed during inspection.')
            try:
                text = data.decode('utf-8')
                if '\x00' in text: raise ValueError()
            except (UnicodeError, ValueError):
                raise SystemExit('Malformed pom.xml.')
            target_group, target_artifact, action, version = sys.argv[3:]
            upper = text.upper()
            if '<!DOCTYPE' in upper or '<!ENTITY' in upper or '<![CDATA[' in upper:
                raise SystemExit('DOCTYPE, entity and CDATA content are unsupported for reviewed Maven edits.')
            token_re = re.compile(r'<!--.*?-->|<\?.*?\?>|<[^<>]+>', re.S)
            tag_re = re.compile(r'^<\s*(/?)\s*([A-Za-z_][A-Za-z0-9_.:-]*)(.*?)(/?)\s*>$', re.S)
            tokens, pos = [], 0
            for match in token_re.finditer(text):
                if '<' in text[pos:match.start()]:
                    raise SystemExit('Malformed XML markup.')
                raw = match.group(0)
                pos = match.end()
                if raw.startswith('<!--') or raw.startswith('<?'):
                    continue
                hit = tag_re.match(raw)
                if not hit:
                    raise SystemExit('Unsupported XML tag syntax.')
                if hit.group(1) and hit.group(4):
                    raise SystemExit('Malformed XML closing tag.')
                name = hit.group(2)
                if hit.group(1):
                    tokens.append((name, 'close', match.start(), match.end(), raw))
                elif hit.group(4):
                    tokens.append((name, 'self', match.start(), match.end(), raw))
                else:
                    tokens.append((name, 'open', match.start(), match.end(), raw))
            if '<' in text[pos:]:
                raise SystemExit('Malformed XML markup.')
            stack, dependencies = [], []
            root_dependencies = None
            current = None
            capture = None
            def fail(message):
                raise SystemExit(message)
            for name, kind, start, end, raw in tokens:
                if kind == 'open':
                    path = [entry[0] for entry in stack]
                    if name == 'dependency' and path == ['project', 'dependencies']:
                        if current is not None: fail('Nested dependency blocks are unsupported.')
                        current = {'start': start, 'end': None, 'groupId': None, 'artifactId': None, 'version': None}
                    elif name == 'dependencies' and path == ['project']:
                        if root_dependencies is not None: fail('Duplicate root dependencies section.')
                        root_dependencies = {'open_end': end, 'close_start': None, 'close_end': None}
                    if current is not None:
                        if capture is not None: fail('Nested elements in dependency coordinates are unsupported.')
                        if len(stack) == 3 and name in ('groupId', 'artifactId', 'version'):
                            if current[name] is not None: fail('Duplicate dependency coordinate element.')
                            capture = (name, end, start)
                    stack.append((name, start))
                elif kind == 'self':
                    path = [entry[0] for entry in stack]
                    if name in ('groupId', 'artifactId', 'version') and path == ['project', 'dependencies', 'dependency']:
                        fail('Empty dependency coordinate element is unsupported.')
                    if name == 'dependency' and path == ['project', 'dependencies']:
                        fail('Empty dependency element is unsupported.')
                    if name == 'dependencies' and path == ['project']:
                        if root_dependencies is not None: fail('Duplicate root dependencies section.')
                        root_dependencies = {'open_end': end, 'close_start': start, 'close_end': end, 'empty': True}
                else:
                    if not stack or stack[-1][0] != name:
                        fail('Malformed XML element nesting.')
                    if capture is not None and capture[0] == name and len(stack) == 4:
                        if start < capture[1]: fail('Malformed dependency coordinate.')
                        value = text[capture[1]:start]
                        if '<' in value or '&' in value or '>' in value:
                            fail('Dependency coordinate text is unsupported.')
                        current[name] = value.strip()
                        if name == 'version': current['version_span'] = (capture[1], start)
                        capture = None
                    stack.pop()
                    if name == 'dependencies' and len(stack) == 1 and stack[0][0] == 'project':
                        if root_dependencies is not None and root_dependencies['close_start'] is not None:
                            fail('Duplicate root dependencies section.')
                        if root_dependencies is None: fail('Malformed root dependencies section.')
                        root_dependencies['close_start'] = start
                        root_dependencies['close_end'] = end
                    if name == 'dependency' and len(stack) == 2 and stack[0][0] == 'project' and stack[1][0] == 'dependencies':
                        if current is None or capture is not None: fail('Malformed dependency block.')
                        current['end'] = end
                        if not current['groupId'] or not current['artifactId']:
                            fail('Dependency is missing groupId or artifactId.')
                        dependencies.append(current)
                        current = None
            if stack or current is not None:
                fail('Unclosed XML elements.')
            if not tokens or tokens[0][0] != 'project':
                fail('Root element must be project.')
            if root_dependencies is not None and root_dependencies['close_start'] is None:
                fail('Malformed root dependencies section.')
            seen, matches = set(), []
            for record in dependencies:
                if record['version'] is not None and not re.fullmatch(r'[0-9][0-9A-Za-z._-]{0,63}', record['version']):
                    if record['groupId'] == target_group and record['artifactId'] == target_artifact:
                        fail('Unsupported matching dependency version value.')
                key = (record['groupId'], record['artifactId'])
                if key in seen: fail('Duplicate dependency coordinates.')
                seen.add(key)
                if key == (target_group, target_artifact):
                    matches.append(record)
            if len(matches) > 1:
                fail('Duplicate matching dependency.')
            rendered = None
            if action == 'SET':
                if matches:
                    record = matches[0]
                    if record['version'] is None: fail('Matching dependency has no explicit version.')
                    if record['version'] == version: fail('No change.')
                    if 'version_span' not in record: fail('Matching dependency version element is unsupported.')
                    start, end = record['version_span']
                    existing = text[start:end]
                    leading = existing[:len(existing) - len(existing.lstrip())]
                    trailing = existing[len(existing.rstrip()):]
                    rendered = text[:start] + leading + version + trailing + text[end:]
                else:
                    if root_dependencies is None: fail('Root dependencies section is required to add a dependency.')
                    if root_dependencies.get('empty'): fail('Self-closing root dependencies sections are unsupported for reviewed additions.')
                    close = root_dependencies['close_start']
                    line_start = text.rfind('\n', 0, close) + 1
                    if text[line_start:close].strip():
                        fail('Closing dependencies tag shares a line with other content.')
                    closing_indent = text[line_start:close]
                    child_indent = None
                    for record in dependencies:
                        dep_line_start = text.rfind('\n', 0, record['start']) + 1
                        if not text[dep_line_start:record['start']].strip():
                            child_indent = text[dep_line_start:record['start']]
                            break
                    if child_indent is None:
                        child_indent = closing_indent + '    '
                    inner_indent = child_indent + '    '
                    newline = '\r\n' if '\r\n' in text else '\n'
                    block = (child_indent + '<dependency>' + newline +
                        inner_indent + '<groupId>' + target_group + '</groupId>' + newline +
                        inner_indent + '<artifactId>' + target_artifact + '</artifactId>' + newline +
                        inner_indent + '<version>' + version + '</version>' + newline +
                        child_indent + '</dependency>' + newline)
                    rendered = text[:line_start] + block + text[line_start:]
            else:
                if not matches: fail('Missing dependency declaration.')
                record = matches[0]
                line_start = text.rfind('\n', 0, record['start']) + 1
                line_end = text.find('\n', record['end'])
                if line_end < 0: line_end = len(text)
                else: line_end += 1
                if text[line_start:record['start']].strip() or text[record['end']:line_end].strip():
                    fail('Dependency block shares a line with other content and cannot be removed safely.')
                rendered = text[:line_start] + text[line_end:]
            if rendered is None or rendered == text: fail('No change.')
            try:
                expected = ET.fromstring(text)
                actual = ET.fromstring(rendered)
                namespace = expected.tag.removesuffix('project') if expected.tag.endswith('}project') else ''
                if namespace not in ('', '{http://maven.apache.org/POM/4.0.0}') or expected.tag != namespace + 'project':
                    fail('Unsupported Maven project namespace.')
                dep_sections = expected.findall(namespace + 'dependencies')
                if len(dep_sections) != 1:
                    fail('Expected exactly one root Maven dependencies section.')
                deps = dep_sections[0]
                candidates = [dep for dep in deps.findall(namespace + 'dependency')
                    if (dep.findtext(namespace + 'groupId') or '').strip() == target_group
                    and (dep.findtext(namespace + 'artifactId') or '').strip() == target_artifact]
                if len(candidates) > 1: fail('Duplicate matching Maven dependency.')
                if action == 'SET':
                    if candidates:
                        versions = candidates[0].findall(namespace + 'version')
                        if len(versions) != 1: fail('Matching dependency must have one explicit Maven version.')
                        versions[0].text = version
                    else:
                        dep = ET.SubElement(deps, namespace + 'dependency')
                        ET.SubElement(dep, namespace + 'groupId').text = target_group
                        ET.SubElement(dep, namespace + 'artifactId').text = target_artifact
                        ET.SubElement(dep, namespace + 'version').text = version
                else:
                    if len(candidates) != 1: fail('Missing Maven dependency declaration.')
                    deps.remove(candidates[0])
                def structure(node):
                    return (node.tag, sorted(node.attrib.items()), (node.text or '').strip(),
                        tuple(structure(child) for child in node), (node.tail or '').strip())
                if structure(expected) != structure(actual):
                    fail('Dependency edit would change unrelated XML elements.')
            except (ET.ParseError, RecursionError):
                fail('Rendered or original pom.xml is not well-formed.')
            out = rendered.encode('utf-8')
            if len(out) > LIMIT: fail('pom.xml is oversized.')
            for path, content in ((sys.argv[1], data), (sys.argv[2], out)):
                fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
                with os.fdopen(fd, 'wb') as dest: dest.write(content)
            CV_MAVEN_EDIT
            cd "${'$'}tmp"
            code=0
            git --no-pager diff --no-index --no-prefix --no-ext-diff --no-textconv --no-color --no-renames -- a/pom.xml b/pom.xml > diff.txt || code=${'$'}?
            if test "${'$'}code" -eq 0; then echo 'No manifest change available.'; exit 1; fi
            test "${'$'}code" -eq 1 || exit 1
            test "${'$'}(wc -c < diff.txt)" -le ${ReviewedRepairPatch.MAX_CHARS} || { echo 'Diff too large for reviewed repair.'; exit 1; }
            cat diff.txt
        """.trimIndent()
    }
}
