import devsecops.test.FakeCpsScript
import devsecops.test.FakeScript
import devsecops.test.OneViewFixtures
import devsecops.test.ScenarioRunner
import groovy.json.JsonSlurperClassic

File root = new File(args.length > 0 ? args[0] : '.').canonicalFile
String securityJob = 'DevSecOps/CertScanner-security-pipeline'

String MONITOR = 'Monitor source changes (download sources)'
String BUILD = 'Build artifact'
String UNIT = 'Unit tests'
String NIQ = 'Dependencies scan (Nexus IQ)'
String SAST = 'SAST - Static Application Security Tests - HCL AppScan'
String SONAR = 'SCA (SonarQube)'
String SNAPSHOT = 'Nexus delivery (Static analysis passed)'
String PULL = 'Download artifacts from Nexus Repo'
String RD = 'Lower test region deployment'
String REGRESSION = 'Regression tests (>60% user stories coverage)'
String SMOKE = 'Smoke tests'
String PERFORMANCE = 'Performance tests'
String DAST = 'DAST - Dynamic Application Security Tests - HCL AppScan'
String RELEASE = 'Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities'
String QC = 'Higher test environment deployment'

int failures = 0
Closure check = { String name, boolean ok, Object detail ->
    if (ok) {
        println "PASS  ${name}"
    } else {
        failures++
        println "FAIL  ${name}"
        if (detail) println "      ${detail}"
    }
}

Closure issuesHtml = { List counts ->
    StringBuilder sb = new StringBuilder('<html><body>')
    int id = 1
    ['Critical', 'High', 'Medium', 'Low'].eachWithIndex { String severity, int i ->
        (counts[i] as int).times { sb.append("<div>Issue ID: ${id++}</div><div>Severity: ${severity}</div><div>Status: Open</div>") }
    }
    sb.append('</body></html>').toString()
}
Closure dataFor = { boolean fail ->
    ['gui'        : [coverage: fail ? [41.5, 415, 585] : [82.4, 824, 176], niq: fail ? [1, 2, 0] : [0, 0, 0],
                     sast    : fail ? [0, 3, 4, 6] : [0, 0, 0, 5], sonar: [0, 0, 0, 1, 'OK'], dast: fail ? [1, 2, 3, 4] : [0, 0, 0, 2]],
     'backend-api': [coverage: [84.0, 840, 160], niq: [0, 0, 0], sast: fail ? [0, 1, 2, 3] : [0, 0, 0, 2],
                     sonar   : fail ? [1, 2, 3, 4, 'ERROR'] : [0, 0, 0, 0, 'OK'], dast: [0, 0, 0, 1]]]
}
List<String> secretResources = ['a2a-certs/a2a.sh', 'a2a-certs/get-a2a-password.sh', 'a2a-certs/loginfile.sh',
                                 'a2a-certs/PROXY_ASOCJenk.cert.pem', 'a2a-certs/PROXY_ASOCJenk.key.pem', 'a2a-certs/PROXY_ASOCJenk.keypsw']
Map context = [root       : root, defaultsText: new File(root, 'test/fixtures/defaults.yaml').text,
               configText : new File(root, 'test/fixtures/CertScanner/config.yaml').text, securityJob: securityJob, dataFor: dataFor,
               issuesHtml : issuesHtml, secretResources: secretResources, archive: { Map projects, Map s ->
    Map rd = ((((projects['backend-api'] as Map).deploy as Map).openshift as Map).rd as Map)
    rd.buildTag = '213-20260919-081500'
    rd.internalDockerUrl = 'image-registry.openshift-image-registry.svc:5000/ta-certscanner-build/certscanner-api@sha256:5f1c0ffee'
},
               platform   : (new JsonSlurperClassic().parseText(new File(root, 'test/fixtures/oneview/certscanner-gui-full.json').text) as Map).platform as Map,
               variants   : [devSecOpsPipeline: 'full', devSecOpsSecurityPipeline: 'security', devSecOpsExtendedPipeline: 'extended',
                             devSecOpsSASTScanningPipeline: 'sast', devSecOpsNexusIqGoldenFixPipeline: 'nexusiq']]

Closure keysOf = { Map jenkinsfile -> (jenkinsfile.pipelineKeys as List).collect { "'${it}'".toString() }.join(', ') }
Closure standard = { Map spec ->
    ScenarioRunner.runPipeline([var: 'devSecOpsPipeline', fail: false, job: 'CertScanner-devsecops-pipeline', buildNumber: 501, params: [DEPLOY_HIGHER_ENV: true]] + spec, context)
}
Closure custom = { String text, Map spec = [:] ->
    ScenarioRunner.runPipeline([var: 'devSecOpsPipeline', fail: false, job: 'CertScanner-devsecops-pipeline', buildNumber: 501, params: [DEPLOY_HIGHER_ENV: true],
                                jenkinsfileText: { Map jenkinsfile -> text.replace('__KEYS__', keysOf(jenkinsfile)) }] + spec, context)
}
Closure resultOf = { Map r, String stage ->
    def api = (r.var as FakeCpsScript).globals['devSecOpsStepApi']
    def lib = api == null ? (r.var as FakeCpsScript).globals['devSecOpsApi'] : (api as FakeCpsScript).globals['devSecOpsApi']
    lib == null ? 'no devSecOpsApi' : (lib._state.stageResults[stage] ?: 'SKIP') as String
}
Closure failureOf = { Map r -> ([r.crash] + (r.var as FakeCpsScript).stageFailures + (r.var as FakeCpsScript).postFailures).findAll { it }.join(' | ') }


Closure declarative = { String parameters, List<String> stages, List<String> post ->
    """
def KEYS = [__KEYS__]
def run = devSecOpsStepApi.configure(pipelineKeys: KEYS)

pipeline {
    parameters {
${parameters}
        choice(name: 'AGENT_NAME', choices: run.agentNames, description: 'Jenkins agent label')
    }
    agent { label params.AGENT_NAME }
    stages {
${stages.join('\n')}
    }
    post {
${post.join('\n')}
    }
}
""".toString()
}
Closure stageOf = { String name, String call -> "        stage('${name}') { steps { script { devSecOpsStepApi.${call} } } }".toString() }
Closure scripted = { String body ->
    """
def KEYS = [__KEYS__]
def run = devSecOpsStepApi.configure(pipelineKeys: KEYS)
node('linux-agent') {
${body}
}
""".toString()
}
String qcParameter = "        booleanParam(name: 'DEPLOY_HIGHER_ENV', defaultValue: false, description: 'Deploy to the higher test environment')"
String qcStage = "        stage('${QC}') {\n            when { expression { return params.DEPLOY_HIGHER_ENV } }\n" +
        "            steps { script { devSecOpsStepApi.higherEnvironmentDeployment(pipelineKeys: KEYS) } }\n        }"
String finishAlways = '        always { script { devSecOpsStepApi.finish(pipelineKeys: KEYS) } }'
Closure fullMirror = { String staticArgs = '', String releaseArgs = '' ->
    declarative(qcParameter, [stageOf(MONITOR, 'monitorSources(pipelineKeys: KEYS)'), stageOf(BUILD, 'buildArtifacts(pipelineKeys: KEYS)'),
                              stageOf('Static analysis', "staticAnalysis(pipelineKeys: KEYS${staticArgs})"), stageOf(SNAPSHOT, 'nexusSnapshotDelivery(pipelineKeys: KEYS)'),
                              stageOf(RD, 'lowerRegionDeployment(pipelineKeys: KEYS)'), stageOf('Dynamic analysis', 'dynamicAnalysis(pipelineKeys: KEYS)'),
                              stageOf(RELEASE, "nexusReleaseDelivery(pipelineKeys: KEYS${releaseArgs})"), qcStage], [finishAlways])
}
Map mirrors = [
        full    : fullMirror(),
        security: declarative("        booleanParam(name: 'RUN_EXTENDED_PIPELINE', defaultValue: false, description: 'Start the extended pipeline')",
                [stageOf(MONITOR, 'monitorSources(pipelineKeys: KEYS)'), stageOf(BUILD, 'buildArtifacts(pipelineKeys: KEYS)'),
                 stageOf('Static analysis', 'staticAnalysis(pipelineKeys: KEYS)'), stageOf(SNAPSHOT, 'nexusSnapshotDelivery(pipelineKeys: KEYS)')],
                [finishAlways, '        success { script { devSecOpsStepApi.runExtendedPipeline(pipelineKeys: KEYS) } }',
                 '        unstable { script { devSecOpsStepApi.runExtendedPipeline(pipelineKeys: KEYS) } }']),
        extended: declarative(qcParameter, [stageOf(MONITOR, 'monitorSources(pipelineKeys: KEYS)'), stageOf(PULL, 'pullNexusSnapshot(pipelineKeys: KEYS)'),
                                            stageOf(RD, 'lowerRegionDeployment(pipelineKeys: KEYS)'), stageOf('Dynamic analysis', 'dynamicAnalysis(pipelineKeys: KEYS)'),
                                            stageOf(RELEASE, 'nexusReleaseDelivery(pipelineKeys: KEYS)'), qcStage], [finishAlways]),
        sast    : declarative('', [stageOf(MONITOR, 'monitorSources(pipelineKeys: KEYS)'), stageOf(BUILD, 'buildArtifacts(pipelineKeys: KEYS)'),
                                   stageOf(SAST, 'sast(pipelineKeys: KEYS)')], [finishAlways]),
        nexusiq : declarative('', [stageOf(MONITOR, 'monitorSources(pipelineKeys: KEYS)'), stageOf(BUILD, 'buildArtifacts(pipelineKeys: KEYS)'),
                                   stageOf(NIQ, 'dependenciesScan(pipelineKeys: KEYS)')], [finishAlways])
]

List<Map> rules = ScenarioRunner.baseRules() + [
        ScenarioRunner.rule('configure() reads OneView on a bootstrap agent before the pipeline starts its own agent', /(?ms)\A== calls\n.*?^(?=agent )/, '== calls\n'),
        ScenarioRunner.rule('every call of the step API reads the key in OneView first',
                /(?ms)^withEnv \[ONEVIEW_DIR=[^\n]*\n.*?^deleteDir[^\n]*\n/, ''),
        ScenarioRunner.rule('the OneView read and the key checks log [ONEVIEW] lines', /(?m)^\[ONEVIEW\].*\n/, ''),
        ScenarioRunner.rule('the step API logs its own lines', /(?m)^(\[INFO\] |\[WARN\] )?\[API\].*\n/, ''),
        ScenarioRunner.rule('the entry points close the log with a section line', /(?ms)^-{20,}\n--- Pipeline (completed|FAILED)[^\n]*\n-{20,}\n/, '')
]
Closure viewOf = { Map r -> ScenarioRunner.normalise(ScenarioRunner.goldenView(r), rules) }
Closure firstDifference = { String a, String b ->
    List<String> left = a.readLines()
    List<String> right = b.readLines()
    def at = (0..<Math.max(left.size(), right.size())).find { int i -> (i < left.size() ? left[i] : '<end>') != (i < right.size() ? right[i] : '<end>') }
    at == null ? '' : "line ${at + 1}: standard '${(at < left.size() ? left[at] : '<end>').take(300)}' | step API '${(at < right.size() ? right[at] : '<end>').take(300)}'".toString()
}
Closure logOf = { Map r -> (r.j as FakeScript).log }
Closure callsOf = { Map r -> (r.j as FakeScript).calls }
Closure readsOf = { Map r -> callsOf(r).count { it.startsWith('sh [Read the configuration from OneView]') } }
Closure apiLines = { Map r -> logOf(r).findAll { it.contains('[API] ') } }
Closure outcomes = { Map r -> logOf(r).findAll { it.startsWith('OUT ') }.collect { it.substring(4) } }
List<String> allSteps = ['unitTests', 'dependenciesScan', 'sast', 'sonarQube', 'lowerRegionDeployment', 'regressionTests', 'smokeTests', 'performanceTests', 'dast']
String key1 = OneViewFixtures.key(1)
String key2 = OneViewFixtures.key(2)
String hint1 = OneViewFixtures.hint(key1)
String hint2 = OneViewFixtures.hint(key2)

List<Map> pipelines = [
        [type: 'full', var: 'devSecOpsPipeline', job: 'CertScanner-devsecops-pipeline', params: [DEPLOY_HIGHER_ENV: true], orange: [:]],
        [type: 'full', var: 'devSecOpsPipeline', job: 'CertScanner-devsecops-pipeline', params: [DEPLOY_HIGHER_ENV: true], orange: [:], parallel: true],
        [type: 'security', var: 'devSecOpsSecurityPipeline', job: 'CertScanner-security-pipeline', params: [RUN_EXTENDED_PIPELINE: true], orange: [:]],
        [type: 'extended', var: 'devSecOpsExtendedPipeline', job: 'CertScanner-extended-pipeline', params: [DEPLOY_HIGHER_ENV: true],
         orange: [upstreamViolations: ['gui SAST (AppScan) high 3 > 0']]],
        [type: 'sast', var: 'devSecOpsSASTScanningPipeline', job: 'CertScanner-sast-pipeline', params: [:], orange: [:]],
        [type: 'nexusiq', var: 'devSecOpsNexusIqGoldenFixPipeline', job: 'CertScanner-nexusiq-pipeline', params: [:], orange: [goldenFix: true]]
]
int build = 510
pipelines.each { Map p ->
    [[name: 'green', fail: false, extra: [:]], [name: 'orange', fail: true, extra: p.orange]].each { Map kind ->
        build++
        Map spec = [var: p.var, job: p.job, params: p.params, fail: kind.fail, buildNumber: build, parallel: p.parallel as boolean] + (kind.extra as Map)
        Map plain = standard(spec + [name: "${p.type} pipeline, ${kind.name}"])
        Map composed = custom(mirrors[p.type] as String, spec + [name: "${p.type} pipeline through the step API, ${kind.name}"])
        String plainView = viewOf(plain)
        String composedView = viewOf(composed)
        check("default behaviour, ${p.type} pipeline${p.parallel ? ' with the stages in parallel' : ''}, ${kind.name} run: its stages called one by one through devSecOpsStepApi " +
                "run the same steps and write the same log, release gate, metrics and report as ${p.var}; only the key checks and the lines of the API are added",
                !failureOf(composed) && plainView == composedView && plainView.contains('== report\n<')
                        && (composed.j as FakeScript).currentBuild.currentResult == (plain.j as FakeScript).currentBuild.currentResult,
                [failureOf(composed), firstDifference(plainView, composedView)])
    }
}

Map checked = custom(mirrors.full as String, [name: 'key check of every call'])
List<String> checkLines = logOf(checked).findAll { it.contains(': checking pipeline key ') }
check('pipeline key on every call: each of the nine calls of the run reads both keys in OneView before its step, in the order of the calls, so the run reads OneView ten times with configure()',
        readsOf(checked) == 10
                && checkLines == ['monitorSources', 'buildArtifacts', 'staticAnalysis', 'nexusSnapshotDelivery', 'lowerRegionDeployment', 'dynamicAnalysis', 'nexusReleaseDelivery',
                                  'higherEnvironmentDeployment', 'finish'].collect { "[ONEVIEW] ${it}: checking pipeline key ${hint1}, ${hint2} in OneView before the step".toString() },
        [readsOf(checked)] + checkLines)

Map noKey = custom(scripted('    devSecOpsStepApi.monitorSources()'), [name: 'a call without a key'])
check('pipeline key on every call: a call without a key stops the build before the step, and the message shows the call with its key',
        noKey.crash.contains("[ONEVIEW] monitorSources: no pipeline key. Every call of devSecOpsStepApi carries the pipeline key of OneView: " +
                "devSecOpsStepApi.monitorSources(pipelineKey: '<key from OneView>')")
                && readsOf(noKey) == 1 && !callsOf(noKey).any { it.startsWith('sh [Read the commit under test]') },
        [noKey.crash, readsOf(noKey)])

Map notConfigured = custom("node('linux-agent') {\n    devSecOpsStepApi.sast(pipelineKey: '${key1}')\n}\n".toString(), [name: 'a step before configure'])
check('pipeline key on every call: a step before configure() stops with the call to add, and reads nothing',
        notConfigured.crash.contains("[API] sast: the run is not configured. Call devSecOpsStepApi.configure(pipelineKey: '<key from OneView>') before the first step")
                && readsOf(notConfigured) == 0,
        [notConfigured.crash])

Map configureNoKey = custom('devSecOpsStepApi.configure()\n', [name: 'configure without a key'])
Map configureUnknown = custom("devSecOpsStepApi.configure(pipelineKey: '5e0f9999-8c2b-4f6a-9d3e-1a7b2c4d9999')\n", [name: 'configure with an unknown key'])
check('configure(): without a key it stops and shows the call, and a key that OneView did not issue stops with the message of the OneView read',
        configureNoKey.crash.contains("[API] configure: no pipeline key. Every call of devSecOpsStepApi carries the pipeline key of OneView: devSecOpsStepApi.configure(pipelineKey: '<key from OneView>')")
                && configureUnknown.crash.contains("[ONEVIEW] Key 5e0f9999...9999 was not issued by OneView at ${OneViewFixtures.ONEVIEW_URL}".toString()),
        [configureNoKey.crash, configureUnknown.crash])

Map configured = custom(scripted('    echo "OUT ${run}"'), [name: 'what configure returns'])
check('configure(): the pipeline type comes from the key, OneView is read once, and the answer holds the type, the services, the agents of the AGENT_NAME parameter and the security pipeline',
        outcomes(configured) == ['[type:full, projectNames:gui,backend-api, agentNames:[linux-agent, windows-agent], securityPipeline:null]']
                && readsOf(configured) == 1
                && logOf(configured).contains('[API] configure: full pipeline of OneView, services gui,backend-api, agents [linux-agent, windows-agent]'),
        outcomes(configured) + [readsOf(configured)] + apiLines(configured))

Map foreign = custom("def KEYS = [__KEYS__]\ndevSecOpsStepApi.configure(pipelineKey: KEYS[0])\nnode('linux-agent') {\n    devSecOpsStepApi.monitorSources(pipelineKey: KEYS[1])\n}\n",
        [name: 'a key of another service'])
check('pipeline key on every call: a valid key of OneView that this run did not read its configuration with is refused without a read, and the message names both keys by their hint',
        foreign.crash.contains("[ONEVIEW] monitorSources: ${hint2} is not a pipeline key this run read its configuration with (${hint1}): pass the key given to devSecOpsStepApi.configure()".toString())
                && readsOf(foreign) == 1,
        [foreign.crash, readsOf(foreign)])

Map subset = custom(scripted('    devSecOpsStepApi.monitorSources(pipelineKey: KEYS[0])'), [name: 'one of two keys'])
check('pipeline key on every call: a run of two keys refuses a call that carries one of them, because a step works on every service of the run',
        subset.crash.contains("[ONEVIEW] monitorSources: the call carries 1 of the 2 pipeline keys of this run, ${hint2} is missing: " +
                "a step works on every service of the run, so pass pipelineKeys as given to devSecOpsStepApi.configure()")
                && readsOf(subset) == 1,
        [subset.crash, readsOf(subset)])

Map notAKey = custom(scripted("    devSecOpsStepApi.monitorSources(pipelineKey: 'my-team-key')"), [name: 'a text that is no key'])
check('pipeline key on every call: a text that is not a key of OneView is refused with the message of the OneView read',
        notAKey.crash.contains('[ONEVIEW] Pipeline key ... is not a key of OneView: copy the key of the service from its product page in OneView'),
        [notAKey.crash])

Map upperCase = custom("def KEYS = [__KEYS__]\ndevSecOpsStepApi.configure(pipelineKey: KEYS[0])\nnode('linux-agent') {\n" +
        "    echo \"OUT \${devSecOpsStepApi.monitorSources(pipelineKey: ' ' + KEYS[0].toUpperCase() + ' ').result}\"\n}\n",
        [name: 'a key in capital letters', configure: { Map p -> p.remove('backend-api') }])
check('pipeline key on every call: the key is compared as OneView writes it, so capital letters and spaces around it are accepted',
        !upperCase.crash && outcomes(upperCase) == ['PASS'], [upperCase.crash] + outcomes(upperCase))

Closure revokeAfterBuild = { String reason ->
    return { FakeScript j, Map a ->
        if (String.valueOf(a.label ?: '').startsWith('Gradle: ')) {
            (j.oneView[key1] as Map).keyStatus = 'INVALIDATED'
            (j.oneView[key1] as Map).revokeReason = reason
        }
        return null
    }
}
Map revoked = custom(mirrors.full as String, [name: 'key invalidated during the run', respond: revokeAfterBuild('service moved to the Payments team')])
FakeCpsScript revokedScript = revoked.var as FakeCpsScript
String revokedMessage = "[ONEVIEW] Key ${hint1} was invalidated in OneView (The DevSecOps pipeline key was invalidated on 2026-10-06T08:14:19.475Z: service moved to the Payments team); " +
        'regenerate it in OneView and put the new key in the Jenkinsfile'
check('pipeline key on every call: a key that OneView invalidates while the pipeline runs stops the next call - the build of the stage that ran is kept, no later step runs',
        revokedScript.executedStages == [MONITOR, BUILD] && revokedScript.stageFailures.size() == 1
                && revokedScript.stageFailures[0].startsWith('Static analysis: ') && revokedScript.stageFailures[0].contains(revokedMessage)
                && resultOf(revoked, BUILD) == 'PASS' && [UNIT, NIQ, SAST, SONAR, SNAPSHOT, RD, DAST, RELEASE, QC].every { resultOf(revoked, it) == 'SKIP' }
                && (revoked.j as FakeScript).currentBuild.currentResult == 'FAILURE',
        [revokedScript.executedStages, revokedScript.stageFailures, resultOf(revoked, BUILD)])
check('pipeline key on every call: finish() with the invalidated key still writes the report, the release gate and the metrics and cleans the workspace, then fails the build with the same reason',
        (revoked.html as String).contains('Pipeline') && (revoked.j as FakeScript).files.containsKey('release-gate.json') && callsOf(revoked).any { it.startsWith('cleanWs') }
                && revokedScript.postFailures.size() == 1 && revokedScript.postFailures[0].contains(revokedMessage)
                && logOf(revoked).contains("[API] finish: ${revokedMessage} - the report, the metrics and the cleanup of the run are still written, then the build fails with this reason".toString()),
        [revokedScript.postFailures, apiLines(revoked), (revoked.html as String).length()])

Map unreachable = custom(mirrors.full as String, [name: 'OneView unreachable during the run', respond: { FakeScript j, Map a ->
    if (String.valueOf(a.label ?: '').startsWith('Gradle: ')) j.oneViewAnswer = [status: '000', error: 'curl: (7) Failed to connect to oneview.apps.bbh.com port 443: Connection refused']
    return null
}])
FakeCpsScript unreachableScript = unreachable.var as FakeCpsScript
check('pipeline key on every call: when OneView cannot be reached the key cannot be checked, so the next call stops the build with the message of the OneView read and no later step runs',
        unreachableScript.executedStages == [MONITOR, BUILD] && unreachableScript.stageFailures.size() == 1
                && unreachableScript.stageFailures[0].contains("[ONEVIEW] The configuration could not be read from OneView at ${OneViewFixtures.ONEVIEW_URL}: " +
                'agent linux-agent cannot reach it (curl: (7) Failed to connect to oneview.apps.bbh.com port 443: Connection refused); ask the DevSecOps team')
                && resultOf(unreachable, UNIT) == 'SKIP' && callsOf(unreachable).any { it.startsWith('cleanWs') },
        [unreachableScript.executedStages, unreachableScript.stageFailures])

Map stopped = custom(fullMirror(', failPipelineIfStepFail: true'), [name: 'failPipelineIfStepFail true, orange static analysis', fail: true])
FakeCpsScript stoppedScript = stopped.var as FakeCpsScript
String stopNote = 'The pipeline was stopped after this step: failPipelineIfStepFail is true.'
String stopMessage = "[API] staticAnalysis: '${UNIT}' is WARN, '${NIQ}' is WARN, '${SAST}' is WARN, '${SONAR}' is WARN - the pipeline stops because failPipelineIfStepFail is true"
check('failPipelineIfStepFail: true on a step whose stages end orange stops the pipeline after the step: the build is FAILURE, the message names each stage with its result, and no later step runs',
        stoppedScript.executedStages == [MONITOR, BUILD] && stoppedScript.stageFailures == ["Static analysis: devsecops.test.FakeAbort: ${stopMessage}".toString()]
                && stoppedScript.skippedStages.containsAll([SNAPSHOT, RD, 'Dynamic analysis', RELEASE, QC])
                && (stopped.j as FakeScript).currentBuild.currentResult == 'FAILURE'
                && [UNIT, NIQ, SAST, SONAR].every { resultOf(stopped, it) == 'WARN' } && [SNAPSHOT, RD, DAST, RELEASE, QC].every { resultOf(stopped, it) == 'SKIP' },
        [stoppedScript.executedStages, stoppedScript.stageFailures, stoppedScript.skippedStages])
check('failPipelineIfStepFail: true: finish() still writes the report, where each stage that stopped the pipeline keeps its orange result and its reason ends with the note of the stop, ' +
        'and release-gate.json lists the violations',
        !stoppedScript.postFailures && (stopped.html as String).count(stopNote) >= 4
                && ((stopped.j as FakeScript).jsonFiles['release-gate.json'] as Map).allowed == false,
        [stoppedScript.postFailures, (stopped.html as String).count(stopNote), (stopped.j as FakeScript).jsonFiles['release-gate.json']])

Map plainOrange = custom(mirrors.full as String, [name: 'orange run without the parameter', fail: true])
Map explicitFalse = custom(fullMirror(', failPipelineIfStepFail: false'), [name: 'failPipelineIfStepFail false', fail: true])
check('failPipelineIfStepFail: false is the default - the orange run goes on to the last stage as without the parameter, and one [INFO] line says the parameter can be removed',
        !failureOf(explicitFalse) && viewOf(explicitFalse) == viewOf(plainOrange) && (explicitFalse.j as FakeScript).currentBuild.currentResult == 'UNSTABLE'
                && apiLines(explicitFalse).contains('[INFO] [API] staticAnalysis: failPipelineIfStepFail: false equals the default - the parameter can be removed'),
        [failureOf(explicitFalse), firstDifference(viewOf(plainOrange), viewOf(explicitFalse))] + apiLines(explicitFalse))

Map wrongValue = custom(fullMirror(", failPipelineIfStepFail: 'yes'"), [name: 'failPipelineIfStepFail with a wrong value', fail: true])
check('failPipelineIfStepFail: a value that is not true or false falls back to the default with a [WARN] line, and the orange run goes on',
        !failureOf(wrongValue) && viewOf(wrongValue) == viewOf(plainOrange)
                && apiLines(wrongValue).contains("[WARN] [API] staticAnalysis: failPipelineIfStepFail 'yes' is not true or false - the default false is used"),
        [failureOf(wrongValue)] + apiLines(wrongValue))

Map typo = custom(fullMirror(', failPipelineIfStepFails: true'), [name: 'a misspelt parameter', fail: true])
check('failPipelineIfStepFail: a misspelt parameter name is not read as the switch - one [WARN] line names it and lists the parameters of the step, and the run goes on with the default',
        !failureOf(typo) && viewOf(typo) == viewOf(plainOrange)
                && apiLines(typo).contains('[WARN] [API] staticAnalysis: failPipelineIfStepFails is not a parameter of this step and is ignored - ' +
                'its parameters are pipelineKey, pipelineKeys, failPipelineIfStepFail, parallel'),
        [failureOf(typo)] + apiLines(typo))

Closure groupLines = { Map r -> logOf(r).findAll { it.startsWith('[STATIC] ') || it.startsWith('[DYNAMIC] ') || it.startsWith('[PARALLEL] ') } }
String staticDefault = '[STATIC] Unit tests, Nexus IQ, SAST and SonarQube run one after another, the default - the build parameter RUN_SECURITY_STEPS_IN_PARALLEL or staticAnalysis.parallel in the Library defaults of OneView runs them at the same time'
String dynamicDefault = '[DYNAMIC] Regression, Smoke and Performance tests and DAST run one after another, the default - the build parameter RUN_SECURITY_STEPS_IN_PARALLEL or dynamicAnalysis.parallel in the Library defaults of OneView runs them at the same time'
Map plainGreen = custom(mirrors.full as String, [name: 'green run without parallel'])
Map askedInCall = custom(fullMirror(', parallel: true'), [name: 'parallel true in the call of staticAnalysis'])
Map refusedByVariable = custom(fullMirror(', parallel: true'), [name: 'parallel true against the variable', env: [DSO_STATIC_ANALYSIS_PARALLEL: 'false']])
Map parallelFalse = custom(fullMirror(', parallel: false'), [name: 'parallel false'])
Map parallelWrong = custom(fullMirror(", parallel: 'yes'"), [name: 'parallel with a wrong value'])
check('parallel: without it a pipeline of its own design runs the static and the dynamic group one after another, the default; parallel: true in the call of staticAnalysis() runs ' +
        'the four static stages at the same time, each as a stage of its own, and leaves the dynamic group to the default; DSO_STATIC_ANALYSIS_PARALLEL=false overrules the call',
        [plainGreen, askedInCall, refusedByVariable].every { !failureOf(it) }
                && groupLines(plainGreen) == [staticDefault, dynamicDefault]
                && groupLines(askedInCall)[0] == '[STATIC] Unit tests, Nexus IQ, SAST and SonarQube run at the same time (parallel: true in the call of devSecOpsStepApi.staticAnalysis)'
                && groupLines(askedInCall).any { it.startsWith('[PARALLEL] Static analysis: Unit tests, ') } && groupLines(askedInCall).contains(dynamicDefault)
                && !groupLines(askedInCall).any { it.startsWith('[PARALLEL] Dynamic analysis') }
                && callsOf(askedInCall).contains('parallel 4') && (askedInCall.j as FakeScript).nestedStages.containsAll([UNIT, NIQ, SAST, SONAR].collect { "${it} > ${it}".toString() })
                && !callsOf(plainGreen).contains('parallel 4')
                && groupLines(refusedByVariable)[0] == '[STATIC] DSO_STATIC_ANALYSIS_PARALLEL=false: Unit tests, Nexus IQ, SAST and SonarQube run one after another'
                && !callsOf(refusedByVariable).contains('parallel 4'),
        [[plainGreen, askedInCall, refusedByVariable].collect { failureOf(it) }, groupLines(plainGreen), groupLines(askedInCall), groupLines(refusedByVariable),
         (askedInCall.j as FakeScript).nestedStages])
check('parallel: false equals the default and gets one [INFO] line, a value that is not true or false gets a [WARN] line, and both runs stay one after another',
        !failureOf(parallelFalse) && !failureOf(parallelWrong)
                && apiLines(parallelFalse).contains('[INFO] [API] staticAnalysis: parallel: false equals the default - the parameter can be removed')
                && apiLines(parallelWrong).contains("[WARN] [API] staticAnalysis: parallel 'yes' is not true or false - the default false is used")
                && groupLines(parallelFalse) == [staticDefault, dynamicDefault] && groupLines(parallelWrong) == [staticDefault, dynamicDefault]
                && viewOf(parallelFalse) == viewOf(plainGreen) && viewOf(parallelWrong) == viewOf(plainGreen),
        [failureOf(parallelFalse), failureOf(parallelWrong), apiLines(parallelFalse), apiLines(parallelWrong), groupLines(parallelFalse), groupLines(parallelWrong)])

Map greenStrict = custom(fullMirror(', failPipelineIfStepFail: true', ', failPipelineIfStepFail: true'), [name: 'failPipelineIfStepFail true, green run'])
check('failPipelineIfStepFail: true changes nothing in a green run - every stage runs, the build is SUCCESS and the log, the report and the metrics equal those of the run without it',
        !failureOf(greenStrict) && viewOf(greenStrict) == viewOf(checked) && (greenStrict.j as FakeScript).currentBuild.currentResult == 'SUCCESS',
        [failureOf(greenStrict), firstDifference(viewOf(checked), viewOf(greenStrict))])

Map blocked = custom(fullMirror('', ', failPipelineIfStepFail: true'), [name: 'failPipelineIfStepFail true on the release, orange run', fail: true])
FakeCpsScript blockedScript = blocked.var as FakeCpsScript
check('failPipelineIfStepFail: true on nexusReleaseDelivery: the orange run reaches the release as by default, the closed release gate leaves the stage BLOCKED, and that stops the pipeline before the QC deployment',
        blockedScript.stageFailures == ["${RELEASE}: devsecops.test.FakeAbort: [API] nexusReleaseDelivery: '${RELEASE}' is BLOCKED - the pipeline stops because failPipelineIfStepFail is true".toString()]
                && blockedScript.skippedStages == [QC] && resultOf(blocked, DAST) == 'WARN' && resultOf(blocked, RELEASE) == 'BLOCKED'
                && logOf(blocked).contains('[API] nexusReleaseDelivery: the release gate is closed - nothing is released'),
        [blockedScript.stageFailures, blockedScript.skippedStages, resultOf(blocked, RELEASE)])

Map answers = custom(scripted('''    echo "OUT ${devSecOpsStepApi.monitorSources(pipelineKeys: KEYS)}"
    echo "OUT ${devSecOpsStepApi.buildArtifacts(pipelineKeys: KEYS)}"
    echo "OUT ${devSecOpsStepApi.staticAnalysis(pipelineKeys: KEYS)}"
    echo "OUT ${devSecOpsStepApi.decorateStaticPullRequests(pipelineKeys: KEYS)}"
    echo "OUT ${devSecOpsStepApi.releaseAllowed(pipelineKeys: KEYS)}"
    echo "OUT ${devSecOpsStepApi.nexusReleaseDelivery(pipelineKeys: KEYS)}"
    echo "OUT ${devSecOpsStepApi.finish(pipelineKeys: KEYS, failPipelineIfStepFail: true)}"'''), [name: 'what the steps return', fail: true])
check('every step returns its name, the worst result of its stages and the result of each stage, so a pipeline can decide on its own what to do next; releaseAllowed() returns the verdict of the release gate',
        !answers.crash && outcomes(answers) == [
                "[step:monitorSources, result:PASS, stages:[${MONITOR}:PASS]]".toString(),
                "[step:buildArtifacts, result:PASS, stages:[${BUILD}:PASS]]".toString(),
                "[step:staticAnalysis, result:WARN, stages:[${UNIT}:WARN, ${NIQ}:WARN, ${SAST}:WARN, ${SONAR}:WARN]]".toString(),
                '[step:decorateStaticPullRequests, result:PASS, stages:[:]]',
                'false',
                "[step:nexusReleaseDelivery, result:BLOCKED, stages:[${RELEASE}:BLOCKED]]".toString(),
                '[step:finish, result:PASS, stages:[:]]'],
        [answers.crash] + outcomes(answers))
check('decorateStaticPullRequests() after staticAnalysis() publishes nothing a second time, and failPipelineIfStepFail on finish() is answered with one [INFO] line',
        apiLines(answers).contains('[API] decorateStaticPullRequests: the static security pull request of this run is already published - nothing to do')
                && apiLines(answers).contains('[INFO] [API] finish: failPipelineIfStepFail has no effect on this step, it ends no stage'),
        apiLines(answers))

Map gateOpen = custom(scripted('''    devSecOpsStepApi.monitorSources(pipelineKeys: KEYS)
    echo "OUT ${devSecOpsStepApi.releaseAllowed(pipelineKeys: KEYS, stage: 'Higher test environment deployment')}"
    echo "OUT ${devSecOpsStepApi.releaseAllowed(pipelineKeys: KEYS, stage: 'Release')}"
    echo "OUT ${devSecOpsStepApi.releaseAllowed(pipelineKeys: KEYS, stage: 'Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities')}"'''),
        [name: 'releaseAllowed and its stage', pipeline: [optionalSteps: allSteps]])
check('releaseAllowed(): the gate of a green run is open for both release stages; a stage that is none of the two falls back to the release stage with a [WARN] line, and the default named explicitly gets an [INFO] line',
        !gateOpen.crash && outcomes(gateOpen) == ['true', 'true', 'true']
                && apiLines(gateOpen).drop(2) == ["[WARN] [API] releaseAllowed: stage 'Release' is not one of the two release stages - the default '${RELEASE}' is used".toString(),
                                                  "[INFO] [API] releaseAllowed: stage '${RELEASE}' equals the default - the parameter can be removed".toString()],
        [gateOpen.crash] + outcomes(gateOpen) + apiLines(gateOpen))

Map lazy = custom(scripted('    echo "OUT ${devSecOpsStepApi.unitTests(pipelineKeys: KEYS).result}"'), [name: 'a step without monitorSources'])
check('a step called before monitorSources() prepares the run first: one [INFO] line, the Monitor stage runs with its defaults and is green, then the step runs',
        !lazy.crash && outcomes(lazy) == ['PASS'] && resultOf(lazy, MONITOR) == 'PASS'
                && apiLines(lazy) == ['[API] configure: full pipeline of OneView, services gui,backend-api, agents [linux-agent, windows-agent]',
                                      "[API] configure: the release gate needs these steps in this build: ${allSteps.join(', ')}".toString(),
                                      '[INFO] [API] unitTests: monitorSources has not run in this pipeline yet - it runs first, with its defaults']
                && !callsOf(lazy).contains('checkout'),
        [lazy.crash] + outcomes(lazy) + apiLines(lazy))

Map lazySast = custom(scripted('    echo "OUT ${devSecOpsStepApi.sast(pipelineKeys: KEYS).result}"'),
        [name: 'the SAST type prepares itself', var: 'devSecOpsSASTScanningPipeline', job: 'CertScanner-sast-pipeline', params: [:]])
check('the defaults of monitorSources() follow the pipeline type of the key: with a key of the SAST scanning pipeline the sources are checked out, as devSecOpsSASTScanningPipeline does',
        !lazySast.crash && outcomes(lazySast) == ['PASS'] && callsOf(lazySast).contains('checkout')
                && logOf(lazySast).contains('[API] configure: sast pipeline of OneView, services gui,backend-api, agents [linux-agent, windows-agent]'),
        [lazySast.crash] + outcomes(lazySast) + apiLines(lazySast))

Map monitorOptions = custom(scripted("    devSecOpsStepApi.monitorSources(pipelineKeys: KEYS, checkoutScm: true, setupJava: 'maybe', skipDeploymentRepo: false, copyArtifacts: 'job')"),
        [name: 'options of monitorSources'])
check('monitorSources(): an explicit option wins (checkoutScm: true checks out), a value that is not true or false falls back to the default with [WARN], ' +
        'a value that equals the default gets [INFO], and an unknown option is named and ignored',
        !monitorOptions.crash && callsOf(monitorOptions).contains('checkout')
                && apiLines(monitorOptions).drop(2) == ['[WARN] [API] monitorSources: copyArtifacts is not a parameter of this step and is ignored - ' +
                                                                'its parameters are pipelineKey, pipelineKeys, failPipelineIfStepFail, checkoutScm, setupJava, skipDeploymentRepo, copyArtifactsFrom',
                                                        "[WARN] [API] monitorSources: setupJava 'maybe' is not true or false - the default false is used",
                                                        '[INFO] [API] monitorSources: skipDeploymentRepo: false equals the default - the parameter can be removed'],
        [monitorOptions.crash] + apiLines(monitorOptions))

String toRd = '''    devSecOpsStepApi.monitorSources(pipelineKeys: KEYS)
    devSecOpsStepApi.buildArtifacts(pipelineKeys: KEYS)
    devSecOpsStepApi.nexusSnapshotDelivery(pipelineKeys: KEYS)
    echo "OUT ${devSecOpsStepApi.lowerRegionDeployment(pipelineKeys: KEYS__VM_MODE__).result}"'''
Map dodMode = custom(scripted(toRd.replace('__VM_MODE__', '')), [name: 'lowerRegionDeployment, default'])
Map sshMode = custom(scripted(toRd.replace('__VM_MODE__', ", vmMode: 'ssh'")), [name: 'lowerRegionDeployment, ssh'])
Map dodExplicit = custom(scripted(toRd.replace('__VM_MODE__', ", vmMode: 'dod'")), [name: 'lowerRegionDeployment, dod'])
Map ftpMode = custom(scripted(toRd.replace('__VM_MODE__', ", vmMode: 'ftp'")), [name: 'lowerRegionDeployment, ftp'])
Closure ucdOf = { Map r -> callsOf(r).count { it.startsWith('step UCDeployPublisher') } }
check('lowerRegionDeployment(): by default a VM service is deployed with UrbanCode Deploy as in the full pipeline, vmMode: ssh deploys it over SSH, ' +
        'vmMode: dod gets the [INFO] line of a default, and another value falls back to dod with [WARN]',
        [dodMode, sshMode, dodExplicit, ftpMode].every { !it.crash && outcomes(it) == ['PASS'] }
                && ucdOf(dodMode) > 0 && ucdOf(sshMode) == 0 && ucdOf(dodExplicit) == ucdOf(dodMode) && ucdOf(ftpMode) == ucdOf(dodMode)
                && apiLines(dodMode).size() == 2 && apiLines(sshMode).size() == 2
                && apiLines(dodExplicit).contains('[INFO] [API] lowerRegionDeployment: vmMode: dod equals the default - the parameter can be removed')
                && apiLines(ftpMode).contains("[WARN] [API] lowerRegionDeployment: vmMode 'ftp' is not dod or ssh - the default dod is used"),
        [dodMode, sshMode, dodExplicit, ftpMode].collect { [it.crash, outcomes(it), ucdOf(it), apiLines(it).drop(1)] })

Closure setupsOf = { Map r -> callsOf(r).count { it == 'sh mkdir -p DevSecOpsJenkinsLibrary' } }
Map dastOnly = custom(scripted('    echo "OUT ${devSecOpsStepApi.dast(pipelineKeys: KEYS).result}"'), [name: 'DAST alone'])
Map sastThenDast = custom(scripted('    devSecOpsStepApi.sast(pipelineKeys: KEYS)\n    echo "OUT ${devSecOpsStepApi.dast(pipelineKeys: KEYS).result}"'), [name: 'SAST then DAST'])
Map dastAgain = custom(scripted('    devSecOpsStepApi.sast(pipelineKeys: KEYS)\n    echo "OUT ${devSecOpsStepApi.dast(pipelineKeys: KEYS, setupTools: true).result}"'), [name: 'SAST then DAST with setupTools'])
Map dastExplicit = custom(scripted('    echo "OUT ${devSecOpsStepApi.dast(pipelineKeys: KEYS, setupTools: true).result}"'), [name: 'DAST alone with setupTools'])
check('dast(): the AppScan tools are set up when no earlier step of the run did it, so DAST works without SAST before it as in the extended pipeline and is not set up twice after SAST; ' +
        'setupTools: true forces the setup, and the value the step would use anyway gets an [INFO] line',
        [dastOnly, sastThenDast, dastAgain, dastExplicit].every { !it.crash && outcomes(it) == ['PASS'] }
                && setupsOf(dastOnly) == 1 && setupsOf(sastThenDast) == 1 && setupsOf(dastAgain) == 2 && setupsOf(dastExplicit) == 1
                && apiLines(dastExplicit).contains('[INFO] [API] dast: setupTools: true equals the default - the parameter can be removed')
                && !apiLines(dastAgain).any { it.contains('setupTools') },
        [dastOnly, sastThenDast, dastAgain, dastExplicit].collect { [it.crash, outcomes(it), setupsOf(it), apiLines(it).drop(1)] })

Map oneByOne = custom(scripted('''    devSecOpsStepApi.monitorSources(pipelineKeys: KEYS)
    devSecOpsStepApi.buildArtifacts(pipelineKeys: KEYS)
    echo "OUT ${devSecOpsStepApi.unitTests(pipelineKeys: KEYS).result}"
    echo "OUT ${devSecOpsStepApi.dependenciesScan(pipelineKeys: KEYS).result}"
    echo "OUT ${devSecOpsStepApi.sast(pipelineKeys: KEYS).result}"
    echo "OUT ${devSecOpsStepApi.sonarQube(pipelineKeys: KEYS).result}"
    echo "OUT ${devSecOpsStepApi.decorateStaticPullRequests(pipelineKeys: KEYS).result}"
    echo "OUT ${devSecOpsStepApi.decorateStaticPullRequests(pipelineKeys: KEYS).result}"
    echo "OUT ${devSecOpsStepApi.nodeBuild(pipelineKeys: KEYS).result}"'''), [name: 'the static steps one by one', parallel: true])
check('the four static steps called one by one while the stages run in parallel by default: each is green, decorateStaticPullRequests() publishes once and answers a second call with nothing to do, ' +
        'and nodeBuild() without a Node.js build of a service does nothing and returns SKIP',
        !oneByOne.crash && outcomes(oneByOne) == ['PASS', 'PASS', 'PASS', 'PASS', 'PASS', 'PASS', 'SKIP']
                && apiLines(oneByOne).drop(2) == ['[API] decorateStaticPullRequests: the static security pull request of this run is already published - nothing to do',
                                                  '[API] nodeBuild: no service of this run needs a Node.js build - nothing to do'],
        [oneByOne.crash] + outcomes(oneByOne) + apiLines(oneByOne))

Map ownArtifacts = custom(scripted("    devSecOpsStepApi.monitorSources(pipelineKeys: KEYS)\n    devSecOpsStepApi.finish(pipelineKeys: KEYS, artifacts: 'report/pipeline-report.html,build.tag')"),
        [name: 'finish with its own artifacts'])
check('finish(): artifacts of the call replace the files the pipeline type archives by default',
        !ownArtifacts.crash && callsOf(ownArtifacts).any { it.startsWith('archiveArtifacts') && it.contains('report/pipeline-report.html,build.tag') },
        [ownArtifacts.crash] + callsOf(ownArtifacts).findAll { it.startsWith('archiveArtifacts') })

File exampleFile = new File(root, 'examples/CustomPipeline/Jenkinsfile')
String exampleText = exampleFile.getText('UTF-8')
Map example = ScenarioRunner.runPipeline([var: 'devSecOpsPipeline', fail: false, job: 'CertScanner-custom-pipeline', buildNumber: 560, params: [:], parallel: true,
                                          name: 'examples/CustomPipeline/Jenkinsfile', configure: { Map p -> p.remove('backend-api') },
                                          jenkinsfileText: { Map jenkinsfile -> exampleText.replace("'<key from OneView>'", "'${(jenkinsfile.pipelineKeys as List)[0]}'".toString()) }], context)
FakeCpsScript exampleScript = example.var as FakeCpsScript
List<String> exampleCalls = callsOf(example)
check('examples/CustomPipeline/Jenkinsfile runs as it is with the key of one service: its eight stages run in their order, the stage of the team runs between the build and the static analysis, ' +
        'every stage of the library it calls is green, and the report is written',
        !failureOf(example) && exampleText.count("'<key from OneView>'") == 1
                && exampleScript.executedStages == ['Sources', 'Build', 'Licence headers', 'Static analysis', 'Snapshot to Nexus', 'Deploy to the lower test region', 'Tests and DAST', 'Release']
                && exampleCalls.indexOf('sh ./tools/check-licence-headers.sh') > exampleCalls.findIndexOf { it.startsWith('sh [Gradle: ') }
                && [MONITOR, BUILD, UNIT, NIQ, SAST, SONAR, SNAPSHOT, RD, REGRESSION, SMOKE, PERFORMANCE, DAST, RELEASE].every { resultOf(example, it) in ['PASS', 'NOT_REQUIRED'] }
                && resultOf(example, QC) == 'SKIP' && (example.html as String).contains('Pipeline') && (example.j as FakeScript).currentBuild.currentResult == 'SUCCESS',
        [failureOf(example), exampleScript.executedStages, [MONITOR, BUILD, UNIT, NIQ, SAST, SONAR, SNAPSHOT, RD, REGRESSION, SMOKE, PERFORMANCE, DAST, RELEASE, QC].collect { resultOf(example, it) }])
String documentation = new File(root, 'documentation.md').getText('UTF-8')
check('documentation.md shows examples/CustomPipeline/Jenkinsfile exactly as the file is, so the example of the chapter is the one this suite runs',
        documentation.contains("```groovy\n${exampleText}```".toString()), 'the groovy block of the chapter differs from examples/CustomPipeline/Jenkinsfile')

Closure gateFile = { Map r -> ((r.j as FakeScript).jsonFiles['release-gate.json'] ?: [:]) as Map }
Closure notRunOf = { List<String> stages -> stages.collect { "stage '${it}' was not run by this pipeline".toString() } }
String withoutDynamic = declarative(qcParameter, [stageOf(MONITOR, 'monitorSources(pipelineKeys: KEYS)'), stageOf(BUILD, 'buildArtifacts(pipelineKeys: KEYS)'),
                                                  stageOf('Static analysis', 'staticAnalysis(pipelineKeys: KEYS)'), stageOf(SNAPSHOT, 'nexusSnapshotDelivery(pipelineKeys: KEYS)'),
                                                  stageOf(RD, 'lowerRegionDeployment(pipelineKeys: KEYS)'), stageOf(RELEASE, 'nexusReleaseDelivery(pipelineKeys: KEYS)'),
                                                  stageOf(QC, 'higherEnvironmentDeployment(pipelineKeys: KEYS)')], [finishAlways])
Map skippedTests = custom(withoutDynamic, [name: 'a full pipeline without the tests and DAST'])
check('release gate of a pipeline of its own design: a full pipeline that never calls the tests and DAST releases nothing and does not deploy to the higher test region, ' +
        'the gate names each stage that did not run, and configure() names the steps the gate needs',
        !failureOf(skippedTests) && resultOf(skippedTests, RELEASE) == 'BLOCKED' && resultOf(skippedTests, QC) == 'BLOCKED'
                && (gateFile(skippedTests).violations as List).containsAll(notRunOf([REGRESSION, SMOKE, PERFORMANCE, DAST]))
                && !(gateFile(skippedTests).violations as List).any { String v -> [UNIT, NIQ, SAST, SONAR, RD].any { v == "stage '${it}' was not run by this pipeline".toString() } }
                && apiLines(skippedTests).contains("[API] configure: the release gate needs these steps in this build: ${allSteps.join(', ')}".toString())
                && (skippedTests.j as FakeScript).currentBuild.currentResult == 'UNSTABLE',
        [failureOf(skippedTests), resultOf(skippedTests, RELEASE), resultOf(skippedTests, QC), gateFile(skippedTests).violations] + apiLines(skippedTests))

Map leftOut = custom(withoutDynamic, [name: 'OneView lets the pipeline leave out the tests and DAST', pipeline: [optionalSteps: ['regressionTests', 'smokeTests', 'performanceTests', 'dast']]])
check('release gate of a pipeline of its own design: with the tests and DAST among the steps OneView lets the pipeline leave out, the same pipeline releases and deploys to the higher test region, ' +
        'and configure() names what it may leave out',
        !failureOf(leftOut) && resultOf(leftOut, RELEASE) in ['PASS', 'NOT_REQUIRED'] && resultOf(leftOut, QC) in ['PASS', 'NOT_REQUIRED'] && gateFile(leftOut).allowed == true
                && apiLines(leftOut).contains('[API] configure: the release gate needs these steps in this build: unitTests, dependenciesScan, sast, sonarQube, lowerRegionDeployment' +
                ' - OneView lets this pipeline leave out regressionTests, smokeTests, performanceTests, dast'),
        [failureOf(leftOut), resultOf(leftOut, RELEASE), resultOf(leftOut, QC), gateFile(leftOut)] + apiLines(leftOut))

Map twoKeys = custom(withoutDynamic, [name: 'two keys, each with its own steps to leave out',
                                      pipelines: [[optionalSteps: ['regressionTests', 'smokeTests', 'performanceTests', 'dast']], [optionalSteps: ['smokeTests', 'performanceTests', 'dast', 'nightlyTests']]]])
check('release gate of a pipeline of its own design: with two keys a step may be left out only when the pipelines of both keys allow it, ' +
        'and a name that is no step gets a [WARN] line and is ignored',
        !failureOf(twoKeys) && resultOf(twoKeys, RELEASE) == 'BLOCKED' && (gateFile(twoKeys).violations as List).findAll { (it as String).endsWith('was not run by this pipeline') } == notRunOf([REGRESSION])
                && apiLines(twoKeys).contains('[API] configure: the release gate needs these steps in this build: unitTests, dependenciesScan, sast, sonarQube, lowerRegionDeployment, regressionTests' +
                ' - OneView lets this pipeline leave out smokeTests, performanceTests, dast')
                && apiLines(twoKeys).contains("[WARN] [API] configure: OneView lets this pipeline leave out nightlyTests, which is no step the release gate asks for - ignored; the steps are ${allSteps.join(', ')}".toString()),
        [failureOf(twoKeys), resultOf(twoKeys, RELEASE), gateFile(twoKeys).violations] + apiLines(twoKeys))

Map securityWithoutSast = custom(declarative('', [stageOf(MONITOR, 'monitorSources(pipelineKeys: KEYS)'), stageOf(BUILD, 'buildArtifacts(pipelineKeys: KEYS)'),
                                                  stageOf(UNIT, 'unitTests(pipelineKeys: KEYS)'), stageOf(NIQ, 'dependenciesScan(pipelineKeys: KEYS)'),
                                                  stageOf(SONAR, 'sonarQube(pipelineKeys: KEYS)')], [finishAlways]),
        [name: 'a security pipeline without SAST', var: 'devSecOpsSecurityPipeline', job: 'CertScanner-security-pipeline', params: [:]])
check('release gate of a pipeline of its own design: a security pipeline that never calls SAST writes the missing stage into release-gate.json, ' +
        'so the extended pipeline that copies it cannot release either',
        !failureOf(securityWithoutSast) && gateFile(securityWithoutSast).allowed == false && (gateFile(securityWithoutSast).violations as List) == notRunOf([SAST]),
        [failureOf(securityWithoutSast), gateFile(securityWithoutSast)])

String qcOnly = """def KEYS = [__KEYS__]
def run = devSecOpsStepApi.configure(pipelineKeys: KEYS)
node('linux-agent') {
    devSecOpsStepApi.monitorSources(pipelineKeys: KEYS)
    echo "OUT \${devSecOpsStepApi.higherEnvironmentDeployment(pipelineKeys: KEYS__QC__).result}"
}
"""
Closure qcRun = { String name, String options, Map params ->
    custom(qcOnly.replace('__QC__', options), [name: name, params: params, pipeline: [optionalSteps: allSteps], configure: { Map p -> p.remove('backend-api') }])
}
Map qcTicked = qcRun('QC, DEPLOY_HIGHER_ENV ticked', '', [DEPLOY_HIGHER_ENV: true])
Map qcUnticked = qcRun('QC, DEPLOY_HIGHER_ENV not ticked', '', [DEPLOY_HIGHER_ENV: false])
Map qcNoParameter = qcRun('QC, no parameter', '', [:])
Map qcForced = qcRun('QC, no parameter, deployHigherEnv true', ', deployHigherEnv: true', [:])
Map qcRefused = qcRun('QC, ticked, deployHigherEnv false', ', deployHigherEnv: false', [DEPLOY_HIGHER_ENV: true])
Map qcSame = qcRun('QC, ticked, deployHigherEnv true', ', deployHigherEnv: true', [DEPLOY_HIGHER_ENV: true])
Map qcWrong = qcRun('QC, ticked, deployHigherEnv yes', ", deployHigherEnv: 'yes'", [DEPLOY_HIGHER_ENV: true])
List<Map> qcRuns = [qcTicked, qcUnticked, qcNoParameter, qcForced, qcRefused, qcSame, qcWrong]
Closure deployed = { Map r -> outcomes(r) == ['PASS'] || outcomes(r) == ['NOT_REQUIRED'] }
check('higherEnvironmentDeployment(): it deploys only when DEPLOY_HIGHER_ENV of the build is ticked, or the call says deployHigherEnv: true, and the release gate is open; ' +
        'otherwise the stage is skipped and the console says why',
        qcRuns.every { !it.crash } && deployed(qcTicked) && deployed(qcForced) && deployed(qcSame) && deployed(qcWrong)
                && [qcUnticked, qcNoParameter, qcRefused].every { outcomes(it) == ['SKIP'] }
                && apiLines(qcUnticked).contains('[API] higherEnvironmentDeployment: DEPLOY_HIGHER_ENV is not ticked - nothing is deployed')
                && apiLines(qcNoParameter).contains('[API] higherEnvironmentDeployment: the build has no parameter DEPLOY_HIGHER_ENV and the call no deployHigherEnv: true - nothing is deployed')
                && apiLines(qcRefused).contains('[API] higherEnvironmentDeployment: deployHigherEnv is false - nothing is deployed')
                && apiLines(qcSame).contains('[INFO] [API] higherEnvironmentDeployment: deployHigherEnv: true equals the default - the parameter can be removed')
                && apiLines(qcWrong).contains("[WARN] [API] higherEnvironmentDeployment: deployHigherEnv 'yes' is not true or false - the default true is used"),
        qcRuns.collect { [it.crash, outcomes(it), apiLines(it).drop(2)] })

File extendedExampleFile = new File(root, 'examples/CustomExtendedPipeline/Jenkinsfile')
String extendedExampleText = extendedExampleFile.getText('UTF-8')
Closure extendedExampleRun = { Map spec ->
    ScenarioRunner.runPipeline([var: 'devSecOpsExtendedPipeline', fail: false, job: 'CertScanner-custom-extended-pipeline', dastDisabledFor: 'backend-api',
                                jenkinsfileText: { Map jenkinsfile -> extendedExampleText.replace("'<key from OneView>'", "'${(jenkinsfile.pipelineKeys as List)[0]}'".toString()) }] + spec, context)
}
List<String> extendedExampleStages = ['Sources', 'Download from Nexus', 'Deploy to the lower test region', 'DAST, regression, smoke and performance tests', 'Deploy to the higher test region']
Map extendedExample = extendedExampleRun([name: 'examples/CustomExtendedPipeline/Jenkinsfile', buildNumber: 561, params: [DEPLOY_HIGHER_ENV: true, RUN_SECURITY_STEPS_IN_PARALLEL: true]])
check('examples/CustomExtendedPipeline/Jenkinsfile runs as it is: the lower test region deployment, then, with RUN_SECURITY_STEPS_IN_PARALLEL ticked, DAST, regression, smoke and performance tests ' +
        'at the same time, then, with DEPLOY_HIGHER_ENV ticked and every stage of the security and the extended pipeline green, the higher test region deployment',
        !failureOf(extendedExample) && extendedExampleText.count("'<key from OneView>'") == 1
                && (extendedExample.var as FakeCpsScript).executedStages == extendedExampleStages
                && [RD, REGRESSION, SMOKE, PERFORMANCE, DAST, QC].every { resultOf(extendedExample, it) in ['PASS', 'NOT_REQUIRED'] }
                && extendedExampleText.contains("booleanParam(name: 'RUN_SECURITY_STEPS_IN_PARALLEL', defaultValue: false,")
                && logOf(extendedExample).contains('[DYNAMIC] Regression, Smoke and Performance tests and DAST run at the same time (the build parameter RUN_SECURITY_STEPS_IN_PARALLEL is ticked)')
                && logOf(extendedExample).any { it.startsWith('[PARALLEL] Dynamic analysis') }
                && gateFile(extendedExample).allowed == true && (extendedExample.j as FakeScript).currentBuild.currentResult == 'SUCCESS',
        [failureOf(extendedExample), (extendedExample.var as FakeCpsScript).executedStages, [RD, REGRESSION, SMOKE, PERFORMANCE, DAST, QC].collect { resultOf(extendedExample, it) }])
Map extendedExampleUnticked = extendedExampleRun([name: 'examples/CustomExtendedPipeline/Jenkinsfile, not ticked', buildNumber: 562, params: [DEPLOY_HIGHER_ENV: false]])
Map extendedExampleOrange = extendedExampleRun([name: 'examples/CustomExtendedPipeline/Jenkinsfile, orange security pipeline', buildNumber: 563, params: [DEPLOY_HIGHER_ENV: true],
                                                upstreamViolations: ['gui SAST (AppScan) high 3 > 0']])
check('examples/CustomExtendedPipeline/Jenkinsfile: without the ticks DAST and the tests run one after another, the default, and the higher test region is not deployed, ' +
        'and with an orange security pipeline the release gate keeps it closed',
        !failureOf(extendedExampleUnticked) && resultOf(extendedExampleUnticked, QC) == 'SKIP'
                && logOf(extendedExampleUnticked).contains(dynamicDefault) && !logOf(extendedExampleUnticked).any { it.startsWith('[PARALLEL] Dynamic analysis') }
                && !callsOf(extendedExampleUnticked).contains('parallel 4')
                && apiLines(extendedExampleUnticked).contains('[API] higherEnvironmentDeployment: DEPLOY_HIGHER_ENV is not ticked - nothing is deployed')
                && !failureOf(extendedExampleOrange) && resultOf(extendedExampleOrange, QC) == 'BLOCKED'
                && apiLines(extendedExampleOrange).contains('[API] higherEnvironmentDeployment: the release gate is closed - nothing is deployed'),
        [failureOf(extendedExampleUnticked), resultOf(extendedExampleUnticked, QC), failureOf(extendedExampleOrange), resultOf(extendedExampleOrange, QC)])
check('documentation.md shows examples/CustomExtendedPipeline/Jenkinsfile exactly as the file is',
        documentation.contains("```groovy\n${extendedExampleText}```".toString()), 'the groovy block of the chapter differs from examples/CustomExtendedPipeline/Jenkinsfile')

println "\n${failures == 0 ? 'ALL STEP API SCENARIOS PASSED' : failures + ' STEP API SCENARIO CHECK(S) FAILED'}"
System.exit(failures == 0 ? 0 : 1)
