#!/usr/bin/env bash
cd "$(dirname "$0")/../.." || exit 1
python3 - <<'PY' || exit 1
import re, glob, sys, os

def declared(path):
    src = open(path).read()
    return set(re.findall(r'^\s*(?:private\s+)?(?:def|void|Map|String|List|boolean|int)\s+(\w+)\s*\(', src, re.M))

api = declared('vars/devSecOpsApi.groovy')
steps = declared('vars/devSecOpsSteps.groovy')
problems = []
for f in sorted(glob.glob('vars/*.groovy')):
    src = open(f).read()
    for m in re.finditer(r'\bdevSecOpsApi\.(\w+)\s*\(', src):
        if m.group(1) not in api:
            problems.append("%s:%d calls devSecOpsApi.%s() which is not declared" % (f, src[:m.start()].count('\n') + 1, m.group(1)))
    for m in re.finditer(r'\bdevSecOpsSteps\.(\w+)\s*\(', src):
        if m.group(1) not in steps:
            problems.append("%s:%d calls devSecOpsSteps.%s() which is not declared" % (f, src[:m.start()].count('\n') + 1, m.group(1)))
        if not re.match(r'\s*devSecOpsApi\b', src[m.end():].split(',')[0].split(')')[0]):
            problems.append("%s:%d calls devSecOpsSteps.%s() without passing devSecOpsApi, so the stage would "
                            "fill a second copy of the state and the report would stay empty"
                            % (f, src[:m.start()].count('\n') + 1, m.group(1)))

steps_src = open('vars/devSecOpsSteps.groovy').read()
for m in re.finditer(r'\bapi\.(\w+)\s*\(', steps_src):
    if m.group(1) not in api:
        problems.append("vars/devSecOpsSteps.groovy:%d calls api.%s() which devSecOpsApi does not declare"
                        % (steps_src[:m.start()].count('\n') + 1, m.group(1)))
steps_code = re.sub(r'(?m)//.*$', '', steps_src)
if re.search(r'\bdevSecOpsApi\b', steps_code):
    problems.append("vars/devSecOpsSteps.groovy reads the devSecOpsApi global: a vars script owns a private "
                    "binding, so that builds a second instance - take the instance as an argument instead")

monitor = 'Monitor source changes (download sources)'
build = 'Build artifact'
security = [monitor, build, 'Static analysis', 'Nexus delivery (Static analysis passed)']
pull = 'Download artifacts from Nexus Repo'
extended = [monitor, pull, 'Lower test region deployment', 'Dynamic analysis',
            'Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities', 'Higher test environment deployment']
expected = {
    'vars/devSecOpsPipeline.groovy': security + [s for s in extended[1:] if s != pull],
    'vars/devSecOpsSecurityPipeline.groovy': security,
    'vars/devSecOpsExtendedPipeline.groovy': extended,
    'vars/devSecOpsSASTScanningPipeline.groovy': [monitor, build, 'SAST - Static Application Security Tests - HCL AppScan'],
    'vars/devSecOpsNexusIqGoldenFixPipeline.groovy': [monitor, build, 'Dependencies scan (Nexus IQ)'],
}
for f, want in expected.items():
    got = re.findall(r"^\s+stage\('(.+?)'\)", open(f).read(), re.M)
    if got != want:
        problems.append("%s declares stages %s but should declare %s" % (f, got, want))

former_names = {'sendPortalReport': 'sendOneViewReport'}
api_src = open('vars/devSecOpsApi.groovy').read()
for old, new in sorted(former_names.items()):
    if new not in api:
        problems.append("vars/devSecOpsApi.groovy does not declare %s()" % new)
    if not re.search(r'^def %s\([^)]*\)\s*\{\s*(?:return\s+)?%s\(' % (old, new), api_src, re.M):
        problems.append("vars/devSecOpsApi.groovy must keep %s() as an alias that calls %s(), a custom Jenkinsfile may still call it" % (old, new))
groups = {
    'staticAnalysis': ['unitTests', 'dependenciesScan', 'sast', 'sonarQube'],
    'dynamicAnalysis': ['regressionTests', 'smokeTests', 'performanceTests', 'dast'],
}
for group, checks in groups.items():
    body = re.search(r'(?ms)^def %s\(.*?^}' % group, steps_src)
    text = body.group(0) if body else ''
    listed = re.findall(r'(?m)^\s+\(\w+\)\s*:\s*\{\s*(\w+)\(api', text)
    if listed != checks:
        problems.append("vars/devSecOpsSteps.groovy: %s must list each of %s once in its map of checks, found %s" % (group, checks, listed))
    if len(re.findall(r'\bMap checks\b', text)) != 1:
        problems.append("vars/devSecOpsSteps.groovy: %s must build one map of checks for both ways of running them" % group)
    for f in sorted(glob.glob('vars/devSecOps*Pipeline.groovy')):
        src = open(f).read()
        if len(re.findall(r'\bdevSecOpsSteps\.%s\(' % group, src)) > 1:
            problems.append("%s calls devSecOpsSteps.%s() more than once, so its stages would show twice" % (f, group))
        if re.search(r'\bdevSecOpsSteps\.%s\(' % group, src):
            for check in checks:
                if re.search(r'\bdevSecOpsSteps\.%s\(' % check, src):
                    problems.append("%s calls devSecOpsSteps.%s() next to devSecOpsSteps.%s(), which runs it already" % (f, check, group))

wiring = open('vars/devSecOpsApi.groovy').read()
for f in sorted(glob.glob('src/com/bbh/remediation/updater/*Updater.groovy')):
    name = os.path.basename(f)[:-7]
    if ('new %s()' % name) not in wiring:
        problems.append("vars/devSecOpsApi.groovy does not wire %s into the GoldenFix service" % name)

if problems:
    print("VARS API CHECK FAILED:")
    for p in problems:
        print("  " + p)
    sys.exit(1)
print("VARS API CHECK PASSED - shared methods resolve, former method names stay as aliases, the full pipeline equals security plus extended, without the Nexus download, and each check of the static and dynamic analysis is listed once")
PY
