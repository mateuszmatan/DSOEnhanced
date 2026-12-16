import devsecops.test.FakeCpsScript
import devsecops.test.FakeScript
import devsecops.test.ScenarioRunner
import groovy.json.JsonSlurperClassic

File root = new File(args.length > 0 ? args[0] : '.').canonicalFile
File oneViewFixture = new File(root, 'test/fixtures/oneview/certscanner-gui-full.json')
String securityJob = 'DevSecOps/CertScanner-security-pipeline'

String MONITOR = 'Monitor source changes (download sources)'
String BUILD = 'Build artifact'
String UNIT = 'Unit tests'
String NIQ = 'Dependencies scan (Nexus IQ)'
String SAST = 'SAST - Static Application Security Tests - HCL AppScan'
String SONAR = 'SCA (SonarQube)'
String SNAPSHOT = 'Nexus delivery (Static analysis passed)'
String RD = 'Lower test region deployment'
String REGRESSION = 'Regression tests (>60% user stories coverage)'
String SMOKE = 'Smoke tests'
String PERFORMANCE = 'Performance tests'
String DAST = 'DAST - Dynamic Application Security Tests - HCL AppScan'
String RELEASE = 'Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities'
String QC = 'Higher test environment deployment'
List<String> beforeTheGate = [MONITOR, BUILD, UNIT, NIQ, SAST, SONAR, SNAPSHOT, RD, REGRESSION, SMOKE, PERFORMANCE, DAST]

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
    ['gui'        : [coverage: [82.4, 824, 176], niq: [0, 0, 0], sast: [0, 0, 0, 5], sonar: [0, 0, 0, 1, 'OK'], dast: [0, 0, 0, 2]],
     'backend-api': [coverage: [84.0, 840, 160], niq: [0, 0, 0], sast: fail ? [0, 1, 2, 3] : [0, 0, 0, 2], sonar: [0, 0, 0, 0, 'OK'], dast: [0, 0, 0, 1]]]
}
List<String> secretResources = ['a2a-certs/a2a.sh', 'a2a-certs/get-a2a-password.sh', 'a2a-certs/loginfile.sh',
                                 'a2a-certs/PROXY_ASOCJenk.cert.pem', 'a2a-certs/PROXY_ASOCJenk.key.pem', 'a2a-certs/PROXY_ASOCJenk.keypsw']
Map context = [root           : root, defaultsText: new File(root, 'test/fixtures/defaults.yaml').text,
               configText     : new File(root, 'test/fixtures/CertScanner/config.yaml').text, securityJob: securityJob, dataFor: dataFor,
               issuesHtml     : issuesHtml, secretResources: secretResources, archive: { Map projects, Map s -> },
               platform       : oneViewFixture.isFile() ? (new JsonSlurperClassic().parseText(oneViewFixture.text) as Map).platform as Map : [:],
               variants       : [devSecOpsPipeline: 'full', devSecOpsSecurityPipeline: 'security', devSecOpsExtendedPipeline: 'extended']]

Closure resultOf = { Map r, String stage ->
    def lib = (r.var as FakeCpsScript).globals['devSecOpsApi']
    lib == null ? 'no devSecOpsApi' : (lib._state.stageResults[stage] ?: 'SKIP') as String
}
Closure failureOf = { Map r -> ([r.crash] + (r.var as FakeCpsScript).stageFailures + (r.var as FakeCpsScript).postFailures).findAll { it }.join(' | ') }
Closure callsOf = { Map r -> (r.j as FakeScript).calls }
Closure stagesOf = { Map r -> (r.var as FakeCpsScript).executedStages }
Closure gateOf = { Map r -> ((r.j as FakeScript).jsonFiles['release-gate.json'] ?: [:]) as Map }

File exampleFile = new File(root, 'examples/CustomPipelineWithoutPortal/Jenkinsfile')
String exampleText = exampleFile.getText('UTF-8')
Closure example = { Map spec ->
    ScenarioRunner.runPipeline([var: 'devSecOpsPipeline', keyless: true, fail: false, job: 'CertScanner-own-pipeline', params: [DEPLOY_HIGHER_ENV: true],
                                files: ['devsecops_config.yaml': null], jenkinsfileText: { Map jenkinsfile -> exampleText }] + spec, context)
}
List<String> teamStages = ['Sources', 'Build', 'Licence headers', 'Static analysis', 'Snapshot to Nexus', 'Deploy to the lower test region', 'Tests and DAST']

[[name: 'one after another', parallel: false, buildNumber: 571], [name: 'at the same time', parallel: true, sameTime: true, buildNumber: 572],
 [name: 'at the same time because RUN_SECURITY_STEPS_IN_PARALLEL is ticked', parallel: false, sameTime: true, buildNumber: 575,
  params: [DEPLOY_HIGHER_ENV: true, RUN_SECURITY_STEPS_IN_PARALLEL: true]]].each { Map mode ->
    Map green = example(mode)
    List<String> calls = callsOf(green)
    check("examples/CustomPipelineWithoutPortal/Jenkinsfile runs as it is, static analysis and tests ${mode.name}: its nine stages run in their order, " +
            'the stage of the team runs between the build and the static analysis, every stage of the library is green, the release gate is open, ' +
            'and the higher test region is deployed because DEPLOY_HIGHER_ENV is ticked',
            !failureOf(green) && stagesOf(green) == teamStages + ['Release', 'Deploy to the higher test region']
                    && calls.indexOf('sh ./tools/check-licence-headers.sh') > calls.findIndexOf { it.startsWith('sh [Maven: ') }
                    && beforeTheGate.every { resultOf(green, it) in ['PASS', 'NOT_REQUIRED'] }
                    && resultOf(green, RELEASE) in ['PASS', 'NOT_REQUIRED'] && resultOf(green, QC) == 'PASS'
                    && gateOf(green).allowed == true && (green.html as String).contains('Pipeline')
                    && (green.j as FakeScript).currentBuild.currentResult == 'SUCCESS',
            [failureOf(green), stagesOf(green), (beforeTheGate + [RELEASE, QC]).collect { resultOf(green, it) }, gateOf(green)])
    check("examples/CustomPipelineWithoutPortal/Jenkinsfile, static analysis and tests ${mode.name}: each of the two groups is ${mode.sameTime ? 'handed to parallel once' : 'run without parallel'}, " +
            'and Jenkins shows its four checks once inside the stage of the team',
            [['Unit tests', 'Nexus IQ', 'AppScan', 'SonarQube'], ['Regression tests', 'Smoke tests', 'Performance tests', 'DAST']].every { List<String> branches ->
                (green.j as FakeScript).parallelGroups.count { it == branches } == (mode.sameTime ? 1 : 0)
            } && (green.j as FakeScript).nestedStages.collect { String shown -> shown.contains(' > ') ? shown.substring(shown.indexOf(' > ') + 3) : shown } == [UNIT, NIQ, SAST, SONAR, REGRESSION, SMOKE, PERFORMANCE, DAST],
            [(green.j as FakeScript).parallelGroups, (green.j as FakeScript).nestedStages])
}

Map unticked = example([name: 'not ticked', parallel: false, buildNumber: 573, params: [DEPLOY_HIGHER_ENV: false]])
check('examples/CustomPipelineWithoutPortal/Jenkinsfile without the tick of DEPLOY_HIGHER_ENV: the release runs, the higher test region is not deployed, and the build is green',
        !failureOf(unticked) && stagesOf(unticked) == teamStages + ['Release'] && resultOf(unticked, QC) == 'SKIP' && gateOf(unticked).allowed == true
                && (unticked.j as FakeScript).currentBuild.currentResult == 'SUCCESS',
        [failureOf(unticked), stagesOf(unticked), resultOf(unticked, QC), gateOf(unticked)])

Map orange = example([name: 'SAST above the policy', parallel: false, buildNumber: 574, fail: true])
check('examples/CustomPipelineWithoutPortal/Jenkinsfile with SAST findings above the policy: the stages up to the tests run, ' +
        'the release gate is closed with its reason, and neither the release nor the higher test region runs although DEPLOY_HIGHER_ENV is ticked',
        !orange.crash && stagesOf(orange) == teamStages && resultOf(orange, SAST) == 'WARN' && resultOf(orange, RELEASE) == 'BLOCKED'
                && gateOf(orange).allowed == false && ((gateOf(orange).violations ?: []) as List).any { String.valueOf(it).contains(SAST) },
        [orange.crash, stagesOf(orange), resultOf(orange, SAST), resultOf(orange, RELEASE), resultOf(orange, QC), gateOf(orange)])

File guide = new File(root, 'docs/INTEGRATION_GUIDE.md')
check('docs/INTEGRATION_GUIDE.md shows examples/CustomPipelineWithoutPortal/Jenkinsfile exactly as the file is, so the example of the tutorial is the one this suite runs',
        guide.isFile() && guide.getText('UTF-8').contains("```groovy\n${exampleText}```".toString()),
        'the groovy block of the tutorial differs from examples/CustomPipelineWithoutPortal/Jenkinsfile')

if (failures > 0) {
    println "\n${failures} OWN PIPELINE SCENARIO(S) FAILED"
    System.exit(1)
}
println '\nALL OWN PIPELINE SCENARIOS PASSED'
