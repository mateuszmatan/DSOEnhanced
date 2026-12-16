def monitorSources(def api, Map options = [:]) {
    api.runStage('Monitor source changes (download sources)') {
        if (options.checkoutScm) {
            checkout scm
        }
        if (options.setupJava) {
            api.setupJavaVersion()
        }
        String upstream = (options.copyArtifactsFrom ?: '') as String
        if (upstream) {
            copyArtifacts(projectName: upstream, filter: 'pipeline-config.yaml,release-gate.json,build.tag,nexus-delivery.json', selector: lastSuccessful())
            api.upstreamPipeline(upstream)
        }
        api.initialize()
        api.checkoutAdditionalRepositories()
        if (!options.skipDeploymentRepo) {
            api.checkDeploymentRepos()
        }
    }
}

def nodeBuild(def api) {
    api.runStage('Node.js build') {
        api.eachProject { String projectName ->
            if (api.nodeBuildNeeded()) {
                api.nodeBuild()
            } else if (api.nodeBuildEnabled()) {
                api.notRequired("[NODE] ${projectName}: the SAST scan does not compile this service - no Node.js build")
            } else {
                api.notRequired("[NODE] ${projectName}: build.node.enabled is not set - no Node.js build")
            }
        }
    }
}

def unitTests(def api) {
    api.runStage('Unit tests') {
        api.eachProject {
            if (api.databaseBlock()) {
                api.databaseTests()
            } else {
                api.unitTests()
                api.checkCoverage()
            }
            api.unitTestsFinished()
        }
    }
}

def buildArtifacts(def api) {
    api.runStage('Build artifact') {
        api.eachProject { String projectName ->
            if (api.databaseBlock()) {
                api.databaseBuild()
            } else {
                if (api.nodeBuildNeeded()) {
                    api.nodeBuild()
                } else if (api.nodeBuildEnabled()) {
                    api.notRequired("[NODE] ${projectName}: the SAST scan does not compile this service - no Node.js build")
                } else {
                    api.notRequired("[NODE] ${projectName}: build.node.enabled is not set - no Node.js build")
                }
                api.buildArtifact()
            }
        }
    }
}

def dependenciesScan(def api) {
    api.runStage('Dependencies scan (Nexus IQ)') {
        api.awaitWorkspaceTurn('Dependencies scan (Nexus IQ)')
        api.eachProject {
            api.depVulnScan()
        }
    }
}

def staticAnalysis(def api) {
    String unit = 'Unit tests'
    String niq = 'Dependencies scan (Nexus IQ)'
    String sastStage = 'SAST - Static Application Security Tests - HCL AppScan'
    String sonar = 'SCA (SonarQube)'
    List order = [unit, niq, sastStage, sonar]
    Map checks = [
            (unit)     : { unitTests(api) },
            (niq)      : { dependenciesScan(api) },
            (sastStage): { sast(api) },
            (sonar)    : { sonarQube(api) }
    ]
    boolean sameTime = api.parallelScans()
    api.stageGroup('Static analysis') {
        if (!sameTime) {
            runInOrder(order, checks)
        } else if (api.prepareSastWorkspace()) {
            api.runInParallel('Static analysis', order, checks, [['coverage', 'unit'], ['niq'], ['sast'], ['sonar', 'sca']],
                    [(unit): 'Unit tests', (niq): 'Nexus IQ', (sastStage): 'AppScan', (sonar): 'SonarQube'])
        } else if (api.sastCompileOverrides()) {
            echo "[STATIC] ${api.sastCompileOverrides().join(', ')}: the SAST compile runs other Gradle tasks or Maven goals than the build command in the workspace, so it may not rebuild the files Nexus IQ scans: Unit tests, Nexus IQ, SAST and SonarQube run one after another"
            runInOrder(order, checks)
        } else {
            api.scanWhileSastRuns({ sastQueue(api) }, {
                unitTests(api)
                dependenciesScan(api)
                sonarQube(api)
            }, { sastResults(api) })
        }
    }
    if (sameTime) {
        decorateStaticPullRequests(api)
    }
}

def runInOrder(List order, Map checks) {
    for (int i = 0; i < order.size(); i++) {
        (checks[order[i]] as Closure).call()
    }
}

def decorateStaticPullRequests(def api) {
    api.eachProject {
        api.publishStaticSecurityPullRequest()
    }
}

def dynamicAnalysis(def api, Map options = [:]) {
    String regression = 'Regression tests (>60% user stories coverage)'
    String smoke = 'Smoke tests'
    String performance = 'Performance tests'
    String dastStage = 'DAST - Dynamic Application Security Tests - HCL AppScan'
    List order = [regression, smoke, performance, dastStage]
    Map checks = [
            (regression) : { regressionTests(api) },
            (smoke)      : { smokeTests(api) },
            (performance): { performanceTests(api) },
            (dastStage)  : { dast(api, options) }
    ]
    boolean sameTime = api.parallelTests()
    api.stageGroup('Dynamic analysis') {
        if (sameTime) {
            api.runInParallel('Dynamic analysis', order, checks, [['dast']],
                    [(regression): 'Regression tests', (smoke): 'Smoke tests', (performance): 'Performance tests', (dastStage): 'DAST'])
        } else {
            runInOrder(order, checks)
        }
    }
}

def sast(def api) {
    api.runStage('SAST - Static Application Security Tests - HCL AppScan') {
        sastQueue(api)
        sastResults(api)
    }
}

def sastQueue(def api) {
    Map config = api.pipelineConfig()
    api.appscanSetup()
    api.inSastWorkspace {
        api.eachProject {
            api.appscanResolveSourceDir()
            api.appscanLogin()
            api.appscanGenerateIRX()
            api.appscanQueue(config)
        }
    }
}

def sastResults(def api) {
    api.eachProject {
        api.appscanLogin()
        api.appscanWait()
        api.appscanDownloadReports()
        api.appscanRenameSastReport()
        api.appscanEnforcePolicy()
    }
}

def sonarQube(def api) {
    api.runStage('SCA (SonarQube)') {
        api.awaitWorkspaceTurn('SCA (SonarQube)')
        api.eachProject {
            api.awaitUnitTests('Unit tests')
            api.codeQualityScan()
            api.sonarscanEnforcePolicy()
        }
    }
    if (!api.parallelScans()) {
        decorateStaticPullRequests(api)
    }
}

def nexusSnapshotDelivery(def api) {
    api.runStage('Nexus delivery (Static analysis passed)') {
        api.eachProject { String projectName ->
            api.reportArtifactBuild()
            api.reportUnitTests()
            if (api.databaseBlock()) {
                api.databaseDelivery('snapshot')
            } else if (!api.nexusDeliveryEnabled()) {
                api.notRequired("[NEXUS] ${projectName}: Nexus delivery is disabled by ${api.nexusDeliverySetting()} - the artifact is not published")
            } else if (api.deployTarget() == 'openshift') {
                api.buildDockerImage(projectName)
                api.copyImageToNexus()
            } else {
                api.pushToNexus(projectName)
            }
        }
    }
}

def pullNexusSnapshot(def api) {
    api.runStage('Download artifacts from Nexus Repo') {
        api.eachProject { String projectName ->
            if (api.databaseBlock()) {
                api.notRequired("[NEXUS] ${projectName}: a Liquibase service fetches its delivered package when it is deployed - nothing is downloaded in this stage")
            } else {
                api.pullFromNexus(projectName)
            }
        }
    }
}

def lowerRegionDeployment(def api, String vmMode = 'ssh') {
    api.runStage('Lower test region deployment') {
        api.eachProject {
            if (api.databaseBlock()) {
                api.databaseDeploy('rd')
            } else if (api.deployTarget() == 'openshift') {
                api.deployOpenshift('rd')
            } else if (vmMode == 'dod') {
                api.deployDvWithDodPlugin()
            } else {
                api.deployRD()
            }
        }
    }
}

def regressionTests(def api) {
    api.runStage('Regression tests (>60% user stories coverage)') {
        api.eachProject {
            api.regressionTests()
        }
    }
}

def smokeTests(def api) {
    api.runStage('Smoke tests') {
        api.eachProject {
            api.smokeTests()
        }
    }
}

def performanceTests(def api) {
    api.runStage('Performance tests') {
        api.eachProject {
            api.performanceTests()
        }
    }
}

def dast(def api, Map options = [:]) {
    api.runStage('DAST - Dynamic Application Security Tests - HCL AppScan') {
        if (options.setupTools) {
            api.appscanSetup()
        }
        api.eachProject {
            api.dastScan()
            api.publishDastPullRequest()
        }
    }
}

def nexusReleaseDelivery(def api, Map options = [:]) {
    api.runStage('Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities') {
        api.eachProject {
            if (api.databaseBlock()) {
                api.databaseDelivery('release')
            } else {
                api.publishArtifactQC()
            }
        }
    }
}

def higherEnvironmentDeployment(def api) {
    api.runStage('Higher test environment deployment') {
        api.eachProject {
            if (api.databaseBlock()) {
                api.databaseDeploy('qc')
            } else if (api.deployTarget() == 'openshift') {
                api.deployOpenshift('qc')
            } else {
                api.deployQC()
            }
        }
    }
}
