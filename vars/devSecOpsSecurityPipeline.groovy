def call(Map config = [:]) {
    devSecOpsApi.validateConfig('security', config)
    devSecOpsApi.configure('security', config)

    pipeline {

        options {
            disableConcurrentBuilds()
            buildDiscarder(logRotator(numToKeepStr: '5', artifactNumToKeepStr: '5'))
            timestamps()
        }

        parameters {
            booleanParam(
                name:         'RUN_EXTENDED_PIPELINE',
                defaultValue: false,
                description:  "Trigger the extended pipeline named in jenkins.pipeline.extendedPipeline of the service in ${devSecOpsApi.settingsPlace()}"
            )

            booleanParam(
                name:         'RUN_SECURITY_STEPS_IN_PARALLEL',
                defaultValue: false,
                description:  "Run the unit tests, Nexus IQ, SAST and SonarQube at the same time in this build. Not ticked: staticAnalysis.parallel of the service in ${devSecOpsApi.settingsPlace()} decides, by default one after another"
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
                steps { script { devSecOpsSteps.buildArtifacts(devSecOpsApi) } }
            }

            stage('Static analysis') {
                steps { script { devSecOpsSteps.staticAnalysis(devSecOpsApi) } }
            }

            stage('Nexus delivery (Static analysis passed)') {
                steps { script { devSecOpsSteps.nexusSnapshotDelivery(devSecOpsApi) } }
            }
        }

        post {
            always {
                script {
                    devSecOpsApi.finishPipeline(
                        type:      'security',
                        artifacts: 'report/pipeline-report.html,appscan-report*.html,pipeline-config.yaml,release-gate.json,build.tag,nexus-delivery.json'
                    )
                }
            }
            success {
                script {
                    devSecOpsApi.runExtendedPipeline()
                    devSecOpsApi.section('Pipeline completed successfully!')
                }
            }
            failure {
                script { devSecOpsApi.section('Pipeline FAILED') }
            }
            unstable {
                script {
                    devSecOpsApi.runExtendedPipeline()
                    devSecOpsApi.section('Pipeline completed with warnings (unstable).')
                }
            }
        }
    }
}
