import groovy.transform.Field

@Field String  _type = ''
@Field boolean _prepared = false
@Field boolean _appScanReady = false
@Field boolean _staticDecorated = false

def configure(Map args = [:]) {
    Map call = args ?: [:]
    def given = call.pipelineKeys ?: call.pipelineKey
    if (!given) {
        error "[API] configure: no pipeline key. Every call of devSecOpsStepApi carries the pipeline key of OneView: " +
                "devSecOpsStepApi.configure(pipelineKey: '<key from OneView>')"
    }
    List types = ['full', 'security', 'extended', 'sast', 'nexusiq']
    String registered = devSecOpsApi.pipelineTypeOf(given)
    if (!(registered in types)) {
        error "[API] configure: the key configures a '${registered}' pipeline in OneView and the library knows ${types.join(', ')}: ask the DevSecOps team"
    }
    Map config = [:]
    config.putAll(call)
    config.remove('failPipelineIfStepFail')
    _type = registered
    _prepared = false
    _appScanReady = false
    _staticDecorated = false
    devSecOpsApi.validateConfig(registered, config)
    devSecOpsApi.configure(registered, config)
    Map pipeline = devSecOpsApi.pipelineConfig()
    echo "[API] configure: ${registered} pipeline of OneView, services ${pipeline.projectNames}, agents ${pipeline.agentNames}"
    _requireSteps(registered)
    return [type: registered, projectNames: pipeline.projectNames, agentNames: pipeline.agentNames, securityPipeline: pipeline.securityPipeline]
}

def monitorSources(Map args = [:]) {
    return _step('monitorSources', ['Monitor source changes (download sources)'], ['checkoutScm', 'setupJava', 'skipDeploymentRepo', 'copyArtifactsFrom'], args) { Map options ->
        _monitor('monitorSources', options)
    }
}

def nodeBuild(Map args = [:]) {
    return _step('nodeBuild', ['Node.js build'], [], args) { Map options ->
        if (devSecOpsApi.nodeBuildRequired()) {
            devSecOpsSteps.nodeBuild(devSecOpsApi)
        } else {
            echo "[API] nodeBuild: no service of this run needs a Node.js build - nothing to do"
        }
    }
}

def buildArtifacts(Map args = [:]) {
    return _step('buildArtifacts', ['Build artifact'], [], args) { Map options ->
        devSecOpsSteps.buildArtifacts(devSecOpsApi)
    }
}

def unitTests(Map args = [:]) {
    return _step('unitTests', ['Unit tests'], [], args) { Map options ->
        devSecOpsSteps.unitTests(devSecOpsApi)
    }
}

def dependenciesScan(Map args = [:]) {
    return _step('dependenciesScan', ['Dependencies scan (Nexus IQ)'], [], args) { Map options ->
        devSecOpsSteps.dependenciesScan(devSecOpsApi)
    }
}

def sast(Map args = [:]) {
    Map outcome = _step('sast', ['SAST - Static Application Security Tests - HCL AppScan'], [], args) { Map options ->
        devSecOpsSteps.sast(devSecOpsApi)
    }
    _appScanReady = true
    return outcome
}

def sonarQube(Map args = [:]) {
    Map outcome = _step('sonarQube', ['SCA (SonarQube)'], [], args) { Map options ->
        devSecOpsSteps.sonarQube(devSecOpsApi)
    }
    if (!devSecOpsApi.parallelScans()) _staticDecorated = true
    return outcome
}

def staticAnalysis(Map args = [:]) {
    List stages = ['Unit tests', 'Dependencies scan (Nexus IQ)', 'SAST - Static Application Security Tests - HCL AppScan', 'SCA (SonarQube)']
    Map outcome = _step('staticAnalysis', stages, ['parallel'], args) { Map options ->
        if (_flag('staticAnalysis', options, 'parallel', false)) devSecOpsApi.requestParallel('staticAnalysis')
        devSecOpsSteps.staticAnalysis(devSecOpsApi)
    }
    _appScanReady = true
    _staticDecorated = true
    return outcome
}

def decorateStaticPullRequests(Map args = [:]) {
    boolean published = _staticDecorated
    Map outcome = _step('decorateStaticPullRequests', [], [], args) { Map options ->
        if (published) {
            echo "[API] decorateStaticPullRequests: the static security pull request of this run is already published - nothing to do"
        } else {
            devSecOpsSteps.decorateStaticPullRequests(devSecOpsApi)
        }
    }
    _staticDecorated = true
    return outcome
}

def nexusSnapshotDelivery(Map args = [:]) {
    return _step('nexusSnapshotDelivery', ['Nexus delivery (Static analysis passed)'], [], args) { Map options ->
        devSecOpsSteps.nexusSnapshotDelivery(devSecOpsApi)
    }
}

def pullNexusSnapshot(Map args = [:]) {
    return _step('pullNexusSnapshot', ['Download artifacts from Nexus Repo'], [], args) { Map options ->
        devSecOpsSteps.pullNexusSnapshot(devSecOpsApi)
    }
}

def lowerRegionDeployment(Map args = [:]) {
    return _step('lowerRegionDeployment', ['Lower test region deployment'], ['vmMode'], args) { Map options ->
        String given = ((options.vmMode ?: '') as String).trim()
        String vmMode = 'dod'
        if (given && !(given in ['dod', 'ssh'])) {
            echo "[WARN] [API] lowerRegionDeployment: vmMode '${given}' is not dod or ssh - the default dod is used"
        } else if (given == 'dod') {
            echo "[INFO] [API] lowerRegionDeployment: vmMode: dod equals the default - the parameter can be removed"
        } else if (given) {
            vmMode = given
        }
        devSecOpsSteps.lowerRegionDeployment(devSecOpsApi, vmMode)
    }
}

def regressionTests(Map args = [:]) {
    return _step('regressionTests', ['Regression tests (>60% user stories coverage)'], [], args) { Map options ->
        devSecOpsSteps.regressionTests(devSecOpsApi)
    }
}

def smokeTests(Map args = [:]) {
    return _step('smokeTests', ['Smoke tests'], [], args) { Map options ->
        devSecOpsSteps.smokeTests(devSecOpsApi)
    }
}

def performanceTests(Map args = [:]) {
    return _step('performanceTests', ['Performance tests'], [], args) { Map options ->
        devSecOpsSteps.performanceTests(devSecOpsApi)
    }
}

def dast(Map args = [:]) {
    boolean toolsMissing = !_appScanReady
    Map outcome = _step('dast', ['DAST - Dynamic Application Security Tests - HCL AppScan'], ['setupTools'], args) { Map options ->
        boolean setupTools = _flag('dast', options, 'setupTools', toolsMissing)
        devSecOpsSteps.dast(devSecOpsApi, [setupTools: setupTools])
    }
    _appScanReady = true
    return outcome
}

def dynamicAnalysis(Map args = [:]) {
    boolean toolsMissing = !_appScanReady
    List stages = ['Regression tests (>60% user stories coverage)', 'Smoke tests', 'Performance tests', 'DAST - Dynamic Application Security Tests - HCL AppScan']
    Map outcome = _step('dynamicAnalysis', stages, ['setupTools', 'parallel'], args) { Map options ->
        boolean setupTools = _flag('dynamicAnalysis', options, 'setupTools', toolsMissing)
        if (_flag('dynamicAnalysis', options, 'parallel', false)) devSecOpsApi.requestParallel('dynamicAnalysis')
        devSecOpsSteps.dynamicAnalysis(devSecOpsApi, [setupTools: setupTools])
    }
    _appScanReady = true
    return outcome
}

def nexusReleaseDelivery(Map args = [:]) {
    String stage = 'Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities'
    return _step('nexusReleaseDelivery', [stage], [], args) { Map options ->
        if (devSecOpsApi.releaseAllowed(stage)) {
            devSecOpsSteps.nexusReleaseDelivery(devSecOpsApi)
        } else {
            echo "[API] nexusReleaseDelivery: the release gate is closed - nothing is released"
        }
    }
}

def higherEnvironmentDeployment(Map args = [:]) {
    String stage = 'Higher test environment deployment'
    return _step('higherEnvironmentDeployment', [stage], ['deployHigherEnv'], args) { Map options ->
        def parameter = params.DEPLOY_HIGHER_ENV
        boolean ticked = parameter != null && (parameter as String).trim().toLowerCase() == 'true'
        boolean chosen = _flag('higherEnvironmentDeployment', options, 'deployHigherEnv', ticked)
        if (!chosen) {
            String given = options.deployHigherEnv == null ? '' : (options.deployHigherEnv as String).trim().toLowerCase()
            String why = given == 'false' ? 'deployHigherEnv is false' :
                    (parameter == null ? 'the build has no parameter DEPLOY_HIGHER_ENV and the call no deployHigherEnv: true' : 'DEPLOY_HIGHER_ENV is not ticked')
            echo "[API] higherEnvironmentDeployment: ${why} - nothing is deployed"
        } else if (devSecOpsApi.releaseAllowed(stage)) {
            devSecOpsSteps.higherEnvironmentDeployment(devSecOpsApi)
        } else {
            echo "[API] higherEnvironmentDeployment: the release gate is closed - nothing is deployed"
        }
    }
}

def releaseAllowed(Map args = [:]) {
    Map call = args ?: [:]
    _configured('releaseAllowed')
    devSecOpsApi.verifyPipelineKey(call.pipelineKeys ?: call.pipelineKey, 'releaseAllowed')
    Map options = _options('releaseAllowed', call, ['stage'])
    _prepare('releaseAllowed')
    List stages = ['Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities', 'Higher test environment deployment']
    String given = ((options.stage ?: '') as String).trim()
    String stage = stages[0] as String
    if (given && !(given in stages)) {
        echo "[WARN] [API] releaseAllowed: stage '${given}' is not one of the two release stages - the default '${stage}' is used"
    } else if (given == stage) {
        echo "[INFO] [API] releaseAllowed: stage '${given}' equals the default - the parameter can be removed"
    } else if (given) {
        stage = given
    }
    return devSecOpsApi.releaseAllowed(stage)
}

def runExtendedPipeline(Map args = [:]) {
    return _step('runExtendedPipeline', [], [], args) { Map options ->
        devSecOpsApi.runExtendedPipeline()
    }
}

def finish(Map args = [:]) {
    Map call = args ?: [:]
    _configured('finish')
    def refused = null
    try {
        devSecOpsApi.verifyPipelineKey(call.pipelineKeys ?: call.pipelineKey, 'finish')
    } catch (Exception e) {
        if (e.getClass().getName().endsWith('FlowInterruptedException')) throw e
        refused = e
        echo "[API] finish: ${e.getMessage()} - the report, the metrics and the cleanup of the run are still written, then the build fails with this reason"
    }
    Map options = _options('finish', call, ['artifacts'])
    if (_flag('finish', call, 'failPipelineIfStepFail', false)) {
        echo "[INFO] [API] finish: failPipelineIfStepFail has no effect on this step, it ends no stage"
    }
    Map standard = [security: 'report/pipeline-report.html,appscan-report*.html,pipeline-config.yaml,release-gate.json,build.tag,nexus-delivery.json',
                    sast    : 'report/pipeline-report.html,appscan-report*.html',
                    nexusiq : 'report/pipeline-report.html']
    Map finishOptions = [type: (_type == 'full' ? '' : _type)]
    String artifacts = ((options.artifacts ?: standard[_type] ?: '') as String).trim()
    if (artifacts) finishOptions.artifacts = artifacts
    devSecOpsApi.finishPipeline(finishOptions)
    if (refused != null) throw refused
    return [step: 'finish', result: 'PASS', stages: [:]]
}

private void _requireSteps(String type) {
    Map stageOf = [unitTests            : 'Unit tests',
                   dependenciesScan     : 'Dependencies scan (Nexus IQ)',
                   sast                 : 'SAST - Static Application Security Tests - HCL AppScan',
                   sonarQube            : 'SCA (SonarQube)',
                   lowerRegionDeployment: 'Lower test region deployment',
                   regressionTests      : 'Regression tests (>60% user stories coverage)',
                   smokeTests           : 'Smoke tests',
                   performanceTests     : 'Performance tests',
                   dast                 : 'DAST - Dynamic Application Security Tests - HCL AppScan']
    List staticSteps = ['unitTests', 'dependenciesScan', 'sast', 'sonarQube']
    List extendedSteps = ['lowerRegionDeployment', 'regressionTests', 'smokeTests', 'performanceTests', 'dast']
    Map byType = [full: staticSteps + extendedSteps, security: staticSteps, extended: extendedSteps, sast: ['sast'], nexusiq: ['dependenciesScan']]
    List known = []
    known.addAll(stageOf.keySet())
    Map optional = devSecOpsApi.optionalSteps(known)
    List required = []
    List left = []
    List stages = []
    for (def step : ((byType[type] ?: []) as List)) {
        if ((optional.steps as List).contains(step)) {
            left << step
        } else {
            required << step
            stages << stageOf[step]
        }
    }
    devSecOpsApi.requireStages(stages)
    List unknown = optional.unknown as List
    if (unknown) {
        echo "[WARN] [API] configure: OneView lets this pipeline leave out ${unknown.join(', ')}, which ${unknown.size() == 1 ? 'is no step' : 'are no steps'} the release gate asks for - ignored; " +
                "the steps are ${known.join(', ')}"
    }
    String leftOut = left ? " - OneView lets this pipeline leave out ${left.join(', ')}" : ''
    echo "[API] configure: the release gate needs these steps in this build: ${required ? required.join(', ') : 'none'}${leftOut}"
}

private void _configured(String step) {
    if (!_type) {
        error "[API] ${step}: the run is not configured. Call devSecOpsStepApi.configure(pipelineKey: '<key from OneView>') before the first step"
    }
}

private void _prepare(String step) {
    if (_prepared) return
    echo "[INFO] [API] ${step}: monitorSources has not run in this pipeline yet - it runs first, with its defaults"
    _monitor(step, [:])
}

private void _monitor(String step, Map options) {
    boolean scanOnly = _type in ['sast', 'nexusiq']
    Map chosen = [checkoutScm       : _flag(step, options, 'checkoutScm', scanOnly),
                  setupJava         : _flag(step, options, 'setupJava', scanOnly),
                  skipDeploymentRepo: _flag(step, options, 'skipDeploymentRepo', scanOnly)]
    String upstream = (_type == 'extended' ? (devSecOpsApi.pipelineConfig().securityPipeline ?: '') : '') as String
    if (options.containsKey('copyArtifactsFrom') && options.copyArtifactsFrom != null) {
        String given = (options.copyArtifactsFrom as String).trim()
        if (given && given == upstream) {
            echo "[INFO] [API] ${step}: copyArtifactsFrom '${given}' equals the security pipeline of the key in OneView - the parameter can be removed"
        }
        upstream = given
    }
    if (upstream) chosen.copyArtifactsFrom = upstream
    devSecOpsSteps.monitorSources(devSecOpsApi, chosen)
    _prepared = true
}

private Map _options(String step, Map call, List known) {
    List reserved = ['pipelineKey', 'pipelineKeys', 'failPipelineIfStepFail']
    List names = []
    names.addAll(call.keySet())
    Map options = [:]
    List unknown = []
    for (def name : names) {
        String text = name as String
        if (reserved.contains(text)) continue
        if (known.contains(text)) {
            options[text] = call[name]
        } else {
            unknown << text
        }
    }
    if (unknown) {
        echo "[WARN] [API] ${step}: ${unknown.join(', ')} ${unknown.size() == 1 ? 'is not a parameter' : 'are not parameters'} of this step and ${unknown.size() == 1 ? 'is' : 'are'} ignored - " +
                "its parameters are ${(reserved + known).join(', ')}"
    }
    return options
}

private boolean _flag(String step, Map call, String name, boolean fallback) {
    if (!call.containsKey(name) || call[name] == null) return fallback
    String text = (call[name] as String).trim().toLowerCase()
    if (!(text in ['true', 'false'])) {
        echo "[WARN] [API] ${step}: ${name} '${call[name]}' is not true or false - the default ${fallback} is used"
        return fallback
    }
    boolean value = text == 'true'
    if (value == fallback) {
        echo "[INFO] [API] ${step}: ${name}: ${value} equals the default - the parameter can be removed"
    }
    return value
}

private Map _step(String step, List stages, List known, Map args, Closure body) {
    Map call = args ?: [:]
    _configured(step)
    devSecOpsApi.verifyPipelineKey(call.pipelineKeys ?: call.pipelineKey, step)
    Map options = _options(step, call, known)
    boolean failPipeline = _flag(step, call, 'failPipelineIfStepFail', false)
    if (step != 'monitorSources') _prepare(step)
    body(options)
    return _outcome(step, stages, failPipeline)
}

private Map _outcome(String step, List stages, boolean failPipeline) {
    List order = ['FAIL', 'BLOCKED', 'WARN', 'PASS', 'NOT_REQUIRED', 'SKIP']
    Map results = [:]
    List failed = []
    List failedNames = []
    String worst = stages ? 'SKIP' : 'PASS'
    for (def stage : stages) {
        String name = stage as String
        String status = devSecOpsApi.stageStatus(name)
        results[name] = status
        if (order.contains(status) && order.indexOf(status) < order.indexOf(worst)) worst = status
        if (status in ['FAIL', 'BLOCKED', 'WARN']) {
            failed << "'${name}' is ${status}".toString()
            failedNames << name
        }
    }
    if (failPipeline && !stages) {
        echo "[INFO] [API] ${step}: failPipelineIfStepFail has no effect on this step, it ends no stage"
    }
    if (failPipeline && failed) {
        String note = 'The pipeline was stopped after this step: failPipelineIfStepFail is true.'
        for (def stage : failedNames) {
            String name = stage as String
            String reason = devSecOpsApi.stageReason(name)
            if (!reason.contains(note)) devSecOpsApi.stageError(name, reason ? "${reason} ${note}".toString() : note)
        }
        error "[API] ${step}: ${failed.join(', ')} - the pipeline stops because failPipelineIfStepFail is true"
    }
    return [step: step, result: worst, stages: results]
}
