def call(Map config = [:]) {
    devSecOpsApi.validateConfig('full', config)
    devSecOpsApi.configure('full', config)

    pipeline {

        options {
            disableConcurrentBuilds()
            buildDiscarder(logRotator(numToKeepStr: '5', artifactNumToKeepStr: '5'))
            timestamps()
        }

        parameters {
            booleanParam(
                name:         'DEPLOY_HIGHER_ENV',
                defaultValue: false,
                description:  'Deploy to higher test environment (QC). Allowed only when every earlier stage is green'
            )

            booleanParam(
                name:         'RUN_SECURITY_STEPS_IN_PARALLEL',
                defaultValue: false,
                description:  "Run the unit tests, Nexus IQ, SAST and SonarQube, and the regression, smoke and performance tests and DAST, at the same time in this build. Not ticked: staticAnalysis.parallel and dynamicAnalysis.parallel of the service in ${devSecOpsApi.settingsPlace()} decide, by default one after another"
            )

            choice(
                name:         'AGENT_NAME',
                choices:      devSecOpsApi.pipelineConfig().agentNames,
                description:  'Jenkins agent label'
            )
        }

        agent { label params.AGENT_NAME }

        stages {
            stage('Monitor source changes (download sources)') {
                steps { script { devSecOpsSteps.monitorSources(devSecOpsApi) } }
            }

            stage('Build artifact') {

                steps {
                    script { devSecOpsSteps.buildArtifacts(devSecOpsApi) }
                }
            }

            stage('Static analysis') {
                steps { script { devSecOpsSteps.staticAnalysis(devSecOpsApi) } }
            }

            stage('Nexus delivery (Static analysis passed)') {
                steps { script { devSecOpsSteps.nexusSnapshotDelivery(devSecOpsApi) } }
            }

            stage('Lower test region deployment') {
                steps { script { devSecOpsSteps.lowerRegionDeployment(devSecOpsApi, 'dod') } }
            }

            stage('Dynamic analysis') {
                steps { script { devSecOpsSteps.dynamicAnalysis(devSecOpsApi) } }
            }

            stage('Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities') {
                when { expression { return devSecOpsApi.releaseAllowed('Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities') } }
                steps { script { devSecOpsSteps.nexusReleaseDelivery(devSecOpsApi) } }
            }

            stage('Higher test environment deployment') {
                when { expression { return params.DEPLOY_HIGHER_ENV && devSecOpsApi.releaseAllowed('Higher test environment deployment') } }
                steps { script { devSecOpsSteps.higherEnvironmentDeployment(devSecOpsApi) } }
            }
        }

        post {
            always   { script { devSecOpsApi.finishPipeline(type: '') } }
            success  { script { devSecOpsApi.section('Pipeline completed successfully!') } }
            failure  { script { devSecOpsApi.section('Pipeline FAILED') } }
            unstable { script { devSecOpsApi.section('Pipeline completed with warnings (unstable).') } }
        }
    }
}
