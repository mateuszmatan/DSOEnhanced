# Integration Guide: From the Code to the Higher Test Environment

This guide is for a developer who brings a service into the DevSecOps pipelines of BBH. It shows, for every pipeline type and for a pipeline of the team's own design, which DevSecOps calls a `Jenkinsfile` makes on the way from the code in Bitbucket to the higher test environment, which of them are required, and how to set a service up with ITSS COE OneView (the portal) and without it.

## Contents

- [1. Choose How to Integrate](#1-choose-how-to-integrate)
- [2. With the Portal or Without It](#2-with-the-portal-or-without-it)
- [3. Tutorial: Integrate With the Portal](#3-tutorial-integrate-with-the-portal)
- [4. Tutorial: Integrate Without the Portal](#4-tutorial-integrate-without-the-portal)
- [5. The Five Pipelines of the Library](#5-the-five-pipelines-of-the-library)
- [6. Add the DevSecOps Calls to a Pipeline That Exists](#6-add-the-devsecops-calls-to-a-pipeline-that-exists)
- [7. Which Calls Are Required](#7-which-calls-are-required)
- [8. C# and .NET Services: the Build Tools and Their Paths](#8-c-and-net-services-the-build-tools-and-their-paths)
- [9. The First Run](#9-the-first-run)
- [10. Where to Read More](#10-where-to-read-more)

---

## 1. Choose How to Integrate

[![From the code to the higher test environment: which pipeline covers which part](diagrams/integration-overview.svg)](diagrams/integration-overview.svg)

| Your situation | Use | In the Jenkinsfile |
| :--- | :--- | :--- |
| A new service, or a service whose Jenkins pipeline only builds and deploys | One of the five pipelines of the library | One call, see [chapter 5](#5-the-five-pipelines-of-the-library) |
| Every commit should be checked fast, the tests against a test region take long | Security pipeline for every commit, extended pipeline after it | One call in each of two Jenkinsfiles |
| One Jenkins job from the code to the higher test environment | Full pipeline | One call |
| Only a nightly AppScan scan, or only the dependency scan with GoldenFix pull requests | SAST scanning pipeline, Nexus IQ GoldenFix pipeline | One call |
| The team has a pipeline with stages of its own, or needs another order of the stages | A pipeline of your own with the steps of the library | One call for each step, see [chapter 6](#6-add-the-devsecops-calls-to-a-pipeline-that-exists) |

The five pipelines run their stages in a fixed order and need no knowledge of the steps. Take a pipeline of your own only when a stage of the team has to run between the stages of the library, or the order has to differ.

---

## 2. With the Portal or Without It

Both ways run the same stages with the same settings. They differ in where the settings of a service live and what the `Jenkinsfile` carries.

| | With the portal (ITSS COE OneView) | Without the portal |
| :--- | :--- | :--- |
| Settings of the service | In OneView, area DevSecOps: the service form, with the Library defaults of the DevSecOps team behind every empty field | `devsecops_config.yaml` at the root of the repository (else `config.yaml`), with `defaults.yaml` of the library behind every key that is left out |
| The Jenkinsfile names | The pipeline key of OneView: `pipelineKey: '<key>'`, or `pipelineKeys: [...]` for several services of one repository | The services and the agents: `projectNames: 'backend-api'`, `agentNames: ['linux-agent']` |
| Branch of the library | `main` | `DSOEnhancedWithoutPortal`; a Jenkinsfile without a key also works on `main`, unless Jenkins sets `DSO_REQUIRE_PIPELINE_KEY=true` |
| Jenkins needs | The global environment variable `ONEVIEW_URL` with the address of OneView | Nothing for the portal |
| Pipeline type | Taken from the key: OneView knows which pipeline the key belongs to | The entry point of the Jenkinsfile |
| Report of a run | In the Jenkins build and on the pipeline page of OneView | In the Jenkins build |
| A pipeline of your own | `devSecOpsStepApi`: every call carries the key, OneView is asked before every step, the release gate needs the steps of the pipeline type | `devSecOpsApi` and `devSecOpsSteps`: the same steps, without a key |

A team can start without the portal and move to it later: *Import devsecops_config.yaml* of the service form in OneView reads the file, and the Jenkinsfile then changes from the names of the services to the key. The way back is the download *Settings sent to Jenkins (devsecops_config.yaml)* of the product page and the menu entry *Jenkinsfile without a key* of the pipeline.

---

## 3. Tutorial: Integrate With the Portal

What you need before you start: the Bitbucket repository of the service, its AppScan application ID (the DevSecOps team gives it to you), and a Jenkins on which an administrator has registered the library as `DevSecOpsJenkinsLibrary` and set `ONEVIEW_URL`.

### Step 1: Set the service up in OneView

1. Open OneView, area DevSecOps, and start **Self-service**. It has five steps: Product, Pipeline, Services, Review and Next steps.
2. Choose or create the product, then choose the pipeline: SAST, OSA (Nexus IQ with GoldenFix), Security, Extended or Full. For the whole way from the code to the higher test environment that is the Full pipeline. An Extended pipeline for the Security pipeline of a service is added in a second pass of Self-service; then name each of the two Jenkins jobs in the other pipeline with **Edit pipeline settings** on the product page.
3. In the step Services, give the name of the service and its **Repository URL**, and click **Read sources and autofill**. OneView reads the repository and fills in the build tool, the build and unit test commands, the Node.js build switch and the deployment target; the list below the button says what it filled in and why.
4. Fill in what the read cannot know: the AppScan application ID, and for a pipeline that deploys, the deployment target and the test jobs. A field you leave empty takes the Library default, which the hint under the field shows.
5. Check the Review and save. Each service gets its pipeline with a pipeline key.

### Step 2: Copy the Jenkinsfile

The step Next steps shows the Jenkinsfile of each service; the pipeline page and the product page show it at any time. It holds the name of the library and the key, nothing else:

```groovy
@Library('DevSecOpsJenkinsLibrary') _

devSecOpsPipeline(pipelineKey: '<pipeline key>')
```

Commit it as `Jenkinsfile` at the root of the repository of the service. The key is a secret of the pipeline, not of a person: it is safe in the repository, and OneView can regenerate it.

### Step 3: Create the Jenkins job

In the Next steps choose **OneView creates the Jenkins jobs** and click **Create the Jenkins jobs**, or choose **I ask my Jenkins administrator** and pass on the job names the step lists. Each job is a Pipeline job that reads the Jenkinsfile from the repository (Pipeline script from SCM).

### Step 4: Run it

1. Open the job, choose **Build with Parameters**, pick an agent and start it.
2. The console shows an `[ONEVIEW]` line for the key, with the services OneView configured for it, then the stages in the order of [chapter 5](#5-the-five-pipelines-of-the-library). The whole key is never printed, only its first and last characters.
3. After the run, the report is in the build (*Pipeline Report*) and on the pipeline page of OneView, which also shows the release gate of the run.

### Step 5: Reach the higher test environment

The deployment to the higher test environment (QC) runs only when the build parameter `DEPLOY_HIGHER_ENV` is ticked and the release gate is open: every earlier stage is green and no scanner count is above the policy. Tick the parameter for the build that should be promoted. A build with the gate closed releases nothing and deploys nothing to QC, and the report names each violation.

### Changing a setting later

Change it in OneView. The next build reads the configuration again; the Jenkinsfile stays as it is.

---

## 4. Tutorial: Integrate Without the Portal

What you need before you start: the Bitbucket repository of the service, its AppScan application ID, and a Jenkins on which an administrator has registered the library as `DevSecOpsJenkinsLibrary`.

### Step 1: Write devsecops_config.yaml

Commit `devsecops_config.yaml` at the root of the repository. The shortest file names the service and its AppScan application ID; the library reads the rest from the repository (build tool, commands, deployment target, SonarQube key) and from its defaults:

```yaml
projects:
  backend-api:
    appId: "<AppScan application ID>"
```

A pipeline that deploys and tests also needs the `deploy`, `tests` and `dast` blocks of the service. `devsecops_config.yaml.template` of the library lists every key with its meaning, and chapter 13 of the user guide without the portal explains them.

### Step 2: Write the Jenkinsfile

Commit `Jenkinsfile` at the root of the repository. It names the services of the run, as they are named in `devsecops_config.yaml`, and the Jenkins agents:

```groovy
@Library('DevSecOpsJenkinsLibrary') _

devSecOpsPipeline(
    projectNames: 'backend-api',
    agentNames:   ['linux-agent']
)
```

`projectNames` takes several services separated by commas. `agentNames` is required; the first agent is the default of the build parameter `AGENT_NAME`.

### Step 3: Create the Jenkins job

Ask the Jenkins administrator for a Pipeline job that reads the Jenkinsfile from the repository (Pipeline script from SCM), or create it yourself where you may.

### Step 4: Run it

1. Open the job, choose **Build with Parameters**, pick an agent and start it.
2. The console shows `[INIT]` lines while the library reads `devsecops_config.yaml`. An `[INIT] [WARN]` line names a value that was wrong and the default used for it; an `[INIT] [INFO]` line names a key that equals the default and can be removed.
3. The report of the run is in the build (*Pipeline Report*), with the card *Auto-resolved settings* for everything the library read from the repository.

### Step 5: Reach the higher test environment

As with the portal: tick `DEPLOY_HIGHER_ENV` for the build that should be promoted. The deployment runs only while the release gate is open.

### Two jobs instead of one

For the security pipeline with an extended pipeline after it, keep two Jenkinsfiles in the repository, for example `Jenkinsfile` and `Jenkinsfile.extended`, and point the second job's *Script Path* at the second file:

```groovy
@Library('DevSecOpsJenkinsLibrary') _

devSecOpsExtendedPipeline(
    projectNames:     'backend-api',
    agentNames:       ['linux-agent'],
    securityPipeline: 'MyApp/MyApp-security-pipeline'
)
```

`securityPipeline` is the full Jenkins path of the security job, whose verdict and snapshot the extended pipeline takes over. To start the extended pipeline from the security pipeline, name its job in `jenkins.pipeline.extendedPipeline` of the service and tick `RUN_EXTENDED_PIPELINE` of the security build.

---

## 5. The Five Pipelines of the Library

Each diagram shows the stages of the pipeline in their order, where the artifact is after them, and the whole Jenkinsfile with the portal and without it. Click a diagram to open it in its full size. The small name under a stage is its step in a pipeline of your own ([chapter 6](#6-add-the-devsecops-calls-to-a-pipeline-that-exists)).

The four static checks, and the three tests with DAST, run one after another by default. They run at the same time when the build asks for it: tick the build parameter `RUN_SECURITY_STEPS_IN_PARALLEL` of the full, security or extended pipeline for one build, or set `staticAnalysis.parallel: true` and `dynamicAnalysis.parallel: true` for every build, in `devsecops_config.yaml` without the portal and with the two boxes of *Speed* in the Library defaults of OneView with it. Jenkins shows every check once, as a block of its own inside the stage *Static analysis* or *Dynamic analysis*, in both orders, and in a parallel run the report names what ran at the same time. The stages and their results are the same either way.

### Full pipeline: devSecOpsPipeline

One Jenkins job from the code to the higher test environment.

[![Full pipeline: devSecOpsPipeline](diagrams/integration-full-pipeline.svg)](diagrams/integration-full-pipeline.svg)

### Security pipeline: devSecOpsSecurityPipeline

The static checks of every commit, up to the snapshot in Nexus. With `RUN_EXTENDED_PIPELINE` ticked it starts the extended pipeline of the service.

[![Security pipeline: devSecOpsSecurityPipeline](diagrams/integration-security-pipeline.svg)](diagrams/integration-security-pipeline.svg)

### Extended pipeline: devSecOpsExtendedPipeline

Takes the snapshot and the verdict of the security pipeline to the test regions. It builds nothing: it deploys and releases the files the security pipeline delivered. When the security job left no `release-gate.json`, or the file cannot be read, the release gate stays closed.

[![Extended pipeline: devSecOpsExtendedPipeline](diagrams/integration-extended-pipeline.svg)](diagrams/integration-extended-pipeline.svg)

### SAST scanning pipeline: devSecOpsSASTScanningPipeline

One HCL AppScan static scan, for example every night. It delivers and deploys nothing.

[![SAST scanning pipeline: devSecOpsSASTScanningPipeline](diagrams/integration-sast-scanning-pipeline.svg)](diagrams/integration-sast-scanning-pipeline.svg)

### Nexus IQ GoldenFix pipeline: devSecOpsNexusIqGoldenFixPipeline

One dependency scan with Nexus IQ. For a library with a known vulnerability GoldenFix opens a pull request with a safe version.

[![Nexus IQ GoldenFix pipeline: devSecOpsNexusIqGoldenFixPipeline](diagrams/integration-nexus-iq-goldenfix-pipeline.svg)](diagrams/integration-nexus-iq-goldenfix-pipeline.svg)

---

## 6. Add the DevSecOps Calls to a Pipeline That Exists

A team that has a Jenkins pipeline keeps its `pipeline {}` and its own stages, and adds one call of the library for each DevSecOps step. The diagrams show a pipeline of five stages of the team before and after.

### With the portal: devSecOpsStepApi

[![A pipeline of your own with the portal: devSecOpsStepApi](diagrams/integration-own-pipeline-with-portal.svg)](diagrams/integration-own-pipeline-with-portal.svg)

- `devSecOpsStepApi.configure(pipelineKey: KEY)` comes once, before `pipeline {}`. It reads the configuration from OneView and takes the pipeline type from the key. Its answer holds the agents of the key (`run.agentNames`) for the build parameter `AGENT_NAME`.
- Every later call names the same key. Before the step runs, the library asks OneView for the key again, so a key that was revoked stops the build before the step does anything.
- `failPipelineIfStepFail: true` on a call stops the build when a stage of that step did not end green. Without it the stage is shown in the report and counted by the release gate, and the build goes on.
- `nexusReleaseDelivery` and `higherEnvironmentDeployment` ask the release gate themselves; `higherEnvironmentDeployment` deploys only when `DEPLOY_HIGHER_ENV` of the build is ticked or the call says `deployHigherEnv: true`.
- `devSecOpsStepApi.finish(pipelineKey: KEY)` in `post { always }` writes the report, `release-gate.json` and the metrics and uploads the report to OneView.

The complete files are `examples/CustomPipeline/Jenkinsfile` (a full pipeline) and `examples/CustomExtendedPipeline/Jenkinsfile` (an extended pipeline) on the `main` branch of the library. Chapter 19 of the user guide with the portal describes every call.

### Without the portal: devSecOpsApi and devSecOpsSteps

[![A pipeline of your own without the portal: devSecOpsApi and devSecOpsSteps](diagrams/integration-own-pipeline-without-portal.svg)](diagrams/integration-own-pipeline-without-portal.svg)

The file below is `examples/CustomPipelineWithoutPortal/Jenkinsfile` of the library. The stage *Licence headers* is a stage of the team; every other stage calls one step of the library. The tests of the library run this file as it is.

```groovy
@Library('DevSecOpsJenkinsLibrary') _

def CONFIG = [projectNames: 'backend-api', agentNames: ['linux-agent']]
devSecOpsApi.validateConfig('full', CONFIG)
devSecOpsApi.configure('full', CONFIG)

pipeline {
    options {
        disableConcurrentBuilds()
        buildDiscarder(logRotator(numToKeepStr: '5', artifactNumToKeepStr: '5'))
        timestamps()
    }

    parameters {
        booleanParam(name: 'DEPLOY_HIGHER_ENV', defaultValue: false, description: 'Deploy to the higher test region when every earlier stage is green')
        booleanParam(name: 'RUN_SECURITY_STEPS_IN_PARALLEL', defaultValue: false, description: 'Run security and quality checks in parallel')
        choice(name: 'AGENT_NAME', choices: devSecOpsApi.pipelineConfig().agentNames, description: 'Jenkins agent label')
    }

    agent { label params.AGENT_NAME }

    stages {
        stage('Sources') {
            steps { script { devSecOpsSteps.monitorSources(devSecOpsApi) } }
        }

        stage('Build') {
            steps { script { devSecOpsSteps.buildArtifacts(devSecOpsApi) } }
        }

        stage('Licence headers') {
            steps { sh './tools/check-licence-headers.sh' }
        }

        stage('Static analysis') {
            steps { script { devSecOpsSteps.staticAnalysis(devSecOpsApi) } }
        }

        stage('Snapshot to Nexus') {
            steps { script { devSecOpsSteps.nexusSnapshotDelivery(devSecOpsApi) } }
        }

        stage('Deploy to the lower test region') {
            steps { script { devSecOpsSteps.lowerRegionDeployment(devSecOpsApi, 'dod') } }
        }

        stage('Tests and DAST') {
            steps { script { devSecOpsSteps.dynamicAnalysis(devSecOpsApi) } }
        }

        stage('Release') {
            when { expression { return devSecOpsApi.releaseAllowed('Nexus delivery - Safe Artifact - 0 known Security Vulnerabilities') } }
            steps { script { devSecOpsSteps.nexusReleaseDelivery(devSecOpsApi) } }
        }

        stage('Deploy to the higher test region') {
            when { expression { return params.DEPLOY_HIGHER_ENV && devSecOpsApi.releaseAllowed('Higher test environment deployment') } }
            steps { script { devSecOpsSteps.higherEnvironmentDeployment(devSecOpsApi) } }
        }
    }

    post {
        always { script { devSecOpsApi.finishPipeline(type: '') } }
    }
}
```

- `devSecOpsApi.validateConfig('full', CONFIG)` and `devSecOpsApi.configure('full', CONFIG)` come once, before `pipeline {}`. The first word is the pipeline type, which decides the layout of the report: `full`, `security`, `extended`, `sast` or `nexusiq`.
- Every step takes `devSecOpsApi` as its argument: `devSecOpsSteps.<step>(devSecOpsApi)`. A step called without it would report into a copy of the state, and the report of the run would stay empty.
- `monitorSources` reads `devsecops_config.yaml` of the workspace, so it comes before every other step.
- `staticAnalysis` runs the unit tests, the dependency scan, SAST and SonarQube; `dynamicAnalysis` runs the regression, smoke and performance tests and DAST. Call the single steps (`unitTests`, `dependenciesScan`, `sast`, `sonarQube`, `regressionTests`, `smokeTests`, `performanceTests`, `dast`) instead when a stage of the team has to run between them.
- `lowerRegionDeployment(devSecOpsApi, 'dod')` deploys a service on virtual machines with UrbanCode Deploy, as the full pipeline of the library does; without the second argument it deploys over SSH. A service on OpenShift ignores the argument.
- `devSecOpsApi.releaseAllowed('<stage name>')` is the release gate. The two stages after it need it in their `when`, with the stage names of the library as in the example, so that the report shows the stage as blocked when the gate is closed. Without the `when` the step would run with the gate closed.
- `devSecOpsApi.finishPipeline(type: '')` in `post { always }` writes the report, `release-gate.json` and the metrics, archives them and cleans the workspace. `type` is the pipeline type of the metrics: empty for a full pipeline, `security` or `extended` for those two.

### Rules for a pipeline of your own

- All steps of one build run on one agent and in one workspace.
- Do not call two steps of the library from a `parallel` block of your own. The library runs its stages at the same time inside `staticAnalysis` and `dynamicAnalysis` when the build or the settings ask for it; by default they run one after another.
- With the portal the Jenkinsfile calls `devSecOpsStepApi` only, never `devSecOpsApi` or `devSecOpsSteps` next to it.
- The order of the steps is yours. Which steps have to be there is the subject of the next chapter.

---

## 7. Which Calls Are Required

| Call | Required | Why |
| :--- | :--- | :--- |
| `configure` (without the portal also `validateConfig`) | Always, once, before `pipeline {}` | Reads which services, agents and pipeline type the build has. No other call works without it. |
| `monitorSources` | Always, as the first step | Reads the settings of the services and checks out further repositories. In an extended pipeline it also copies the verdict of the security job. |
| `buildArtifacts` | In every pipeline that checks the code | The unit tests, the scans and the snapshot work on what it built. An extended pipeline builds nothing and calls `pullNexusSnapshot` instead. |
| `unitTests`, `dependenciesScan`, `sast`, `sonarQube`, or `staticAnalysis` for all four | By the release gate of a full and a security pipeline | The static verdict of the artifact. |
| `nexusSnapshotDelivery` | When the artifact goes on to a test region | Delivers the snapshot. A service with the Nexus delivery switched off is marked not required. |
| `lowerRegionDeployment` | By the release gate of a full and an extended pipeline | The tests and DAST run against the lower test region. |
| `regressionTests`, `smokeTests`, `performanceTests`, `dast`, or `dynamicAnalysis` for all four | By the release gate of a full and an extended pipeline | The dynamic verdict of the artifact. |
| `releaseAllowed` | Without the portal, in the `when` of the release and of the higher test environment deployment | The release gate. With the portal the two calls ask it themselves. |
| `nexusReleaseDelivery` | No | Releases the safe artifact while the gate is open. |
| `higherEnvironmentDeployment` | No | Deploys to the higher test environment while the gate is open and `DEPLOY_HIGHER_ENV` is ticked. |
| `finish` with the portal, `finishPipeline` without it | Always, in `post { always }` | Without it the build has no report, no `release-gate.json` and no metrics. |

### The steps the release gate needs, by pipeline type

| Pipeline type | Steps |
| :--- | :--- |
| Full | `unitTests`, `dependenciesScan`, `sast`, `sonarQube`, `lowerRegionDeployment`, `regressionTests`, `smokeTests`, `performanceTests`, `dast` |
| Security | `unitTests`, `dependenciesScan`, `sast`, `sonarQube` |
| Extended | `lowerRegionDeployment`, `regressionTests`, `smokeTests`, `performanceTests`, `dast`; the four static steps come with the `release-gate.json` of the security job |
| SAST scanning | `sast` |
| Nexus IQ GoldenFix | `dependenciesScan` |

- **The five pipelines of the library** run every step of their type. There is nothing to leave out.
- **A pipeline of your own with the portal** is checked: a step of the list that did not run is a violation of the release gate, "stage '<name>' was not run by this pipeline", so nothing is released and nothing is deployed to the higher test environment. A pipeline that may leave a step out says so in OneView, in the field *Steps a pipeline of its own design may leave out* of the pipeline dialog. `configure` prints which steps the gate needs in the build.
- **A pipeline of your own without the portal** is not checked for a step that is missing: the release gate judges the stages that ran. The list is the same standard, and a pipeline that leaves a step out releases an artifact that the step never judged.

A step that a service does not need, such as DAST of a service with `dast.enabled: false`, is still called: the step marks itself not required, and the release gate counts that as green.

---

## 8. C# and .NET Services: the Build Tools and Their Paths

A C# / .NET service is built with `buildTool: dotnet` (the SDK, or MSBuild for .NET Framework code, chosen from the projects) or `buildTool: msbuild`. The build, the unit tests, the SonarQube analysis and the NuGet delivery run the tools of the agent: `dotnet`, `MSBuild.exe`, `nuget.exe`, `vstest.console.exe` and the others of the table.

### Where the library looks for a tool

1. The path the step sets for itself, for example `tests.unitTests.dotnet.vstestPath` or `tools.sonar.sonarScannerMsbuildPath`.
2. The path of the service: `build.dotnet.<tool>Path`.
3. The path of the library defaults, for every service: `tools.dotnet.<tool>Path`.
4. The agent: `PATH`, then the usual folders (such as `DOTNET_ROOT`, `%ProgramFiles%\dotnet`, `/usr/lib64/dotnet` and `/usr/share/dotnet`), and on Windows the Visual Studio installations, which is where `MSBuild.exe` and `vstest.console.exe` of the Build Tools are. The agent is asked once in a build.
5. The name of the tool, as a last attempt.

A path is the folder that holds the tool or the file of the tool itself, and may start with a variable of the agent (`%ProgramFiles%\dotnet`, `$DOTNET_ROOT`). A path that is not on the agent is not an error: the library goes on to the next place and writes a `[WARN]` line for each attempt, for example `[WARN] build.dotnet.msbuildPath 'D:\gone\MSBuild.exe' was not found on this agent. Falling back to tools.dotnet.msbuildPath '...'`. A path that equals the default gets an `[INFO]` line that it can be removed. The folder of a tool found this way is put first on `PATH` for the step, and a folder of the SDK becomes `DOTNET_ROOT`.

| Tool | Setting (`build.dotnet.` of the service, `tools.dotnet.` of the library defaults) | Field in OneView |
| :--- | :--- | :--- |
| `dotnet` (.NET SDK) | `dotnetPath` | *.NET SDK* |
| `MSBuild.exe` | `msbuildPath` | *MSBuild* |
| `nuget.exe` | `nugetPath` | *NuGet* |
| `vstest.console.exe` | `vstestPath` | *VSTest* |
| `MSTest.exe` | `mstestPath` | *MSTest* |
| `nunit3-console.exe` | `nunitPath` | *NUnit console* |
| `xunit.console.exe` | `xunitPath` | *xUnit console* |
| `OpenCover.Console.exe` | `opencoverPath` | *OpenCover* |
| `dotCover.exe` | `dotcoverPath` | *dotCover* |
| `SonarScanner.MSBuild.exe` | `sonarScannerPath` | *SonarScanner for .NET Framework* |

### With the portal

- For one service: the service form, section Build, Advanced settings, **.NET build tools**. The fields show for the build tools C# / .NET and C# / .NET Framework (MSBuild).
- For every service: Admin, Library defaults, **.NET build tools**. The service form shows such a path as the hint *Library default* under its field.

### Without the portal

```yaml
projects:
  orders-api:
    appId: "<AppScan application ID>"
    buildTool: dotnet
    build:
      dotnet:
        dotnetPath: 'C:\Program Files\dotnet'
        msbuildPath: 'C:\Program Files\Microsoft Visual Studio\2022\BuildTools\MSBuild\Current\Bin'
```

The paths for every service are the `tools.dotnet` block of `defaults.yaml` of the library, which the DevSecOps team keeps. Most services need no path at all: a tool on `PATH` or in a usual folder is found.

### What else the library does for a .NET service

- **Unit tests.** They run also for a service that sets nothing under `tests.unitTests`: the library takes the runner of the build mode (`dotnet test`, or `vstest.console.exe` for .NET Framework code). Only a service with `autoresolve parameters: false` and no unit test setting skips them, as before.
- **No `nuget.exe` on the agent.** MSBuild restores the packages itself (`/restore /p:RestorePackagesConfig=true`), and the console says so.
- **SonarQube.** The begin step, the build and the end step of the SonarScanner for .NET run with the same tools and the same `PATH` as the build.
- **NuGet delivery.** The push uses `nuget.exe` of the build for .NET Framework code and `dotnet nuget push` for SDK code or where the agent has no `nuget.exe`.

---

## 9. The First Run

| What you see | What to do |
| :--- | :--- |
| A new job offers **Build Now** and no **Build with Parameters** | Jenkins learns the parameters of a Jenkinsfile (`AGENT_NAME`, `DEPLOY_HIGHER_ENV`, `RUN_EXTENDED_PIPELINE`) from its first build. Start the job once. |
| `[ONEVIEW] Key ... was not issued by OneView` | The Jenkinsfile holds a key OneView never issued. Copy the Jenkinsfile again from the pipeline page. |
| `[ONEVIEW] Key ... was invalidated in OneView` | The key was regenerated. Copy the new Jenkinsfile from the pipeline page. |
| The build fails with an `[INIT]` line before its stages do any work | The line says what is missing: `agentNames` in the Jenkinsfile, `devsecops_config.yaml` (else `config.yaml`) at the root of the repository, or a service of `projectNames` that the file does not have. |
| `[WARN] ... was not found on this agent, neither on PATH nor in the usual folders` | A .NET tool is missing on the agent or is in a folder of its own: set its path as in [chapter 8](#8-c-and-net-services-the-build-tools-and-their-paths). |
| A stage is orange or red | Open the *Pipeline Report* of the build: the stage has its reason, and the Security Gates table the counts of each scanner against the policy. |
| *Release* or the higher test environment deployment is `BLOCKED` | The release gate is closed. The report lists every violation; `release-gate.json` of the build has the same list. |
| The extended pipeline says the previous pipeline left no `release-gate.json` | Run the security pipeline of the service first, and check `securityPipeline` of the Jenkinsfile, or the security job OneView names for the key. |

---

## 10. Where to Read More

- **With the portal:** `docs/USER_GUIDE_PORTAL.md`, the user guide of OneView and the library; chapter 19 for `devSecOpsStepApi`.
- **Without the portal:** `docs/USER_GUIDE_WITHOUT_PORTAL.md`; chapter 13 for every key of `devsecops_config.yaml`.
- **Library documentation:** `documentation.html` of the library: chapters 8 to 13 for the integration of each pipeline type in detail, chapter 17 for every stage, chapter 19 for the build tools, chapter 21 for every method of `devSecOpsApi`, chapter 24 for troubleshooting.
- **Examples:** the folder `examples` of the library.
- **The diagrams of this guide** are the files of `docs/diagrams`, written by `tools/integration-diagrams.py`.
