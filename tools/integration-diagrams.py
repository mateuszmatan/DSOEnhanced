#!/usr/bin/env python3
import html
import re
import sys
from pathlib import Path

CW, CH, GAP = 150, 88, 26
LM, RM = 40, 40
COLS = 7
W = LM + COLS * CW + (COLS - 1) * GAP + RM
ROW_GAP = 58
FONT = "Segoe UI, Helvetica, Arial, sans-serif"
MONO = "Consolas, Menlo, DejaVu Sans Mono, monospace"

KINDS = {
    'required': dict(fill='#0a2540', stroke='#0a2540', text='#ffffff', sub='#bfdbfe', tag='#7dd3fc', dash=''),
    'optional': dict(fill='#e0f2fe', stroke='#2563eb', text='#0f172a', sub='#1e3a8a', tag='#1d4ed8', dash=''),
    'team': dict(fill='#f8fafc', stroke='#64748b', text='#334155', sub='#475569', tag='#64748b', dash='6 4'),
    'place': dict(fill='#ecfdf5', stroke='#059669', text='#064e3b', sub='#047857', tag='#047857', dash=''),
    'gate': dict(fill='#fff7ed', stroke='#ea580c', text='#7c2d12', sub='#9a3412', tag='#c2410c', dash=''),
    'actor': dict(fill='#ffffff', stroke='#0f172a', text='#0f172a', sub='#475569', tag='#475569', dash=''),
    'result': dict(fill='#f8fafc', stroke='#94a3b8', text='#0f172a', sub='#475569', tag='#475569', dash=''),
}
LEGEND = [
    ('required', 'DevSecOps call that is required: without it the pipeline does not work or the release gate stays closed'),
    ('optional', 'DevSecOps call that runs when it is configured, ticked or allowed by the release gate'),
    ('team', 'Stage of the team: the library does not run it and does not judge it'),
    ('gate', 'Release gate: every stage green and no scanner above the policy'),
    ('place', 'Where the artifact is'),
]


def esc(text):
    return html.escape(str(text), quote=True)


def wrap(text, limit):
    lines, line = [], ''
    for word in str(text).split(' '):
        if line and len(line) + 1 + len(word) > limit:
            lines.append(line)
            line = word
        else:
            line = (line + ' ' + word).strip()
    if line:
        lines.append(line)
    return lines


def wrap_call(text, limit):
    if len(text) <= limit:
        return [text]
    parts = re.findall(r'[A-Za-z][a-z0-9.]*|[^A-Za-z]+', text)
    lines, line = [], ''
    for part in parts:
        if line and len(line) + len(part) > limit:
            lines.append(line)
            line = part
        else:
            line += part
    if line:
        lines.append(line)
    return lines


class Diagram:
    def __init__(self, title, subtitle):
        self.items = []
        self.y = 0
        self.title = title
        self.subtitle = subtitle
        self.kinds_used = []
        self.y = 92

    def col_x(self, col):
        return LM + col * (CW + GAP)

    def add(self, text):
        self.items.append(text)

    def use(self, kind):
        if kind not in self.kinds_used:
            self.kinds_used.append(kind)

    def box(self, x, y, w, h, kind, title, call='', tag=''):
        k = KINDS[kind]
        self.use(kind)
        dash = f' stroke-dasharray="{k["dash"]}"' if k['dash'] else ''
        radius = 22 if kind == 'place' else 8
        self.add(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{radius}" fill="{k["fill"]}" stroke="{k["stroke"]}" stroke-width="1.6"{dash}/>')
        cx = x + w / 2
        per_line = max(10, int((w - 14) / 6.6))
        title_lines = wrap(title, per_line)
        call_size = 9.8
        if call:
            call_size = max(8.4, min(9.8, (w - 10) / (len(call) * 0.6)))
        fits = call and (w - 10) / (len(call) * 0.6) >= 8.4
        call_lines = ([call] if fits else wrap_call(call, max(10, int((w - 10) / (call_size * 0.6))))) if call else []
        tag_lines = wrap(tag.upper(), max(10, int((w - 12) / 6.3))) if tag else []
        rows = len(tag_lines) * 11 + (3 if tag_lines else 0) + len(title_lines) * 15 + len(call_lines) * 12.5 + (4 if call_lines else 0)
        ty = y + (h - rows) / 2 + 10
        for line in tag_lines:
            self.add(f'<text x="{cx}" y="{ty}" text-anchor="middle" font-family="{FONT}" font-size="8.6" font-weight="700" letter-spacing="0.6" fill="{k["tag"]}">{esc(line)}</text>')
            ty += 11
        ty += 3 if tag_lines else 0
        for line in title_lines:
            self.add(f'<text x="{cx}" y="{ty}" text-anchor="middle" font-family="{FONT}" font-size="12.2" font-weight="600" fill="{k["text"]}">{esc(line)}</text>')
            ty += 15
        ty += 3 if call_lines else 0
        for line in call_lines:
            self.add(f'<text x="{cx}" y="{ty}" text-anchor="middle" font-family="{MONO}" font-size="{call_size:.1f}" fill="{k["sub"]}">{esc(line)}</text>')
            ty += 12.5

    def arrow(self, points, dashed=False, label='', label_at=None):
        path = 'M ' + ' L '.join(f'{x:.1f} {y:.1f}' for x, y in points)
        dash = ' stroke-dasharray="5 4"' if dashed else ''
        self.add(f'<path d="{path}" fill="none" stroke="#334155" stroke-width="1.5"{dash} marker-end="url(#arrow)"/>')
        if label:
            lx, ly = label_at if label_at else ((points[0][0] + points[-1][0]) / 2, points[0][1] - 6)
            self.add(f'<text x="{lx}" y="{ly}" text-anchor="middle" font-family="{FONT}" font-size="10" fill="#475569">{esc(label)}</text>')

    def frame(self, x, y, w, h, label, note=''):
        self.add(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="10" fill="#f1f5f9" stroke="#94a3b8" stroke-width="1.2" stroke-dasharray="3 3"/>')
        self.add(f'<text x="{x + 10}" y="{y + 15}" font-family="{FONT}" font-size="11" font-weight="700" fill="#334155">{esc(label)}</text>')
        if note:
            self.add(f'<text x="{x + w - 10}" y="{y + 15}" text-anchor="end" font-family="{FONT}" font-size="10" fill="#475569">{esc(note)}</text>')

    def heading(self, text, y=None):
        y = self.y if y is None else y
        self.add(f'<text x="{LM}" y="{y}" font-family="{FONT}" font-size="12.5" font-weight="700" fill="#0f172a" letter-spacing="0.3">{esc(text.upper())}</text>')
        self.y = y + 14

    def text(self, lines, size=11.5, color='#334155', mono_parts=True):
        for line in lines:
            self.add(f'<text x="{LM}" y="{self.y + 4}" font-family="{FONT}" font-size="{size}" fill="{color}">{esc(line)}</text>')
            self.y += size + 6
        self.y += 6

    def code(self, lines):
        height = len(lines) * 15 + 16
        self.add(f'<rect x="{LM}" y="{self.y - 6}" width="{W - LM - RM}" height="{height}" rx="6" fill="#0f172a"/>')
        ty = self.y + 10
        for line in lines:
            self.add(f'<text x="{LM + 14}" y="{ty}" xml:space="preserve" font-family="{MONO}" font-size="11" fill="#e2e8f0">{esc(line)}</text>')
            ty += 15
        self.y += height + 10

    def flow(self, rows, enter_from=None):
        prev_exit = enter_from
        for row in rows:
            col = row.get('start', 0)
            y = self.y + (20 if any('frame' in item for item in row['items']) else 0)
            first_entry = None
            last = None
            for item in row['items']:
                if 'frame' in item:
                    n = len(item['boxes'])
                    x = self.col_x(col)
                    fw = n * CW + (n - 1) * GAP
                    self.frame(x - 9, y - 24, fw + 18, CH + 34, item['frame'], item.get('note', ''))
                    for i, b in enumerate(item['boxes']):
                        self.box(self.col_x(col + i), y, CW, CH, b[0], b[1], b[2] if len(b) > 2 else '', b[3] if len(b) > 3 else '')
                    left, right = (x - 9, y + CH / 2), (x + fw + 9, y + CH / 2)
                    top = (x + fw / 2, y - 24)
                    bottom = (x + fw / 2, y + CH + 10)
                    col += n
                else:
                    b = item['box']
                    x = self.col_x(col)
                    self.box(x, y, CW, CH, b[0], b[1], b[2] if len(b) > 2 else '', b[3] if len(b) > 3 else '')
                    left, right = (x, y + CH / 2), (x + CW, y + CH / 2)
                    top = (x + CW / 2, y)
                    bottom = (x + CW / 2, y + CH)
                    col += 1
                if last is not None:
                    self.arrow([(last['right'][0] + 2, last['right'][1]), (left[0] - 3, left[1])])
                else:
                    first_entry = dict(left=left, top=top)
                last = dict(right=right, bottom=bottom)
            if prev_exit is not None and first_entry is not None:
                bx, by = prev_exit
                tx, ty = first_entry['top']
                mid = by + (ty - by) / 2
                self.arrow([(bx, by + 2), (bx, mid), (tx, mid), (tx, ty - 3)])
            prev_exit = last['bottom']
            self.y = y + CH + ROW_GAP
        return prev_exit

    def places(self, label, places):
        self.heading(label)
        n = len(places)
        pw = (W - LM - RM - (n - 1) * 34) / n
        y = self.y + 2
        for i, (title, after) in enumerate(places):
            x = LM + i * (pw + 34)
            self.box(x, y, pw, 50, 'place', title, '', after)
            if i < n - 1:
                self.arrow([(x + pw + 3, y + 25), (x + pw + 31, y + 25)])
        self.y = y + 50 + 34

    def results(self, label, results):
        self.heading(label)
        n = len(results)
        pw = (W - LM - RM - (n - 1) * 26) / n
        y = self.y + 2
        for i, (title, note) in enumerate(results):
            self.box(LM + i * (pw + 26), y, pw, 50, 'result', title, '', note)
        self.y = y + 50 + 34

    def legend(self):
        self.heading('Legend')
        y = self.y
        for kind, text in LEGEND:
            if kind not in self.kinds_used:
                continue
            k = KINDS[kind]
            dash = f' stroke-dasharray="{k["dash"]}"' if k['dash'] else ''
            radius = 8 if kind == 'place' else 4
            self.add(f'<rect x="{LM}" y="{y - 2}" width="34" height="16" rx="{radius}" fill="{k["fill"]}" stroke="{k["stroke"]}" stroke-width="1.4"{dash}/>')
            self.add(f'<text x="{LM + 44}" y="{y + 10}" font-family="{FONT}" font-size="11.2" fill="#334155">{esc(text)}</text>')
            y += 23
        self.y = y + 8

    def render(self):
        height = int(self.y + 12)
        head = [
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {height}" width="{W}" height="{height}" role="img" aria-label="{esc(self.title)}">',
            f'<title>{esc(self.title)}</title>',
            '<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse"><path d="M 0 0 L 10 5 L 0 10 z" fill="#334155"/></marker></defs>',
            f'<rect x="0" y="0" width="{W}" height="{height}" fill="#ffffff"/>',
            f'<rect x="0" y="0" width="{W}" height="64" fill="#0a2540"/>',
            f'<text x="{LM}" y="29" font-family="{FONT}" font-size="19" font-weight="700" fill="#ffffff">{esc(self.title)}</text>',
            f'<text x="{LM}" y="50" font-family="{FONT}" font-size="12" fill="#bfdbfe">{esc(self.subtitle)}</text>',
        ]
        return '\n'.join(head + self.items + ['</svg>']) + '\n'


REQ, OPT, TEAM, GATE, ACTOR = 'required', 'optional', 'team', 'gate', 'actor'

MONITOR = (REQ, 'Monitor source changes', 'monitorSources', 'required')
BUILD = (REQ, 'Build artifact', 'buildArtifacts', 'required')
UNIT = (REQ, 'Unit tests and coverage', 'unitTests', 'required by the gate')
NIQ = (REQ, 'Dependencies scan (Nexus IQ) and GoldenFix', 'dependenciesScan', 'required by the gate')
SAST = (REQ, 'SAST (HCL AppScan)', 'sast', 'required by the gate')
SONAR = (REQ, 'Code quality (SonarQube)', 'sonarQube', 'required by the gate')
SNAPSHOT = (OPT, 'Nexus delivery of the snapshot', 'nexusSnapshotDelivery', 'delivery')
PULL = (OPT, 'Download the snapshot from Nexus', 'pullNexusSnapshot', 'delivery')
RD = (REQ, 'Lower test region deployment', 'lowerRegionDeployment', 'required by the gate')
REGRESSION = (REQ, 'Regression tests', 'regressionTests', 'required by the gate')
SMOKE = (REQ, 'Smoke tests', 'smokeTests', 'required by the gate')
PERFORMANCE = (REQ, 'Performance tests', 'performanceTests', 'required by the gate')
DAST = (REQ, 'DAST (HCL AppScan)', 'dast', 'required by the gate')
GATE_BOX = (GATE, 'Release gate', 'releaseAllowed', 'checked by the library')
RELEASE = (OPT, 'Nexus release of the safe artifact', 'nexusReleaseDelivery', 'when the gate is open')
QC = (OPT, 'Higher test environment deployment', 'higherEnvironmentDeployment', 'gate open and ticked')
FINISH = (REQ, 'Report, release-gate.json and metrics', 'finish / finishPipeline', 'required, post always')
COMMIT = (ACTOR, 'Commit or pull request in Bitbucket', '', 'developer')
JOB = (ACTOR, 'Jenkins job reads the Jenkinsfile', '', 'jenkins')
STATIC = dict(frame='Static analysis', note='one stage in Jenkins, by default one after another; RUN_SECURITY_STEPS_IN_PARALLEL: at the same time', boxes=[UNIT, NIQ, SAST, SONAR])
DYNAMIC = dict(frame='Tests and DAST against the lower test region', note='one stage in Jenkins, by default one after another; RUN_SECURITY_STEPS_IN_PARALLEL: at the same time',
               boxes=[REGRESSION, SMOKE, PERFORMANCE, DAST])


def box(b):
    return dict(box=b)


STAGES_NOTE = ['The stages below run in this order.',
               'The small name under a stage is its step in a pipeline of your own:',
               'devSecOpsStepApi.<step>(pipelineKey: ...) with the portal, devSecOpsSteps.<step>(devSecOpsApi) without it.']


def actors(d, heading, first, second):
    d.heading(heading)
    y = d.y
    exit_point = d.flow([dict(items=[box(first), box(second)])])
    x = d.col_x(2) + 8
    for i, line in enumerate(STAGES_NOTE):
        d.add(f'<text x="{x}" y="{y + 32 + i * 17}" font-family="{FONT}" font-size="11.5" fill="#334155">{esc(line)}</text>')
    d.y -= 8
    return exit_point


def start(d):
    return actors(d, 'From the commit to the stages of the pipeline', COMMIT, JOB)


def security():
    d = Diagram('Security pipeline: devSecOpsSecurityPipeline',
                'Static security checks of every commit, from the code to the snapshot in Nexus. The extended pipeline takes the snapshot to the test regions.')
    exit_point = start(d)
    d.flow([dict(items=[box(MONITOR), box(BUILD), STATIC, box(SNAPSHOT)]),
            dict(items=[box(FINISH), box((OPT, 'Start the extended pipeline', 'runExtendedPipeline', 'when RUN_EXTENDED_PIPELINE'))])], exit_point)
    d.y -= 22
    d.places('Where the artifact is after these stages', [('Source code in Bitbucket', 'before the pipeline'), ('Snapshot in Nexus', 'after the Nexus delivery'),
                                                           ('Extended pipeline', 'next: test regions')])
    d.heading('The whole integration in the Jenkinsfile')
    d.code(["@Library('DevSecOpsJenkinsLibrary') _",
            "devSecOpsSecurityPipeline(pipelineKey: '<key from OneView>')                          // with the portal",
            "devSecOpsSecurityPipeline(projectNames: 'backend-api', agentNames: ['linux-agent'])   // without the portal"])
    d.legend()
    return d


def sast():
    d = Diagram('SAST scanning pipeline: devSecOpsSASTScanningPipeline',
                'One HCL AppScan static scan of the code, for example every night or on demand. It delivers and deploys nothing.')
    exit_point = start(d)
    d.flow([dict(items=[box(MONITOR), box(BUILD), box(SAST), box(FINISH)])], exit_point)
    d.y -= 22
    d.results('What the team gets', [('SAST report in the build', 'HTML report of the scan'), ('Comments in the pull request', 'findings on the changed lines'),
                                     ('Counts in the pipeline report', 'compared with the policy')])
    d.heading('The whole integration in the Jenkinsfile')
    d.code(["@Library('DevSecOpsJenkinsLibrary') _",
            "devSecOpsSASTScanningPipeline(pipelineKey: '<key from OneView>')                          // with the portal",
            "devSecOpsSASTScanningPipeline(projectNames: 'backend-api', agentNames: ['linux-agent'])   // without the portal"])
    d.legend()
    return d


def nexusiq():
    d = Diagram('Nexus IQ GoldenFix pipeline: devSecOpsNexusIqGoldenFixPipeline',
                'One dependency scan of the code with Nexus IQ. For a library with a known vulnerability, GoldenFix opens a pull request with a safe version.')
    exit_point = start(d)
    d.flow([dict(items=[box(MONITOR), box(BUILD), box(NIQ), box(FINISH)])], exit_point)
    d.y -= 22
    d.results('What the team gets', [('Nexus IQ report', 'link in the pipeline report'), ('GoldenFix pull request', 'safe versions, checked by a build'),
                                     ('Counts in the pipeline report', 'compared with the policy')])
    d.heading('The whole integration in the Jenkinsfile')
    d.code(["@Library('DevSecOpsJenkinsLibrary') _",
            "devSecOpsNexusIqGoldenFixPipeline(pipelineKey: '<key from OneView>')                          // with the portal",
            "devSecOpsNexusIqGoldenFixPipeline(projectNames: 'backend-api', agentNames: ['linux-agent'])   // without the portal"])
    d.legend()
    return d


def extended():
    d = Diagram('Extended pipeline: devSecOpsExtendedPipeline',
                'Takes the snapshot of the security pipeline to the lower test region, tests it, and releases and deploys it to the higher test region when the gate is open.')
    exit_point = actors(d, 'From the security pipeline to the stages of the pipeline',
                        (ACTOR, 'Security pipeline ended green or orange', '', 'previous job'),
                        (ACTOR, 'Jenkins job of the extended pipeline', '', 'by hand or RUN_EXTENDED_PIPELINE'))
    monitor = (REQ, 'Copy the verdict and build tag of the security job', 'monitorSources', 'required')
    d.flow([dict(items=[box(monitor), box(PULL), box(RD), DYNAMIC]),
            dict(items=[box(GATE_BOX), box(RELEASE), box(QC), box(FINISH)])], exit_point)
    d.y -= 22
    d.places('Where the artifact is after these stages', [('Snapshot in Nexus', 'from the security pipeline'), ('Lower test region (RD)', 'after the deployment'),
                                                           ('Safe artifact in Nexus', 'release, gate open'), ('Higher test region (QC)', 'gate open and ticked')])
    d.heading('The whole integration in the Jenkinsfile')
    d.code(["@Library('DevSecOpsJenkinsLibrary') _",
            "devSecOpsExtendedPipeline(pipelineKey: '<key from OneView>')                                               // with the portal",
            "devSecOpsExtendedPipeline(projectNames: 'backend-api', agentNames: ['linux-agent'],",
            "                          securityPipeline: 'MyApp/MyApp-security-pipeline')                          // without the portal"])
    d.legend()
    return d


def full():
    d = Diagram('Full pipeline: devSecOpsPipeline',
                'One Jenkins job from the code to the higher test environment: static checks, snapshot, lower test region, tests and DAST, release gate, release, higher test region.')
    exit_point = start(d)
    d.flow([dict(items=[box(MONITOR), box(BUILD), STATIC, box(SNAPSHOT)]),
            dict(items=[box(RD), DYNAMIC]),
            dict(items=[box(GATE_BOX), box(RELEASE), box(QC), box(FINISH)])], exit_point)
    d.y -= 22
    d.places('Where the artifact is after these stages', [('Source code in Bitbucket', 'before the pipeline'), ('Snapshot in Nexus', 'after the Nexus delivery'),
                                                           ('Lower test region (RD)', 'after the deployment'), ('Safe artifact in Nexus', 'release, gate open'),
                                                           ('Higher test region (QC)', 'gate open and ticked')])
    d.heading('The whole integration in the Jenkinsfile')
    d.code(["@Library('DevSecOpsJenkinsLibrary') _",
            "devSecOpsPipeline(pipelineKey: '<key from OneView>')                          // with the portal",
            "devSecOpsPipeline(projectNames: 'backend-api', agentNames: ['linux-agent'])   // without the portal"])
    d.legend()
    return d


def own(portal):
    name = 'devSecOpsStepApi' if portal else 'devSecOpsApi and devSecOpsSteps'
    d = Diagram(f'A pipeline of your own {"with the portal" if portal else "without the portal"}: {name}',
                'How a Jenkins pipeline that exists takes the DevSecOps calls, from the code to the higher test environment, and which of them are required.')
    d.heading('Your pipeline today')
    d.flow([dict(items=[box((TEAM, 'Checkout', '', 'your stage')), box((TEAM, 'Build', '', 'your stage')), box((TEAM, 'Your checks', '', 'your stage')),
                        box((TEAM, 'Deploy to a test region', '', 'your stage')), box((TEAM, 'Your tests', '', 'your stage'))])])
    d.y -= 22
    d.heading('The same pipeline with the DevSecOps calls')
    configure = (REQ, 'Read the configuration' + (' from OneView with the key' if portal else ' of devsecops_config.yaml'),
                 'configure' if portal else 'validateConfig, configure', 'required, first call')
    finish = (REQ, 'Report, release-gate.json and metrics', 'finish' if portal else 'finishPipeline', 'required, post always')
    gate = (GATE, 'Release gate', 'releaseAllowed', 'checked by the two calls' if portal else 'required in when { }')
    d.flow([dict(items=[box(configure), box(MONITOR), box(BUILD), box((TEAM, 'Your checks', '', 'your stage'))], start=0),
            dict(items=[STATIC, box(SNAPSHOT), box(RD)], start=0),
            dict(items=[DYNAMIC, box((TEAM, 'Your tests', '', 'your stage'))], start=0),
            dict(items=[box(gate), box(RELEASE), box(QC), box(finish)], start=0)])
    d.y -= 22
    d.places('Where the artifact is after these stages', [('Source code in Bitbucket', 'before the pipeline'), ('Snapshot in Nexus', 'after the Nexus delivery'),
                                                           ('Lower test region (RD)', 'after the deployment'), ('Safe artifact in Nexus', 'release, gate open'),
                                                           ('Higher test region (QC)', 'gate open and ticked')])
    d.heading('How a call is written')
    if portal:
        d.code(["def KEY = '<key from OneView>'",
                "def run = devSecOpsStepApi.configure(pipelineKey: KEY)                       // once, before pipeline {}",
                "stage('Static analysis') { steps { script { devSecOpsStepApi.staticAnalysis(pipelineKey: KEY, failPipelineIfStepFail: true) } } }",
                "post { always { script { devSecOpsStepApi.finish(pipelineKey: KEY) } } }      // every call carries the key; OneView is asked before every step"])
        d.text(['staticAnalysis() runs the four static steps and dynamicAnalysis() the three tests and DAST. The release gate of a pipeline with a key needs every step marked',
                '"required by the gate" for the pipeline type of the key, unless OneView lets the pipeline leave it out (Steps a pipeline of its own design may leave out).'])
    else:
        d.code(["def CONFIG = [projectNames: 'backend-api', agentNames: ['linux-agent']]",
                "devSecOpsApi.validateConfig('full', CONFIG); devSecOpsApi.configure('full', CONFIG)   // once, before pipeline {}",
                "stage('Static analysis') { steps { script { devSecOpsSteps.staticAnalysis(devSecOpsApi) } } }",
                "post { always { script { devSecOpsApi.finishPipeline(type: '') } } }                    // every step takes devSecOpsApi as its argument"])
        d.text(['staticAnalysis() runs the four static steps and dynamicAnalysis() the three tests and DAST. Without the portal the release gate judges the stages that ran',
                'and does not report a step that is left out: the steps marked "required by the gate" are the standard of the pipeline type.'])
    d.legend()
    return d


def overview():
    d = Diagram('From the code to the higher test environment: which pipeline covers which part',
                'The five pipelines of the library and a pipeline of your own, placed on the path of the artifact.')
    steps = ['Code in Bitbucket', 'Build and static analysis', 'Snapshot in Nexus', 'Lower test region (RD)', 'Tests and DAST', 'Release gate and release', 'Higher test region (QC)']
    kinds = ['place', 'required', 'place', 'place', 'required', 'gate', 'place']
    d.heading('The path of the artifact')
    y = d.y + 2
    for i, (step, kind) in enumerate(zip(steps, kinds)):
        x = d.col_x(i)
        d.box(x, y, CW, 58, kind, step)
        if i < len(steps) - 1:
            d.arrow([(x + CW + 2, y + 29), (x + CW + GAP - 3, y + 29)])
    d.y = y + 58 + 40
    d.heading('What each pipeline covers')
    bars = [
        ('Security pipeline', 'devSecOpsSecurityPipeline', 0, 2, 'required', 'every commit: build, unit tests, Nexus IQ, SAST, SonarQube, snapshot'),
        ('Extended pipeline', 'devSecOpsExtendedPipeline', 2, 6, 'required', 'takes the snapshot and the verdict of the security pipeline to the test regions'),
        ('Full pipeline', 'devSecOpsPipeline', 0, 6, 'required', 'both in one Jenkins job'),
        ('SAST scanning pipeline', 'devSecOpsSASTScanningPipeline', 0, 1, 'optional', 'one AppScan static scan'),
        ('Nexus IQ GoldenFix pipeline', 'devSecOpsNexusIqGoldenFixPipeline', 0, 1, 'optional', 'one dependency scan, pull request with safe versions'),
        ('A pipeline of your own', 'devSecOpsStepApi (portal) or devSecOpsSteps (no portal)', 0, 6, 'team', 'your stages and order, the steps of one of the five types'),
    ]
    y = d.y + 4
    for title, call, first, last, kind, note in bars:
        k = KINDS[kind]
        d.use(kind)
        x1 = d.col_x(first)
        x2 = d.col_x(last) + CW
        dash = f' stroke-dasharray="{k["dash"]}"' if k['dash'] else ''
        d.add(f'<rect x="{x1}" y="{y}" width="{x2 - x1}" height="46" rx="8" fill="{k["fill"]}" stroke="{k["stroke"]}" stroke-width="1.6"{dash}/>')
        narrow = (x2 - x1) < 600
        d.add(f'<text x="{x1 + 12}" y="{y + 19}" font-family="{FONT}" font-size="12.5" font-weight="700" fill="{k["text"]}">{esc(title)}</text>')
        d.add(f'<text x="{x1 + 12}" y="{y + 35}" font-family="{MONO}" font-size="10" fill="{k["sub"]}">{esc(call)}</text>')
        if narrow:
            d.add(f'<text x="{x2 + 14}" y="{y + 27}" font-family="{FONT}" font-size="11" fill="#475569">{esc(note)}</text>')
        else:
            d.add(f'<text x="{x2 - 12}" y="{y + 27}" text-anchor="end" font-family="{FONT}" font-size="11" fill="{k["sub"]}">{esc(note)}</text>')
        y += 58
    d.y = y + 12
    d.heading('Legend')
    rows = [('required', 'Pipeline of the library on the delivery path, one line in the Jenkinsfile'),
            ('optional', 'Pipeline of the library for one scan, next to the delivery path'),
            ('team', 'Pipeline the team writes itself from the steps of the library'),
            ('gate', 'Release gate: every stage green and no scanner above the policy'),
            ('place', 'Where the artifact is')]
    y = d.y
    for kind, text in rows:
        k = KINDS[kind]
        dash = f' stroke-dasharray="{k["dash"]}"' if k['dash'] else ''
        d.add(f'<rect x="{LM}" y="{y - 2}" width="34" height="16" rx="4" fill="{k["fill"]}" stroke="{k["stroke"]}" stroke-width="1.4"{dash}/>')
        d.add(f'<text x="{LM + 44}" y="{y + 10}" font-family="{FONT}" font-size="11.2" fill="#334155">{esc(text)}</text>')
        y += 23
    d.y = y + 8
    return d


DIAGRAMS = {
    'integration-overview': overview,
    'integration-security-pipeline': security,
    'integration-sast-scanning-pipeline': sast,
    'integration-nexus-iq-goldenfix-pipeline': nexusiq,
    'integration-extended-pipeline': extended,
    'integration-full-pipeline': full,
    'integration-own-pipeline-with-portal': lambda: own(True),
    'integration-own-pipeline-without-portal': lambda: own(False),
}

if __name__ == '__main__':
    out = Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)
    for name, build in DIAGRAMS.items():
        (out / f'{name}.svg').write_text(build().render(), encoding='utf-8')
        print(f'{name}.svg')
