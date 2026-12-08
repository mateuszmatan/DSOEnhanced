#!/usr/bin/env bash
cd "$(dirname "$0")/../.." || exit 1
python3 - <<'PY' || exit 1
import ast, glob, io, re, sys, tokenize

def code_only(text):
    out = []
    i, n = 0, len(text)
    while i < n:
        if text.startswith('"""', i) or text.startswith("'''", i):
            quote = text[i:i + 3]
            end = text.find(quote, i + 3)
            end = n if end < 0 else end + 3
            out.append('\n' * text.count('\n', i, end))
            i = end
            continue
        ch = text[i]
        if ch in '"\'':
            j = i + 1
            while j < n and text[j] != ch and text[j] != '\n':
                j += 2 if text[j] == '\\' else 1
            i = j + 1
            out.append('""')
            continue
        out.append(ch)
        i += 1
    return ''.join(out)

def files(*patterns):
    found = []
    for pattern in patterns:
        found += [f for f in sorted(glob.glob(pattern, recursive=True)) if not f.startswith('test/fixtures/')]
    return found

problems = []

def problem(f, number, text):
    problems.append("%s:%d %s" % (f, number, text.strip()[:100]))

def groovy(f):
    for number, line in enumerate(code_only(open(f).read()).split('\n'), 1):
        stripped = line.strip()
        if stripped.startswith('//') or stripped.startswith('/*') or stripped.startswith('*/') or ' // ' in line:
            problem(f, number, stripped)

def held_script(f):
    for number, line in enumerate(open(f).read().split('\n'), 1):
        stripped = line.strip()
        if stripped.startswith('#') and not stripped.startswith('#!'):
            problem(f, number, stripped)

def python(f, text, first):
    if '__doc__' not in text:
        for node in ast.walk(ast.parse(text)):
            if isinstance(node, (ast.Module, ast.FunctionDef, ast.AsyncFunctionDef, ast.ClassDef)) and node.body:
                head = node.body[0]
                if isinstance(head, ast.Expr) and isinstance(getattr(head, 'value', None), ast.Constant) and isinstance(head.value.value, str):
                    problem(f, first + head.lineno - 1, text.split('\n')[head.lineno - 1])
    for token in tokenize.generate_tokens(io.StringIO(text).readline):
        if token.type == tokenize.COMMENT and not (first == 1 and token.start[0] == 1 and token.string.startswith('#!')):
            problem(f, first + token.start[0] - 1, token.string)

def shell(f):
    lines = open(f).read().split('\n')
    number = 0
    while number < len(lines):
        line = lines[number]
        number += 1
        bare = re.sub(r"'[^']*'|\"(?:\\.|[^\"\\])*\"", '""', line)
        if (number > 1 or not line.startswith('#!')) and re.search(r'(^|[\s;])#', bare):
            problem(f, number, line)
        start = re.search(r"(?<!<)<<(?!<)-?\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\1", line)
        if start and '((' not in line:
            first = number + 1
            body = []
            while number < len(lines) and lines[number].strip() != start.group(2):
                body.append(lines[number])
                number += 1
            number += 1
            if 'python3' in line:
                python(f, '\n'.join(body) + '\n', first)

for f in files('src/**/*.groovy', 'vars/*.groovy', 'ci/Jenkinsfile', 'test/**/*.groovy', 'examples/**/Jenkinsfile',
               'Jenkinsfile.template', '*.gradle', 'resources/**/*.gradle'):
    groovy(f)
for f in files('src/**/*.groovy', 'vars/*.groovy'):
    held_script(f)
for f in files('ci/*.sh', 'test/**/*.sh', 'tools/*.sh'):
    shell(f)
for f in files('ci/*.py', 'tools/*.py'):
    python(f, open(f).read(), 1)

if problems:
    print("NO-COMMENTS CHECK FAILED - comments or commented-out code found:")
    for p in problems:
        print("  " + p)
    sys.exit(1)
print("NO-COMMENTS CHECK PASSED - no comments and no commented-out code in the Groovy code, the shell scripts, the Python tools and the scripts that the library holds as text")
PY
