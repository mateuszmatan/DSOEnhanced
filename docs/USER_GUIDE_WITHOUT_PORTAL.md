# DevSecOps Jenkins Shared Library – Standalone User Guide (Without Portal)

> **Comprehensive Guide for Pipelines Running Without the Portal (`DSOEnhanced` library on `DSOEnhancedWithoutPortal` branch).**
> Engineered and maintained by the **DevSecOps team in ITSS COE at Brown Brothers Harriman (BBH)**.
> Fully autonomous delivery pipeline configured via code using `Jenkinsfile` and `devsecops_config.yaml` in your Git repository.
> Designed for non-technical users, Product Owners, business analysts, and engineers.

---

## Contents

- [1. Overview and Standalone Model](#1-overview-and-standalone-model)
- [2. The Jenkinsfile: Defining Your Pipeline](#2-the-jenkinsfile-defining-your-pipeline)
- [3. The devsecops_config.yaml Configuration File](#3-the-devsecopsconfigyaml-configuration-file)
- [4. Multi-Service and Multi-Repository Bitbucket Support](#4-multi-service-and-multi-repository-bitbucket-support)
- [5. Supported Languages and Build Tools](#5-supported-languages-and-build-tools)
- [6. Unit Testing and Multi-Report Code Coverage](#6-unit-testing-and-multi-report-code-coverage)
- [7. Static Application Security Testing (SAST) – HCL AppScan](#7-static-application-security-testing-sast--hcl-appscan)
- [8. Dynamic Application Security Testing (DAST) – HCL AppScan](#8-dynamic-application-security-testing-dast--hcl-appscan)
- [9. Code Quality – SonarQube & Alternative Badge Tokens](#9-code-quality--sonarqube--alternative-badge-tokens)
- [10. Dependency Security & GoldenFix – Nexus IQ](#10-dependency-security--goldenfix--nexus-iq)
- [11. Deployments and "Disable Nexus Delivery" (OpenShift & VM)](#11-deployments-and-disable-nexus-delivery-openshift--vm)
- [12. Telemetry, DORA Metrics, InfluxDB, and Grafana](#12-telemetry-dora-metrics-influxdb-and-grafana)
- [13. Complete devsecops_config.yaml Template with Field Reference](#13-complete-devsecopsconfigyaml-template-with-field-reference)
- [14. Auto-Resolve in Standalone Mode (`autoresolve parameters: true`)](#14-auto-resolve-in-standalone-mode-autoresolve-parameters-true)
- [15. Auto-Resolved Parameters Reference](#15-auto-resolved-parameters-reference)
- [16. Bitbucket Pull Request Decoration & Shift-Left Feedback](#16-bitbucket-pull-request-decoration--shift-left-feedback)
- [17. SAST REST API and the AppScan API key](#17-sast-rest-api-and-the-appscan-api-key)
- [18. Corrections Made at BBH (2026-12-08)](#18-corrections-made-at-bbh-2026-12-08)
- [19. One After Another by Default, Credentials From OIS First (2026-12-09)](#19-one-after-another-by-default-credentials-from-ois-first-2026-12-09)
- [20. Every Check Once in Jenkins (2026-12-15)](#20-every-check-once-in-jenkins-2026-12-15)

---

## 1. Overview and Standalone Model

In the `DSOEnhancedWithoutPortal` branch, the library operates independently of ITSS COE OneView, the portal of the ITSS Center of Excellence with its areas DevSecOps, QM Metric Tool and Agile Assessment & Adoption (formerly the DevSecOps Management Portal):

- **No Portal Dependency:** The pipeline never polls OneView or any other external portal API for configuration and sends it no report, and Jenkins needs no `ONEVIEW_URL` (formerly `DSO_PORTAL_URL`); the variable belongs to the version with the portal, see `docs/USER_GUIDE_PORTAL.md`.
- **Configuration as Code:** All pipeline parameters are stored in `devsecops_config.yaml` (or backward-compatible `config.yaml`) at the root of your application Git repository.
- **Smart Auto-Detection & Validation (`[WARN]` Fallback):** When `buildTool`, `deployTarget`, or tool-specific sub-parameters (`build.dotnet.mode`, `tests.unitTests.dotnet.runner`, `coverageTool`) are omitted, `RepoStackAutoResolver` automatically detects them from repository files (strictly scoped to each service's `sourceDir` in multi-repository and multi-module setups). If an invalid or unrecognized value is provided, the pipeline logs a `[WARN]` message and falls back to the auto-detected setting.
- **Auto-resolved settings are visible:** every value the pipeline fills in or corrects is printed in the build log as `[INIT] Auto-resolved for <service>: <setting> = <value> (<why>)` and listed in the *Auto-resolved settings* card of the pipeline report, so you can copy it into `devsecops_config.yaml` to pin it.
- **MVC & Hexagonal Architecture:** The library is structured around a clean Domain Core (`com.bbh.core`), Inbound/Outbound Ports (`com.bbh.remediation.port`), Hexagonal Adapters (`SharedCatalogRepositoryService`, `JdkToolchainSetup`, `RemoteTestJobRunner`, `LiquibaseBuildRunner`, `DotnetProjectResolver`, `AppScanEnvironmentAdapter`, `SonarScannerCommandBuilder`), and MVC Model-View-Controller separation (`ReportViewModel`, `HtmlReportCardsView`, `HtmlReportService`; `GoldenFixPullRequestView`, `SecurityFindingsParser`, `SecurityPullRequestView`, `SecurityPullRequestService`).
- **Embedded Library Defaults:** Global enterprise standards (coverage thresholds, timeouts, InfluxDB telemetry endpoints) are bundled inside the library (`defaults.yaml`), meaning you only specify settings unique to your application.

### Quick Reference Index

#### A. Supported Technologies, Languages, Build Tools & Catalogs

| Technology / Stack | Languages | Build Tool (`buildTool`) | Auto-Detection Triggers | Unit Tests & Coverage | SonarQube Scanner | GoldenFix & Version Catalogs | SAST Inline PR Comments |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Java / Enterprise JVM** | Java, Kotlin, Groovy | `maven` (`mvn`) | `pom.xml` | Surefire/Failsafe JUnit XML + JaCoCo XML | `mvn sonar:sonar` | `pom.xml`, parent POMs, BOM imports, `<properties>` | `.java`, `.kt`, `.groovy`, `.jsp`, `.xml`, `.properties` |
| **JVM / Spring / Kotlin / Android** | Java, Kotlin, Groovy | `gradle` (`gradlew`), `android` | `build.gradle`, `build.gradle.kts`, `gradle-wrapper.properties`, `AndroidManifest.xml` | Gradle Test JUnit XML + JaCoCo / Kover XML | `./gradlew sonarqube` | `build.gradle(.kts)`, `gradle.properties`, `gradle/libs.versions.toml`, `settings.gradle(.kts)`, `java-platform`, `buildSrc` | `.java`, `.kt`, `.kts`, `.groovy`, `.xml`, `.gradle` |
| **C# and .NET** (.NET Framework 4.x, .NET Core, .NET 6–9+) | C#, F#, VB.NET, ASP.NET / Razor | `dotnet` (`csharp`, `c#`, `net`, `fsharp`, `vbnet`), `msbuild` (`vs`, `netfx`) | `*.sln`, `*.csproj`, `*.fsproj`, `*.vbproj`, `global.json`, `Directory.Packages.props`, `Directory.Build.props`, `packages.config`, `build.cake`, `.nuke` | Modes: `auto`, `dotnet`, `msbuild`, `hybrid`, `cake`, `nuke`. Runners: `dotnet test`, `vstest.console.exe`, `MSTest.exe`, `nunit3-console.exe`, `xunit.console.exe`. Coverage: Cobertura (`XPlat Code Coverage`), OpenCover, dotCover | `SonarScanner.MSBuild.exe` / `dotnet sonarscanner` (or `sonar-scanner` with `useGenericScanner: true`) | `*.csproj`, `*.fsproj`, `*.vbproj`, `Directory.Packages.props`, `Directory.Build.props`, custom `.props`, `packages.config` | `.cs`, `.fs`, `.vb`, `.cshtml`, `.razor`, `.aspx`, `.config`, `.csproj`, `.props` |
| **Node.js / SPA** (Angular, React, Vue) | JavaScript, TypeScript, HTML, CSS/SCSS | `npm` (`node`, `nodejs`, `yarn`, `pnpm`, `angular`, `react`, `vue`) or Stage 0 `build.node.enabled: true` | `package.json`, `angular.json` (root or `frontend/`, `web/`, `client/`, `ui/`) | Jest / Karma / Vitest / Cypress + LCOV (`lcov.info`) / Cobertura / Clover | `sonar-scanner` with `-Dsonar.javascript.lcov.reportPaths` & `-Dsonar.typescript.lcov.reportPaths` | `package.json`, `package-lock.json`, `overrides`, `resolutions` | `.js`, `.jsx`, `.ts`, `.tsx`, `.mjs`, `.cjs`, `.vue`, `.svelte`, `.html`, `.css`, `.scss`, `.json` |
| **Python** | Python | `pip` (`python`, `poetry`, `pipenv`) | `requirements.txt`, `pyproject.toml`, `setup.py`, `Pipfile` | `pytest` / `unittest` JUnit XML + `coverage.xml` (Cobertura) / `lcov.info` | `sonar-scanner` with `-Dsonar.python.coverage.reportPaths=coverage.xml` | `requirements.txt`, `requirements/*.txt`, `constraints.txt` | `.py`, `.pyw` |
| **Flutter / Dart** | Dart | `flutter` (`dart`) | `pubspec.yaml` | `flutter test --coverage` (`test_report.json` + `lcov.info` / `total_lcov.info`) | `sonar-scanner` (generic coverage XML + `dart analyze` issues or Flutter plugin) | `pubspec.yaml` | `.dart`, `.yaml`, `.yml` |
| **iOS / macOS** | Swift, Objective-C, C/C++ | `ios` (`xcode`, `swift`, `cocoapods`) | `Podfile`, `Package.swift`, `*.xcodeproj`, `*.xcworkspace` | `xcodebuild test` / `swift test` | `sonar-scanner` with Swift/Objective-C sources | CocoaPods / SwiftPM manifests | `.swift`, `.m`, `.mm`, `.h`, `.hpp`, `.c`, `.cpp` |
| **Database / SQL & PL/SQL** | SQL, PL/SQL, T-SQL, XML/YAML changelogs | `liquibase` for a changelog, `sql` (`plsql`) for SQL and PL/SQL files without one, or combined block on Maven/Gradle | `liquibase.properties`, `changelog.xml`, `changelog.yaml`, `changelog.sql`, `db/changelog/db.changelog-master.xml`; only SQL and PL/SQL files → `sql` | `liquibase validate` (coverage gate automatically marked `NOT_REQUIRED` for standalone SQL) | `sonar-scanner` with `-Dsonar.sources`, `inclusions`, `exclusions`, and PL/SQL suffixes | JDBC/extension JARs scanned via Nexus IQ | `.sql`, `.pls`, `.pks`, `.pkb`, `.plb`, `.prc`, `.fnc`, `.trg`, `.xml`, `.yaml` |

#### B. Requirements per Security / Quality Tool & Stage

| Stage / Tool | Required Configuration (`devsecops_config.yaml` / `config.yaml`) | Agent / Platform Prerequisites | Stage Outputs & Enforcement |
| :--- | :--- | :--- | :--- |
| **Build & Unit Tests** (Stages 0 & 2) | Optional `buildTool` (auto-detected if omitted/invalid), `build.<tool>`, `tests.unitTests.<tool>`, `coverage.minLine` | Matching SDK/compiler on agent (JDK, Gradle/Maven, .NET SDK or VS BuildTools `MSBuild.exe` / `NuGet.exe` / `vstest.console.exe` / `OpenCover.Console.exe`, Node.js, Python, Flutter, Liquibase) | Compiles artifact, runs unit tests, aggregates JaCoCo/LCOV/Cobertura/OpenCover reports, and enforces line coverage gate |
| **Nexus IQ & GoldenFix** (Stage 3) | `tools.nexusIq.application`, `credentialsId`, `scanPatterns`; optional `goldenFix.enabled: true` + `scm.bitbucket` | Jenkins Nexus Platform Plugin, `git`, `curl` / `curl.exe` | Evaluates open-source dependencies, verifies upgrades in an isolated Git worktree, updates manifests/version catalogs, and raises Bitbucket PR |
| **HCL AppScan SAST** (Stage 4) | `appId`; optional `asoc.doCompile`, `asoc.<tool>` (the API key is the functional user's one in the library defaults) | HCL AppScan SAClientUtil (`SA_LINUX_URL` / `SA_WIN_URL` or `appscanPath`) for the IRX, `curl` (`curl.exe` on Windows) | Compiles the sources while `asoc.doCompile` is on, as by default: on a Linux or macOS agent `gradle` and `android` with Gradle and `maven` with Maven, each followed by the Liquibase step `asoc.liquibase` (else `build.liquibase`) when one is set, `liquibase` and `sql` with Liquibase, and `dotnet` and `msbuild` with their .NET build; on a Windows agent only `dotnet` and `msbuild`. `npm`, `pip`, `ios` and `flutter` have no compile step: their `.irx` is prepared from the sources. Then generates `.irx`, uploads and queues it through the AppScan REST API v4, downloads reports without Noise issues, enforces severity limits, and posts inline PR comments on vulnerable lines |
| **SonarQube SCA** (Stage 5) | `tools.sonar.projectKey` (auto-generated as `com.bbh:<service>` if omitted), `installationName`, `authToken` / `credentialsId` | Jenkins SonarQube plugin (`withSonarQubeEnv`), `SonarScanner.MSBuild.exe` / `dotnet-sonarscanner` / `sonar-scanner` | Executes static code quality & security analysis, fetches issue counts via REST API, enforces quality gate, and posts inline PR comments |
| **Delivery & Deployment** (Stages 6, 7, 12, 13) | `deployTarget` (`openshift` or `vm`, auto-detected if omitted), `deploy.<target>.<rd\|qc>`, optional `delivery.push.<maven\|gradle>`, `delivery.pull`, `delivery.release`, `delivery.nuget`, `delivery.nexusDeliveryEnabled` | OpenShift (`oc`, `skopeo`) or VM (SSH / UrbanCode Deploy DOD plugin), Nexus credentials | Publishes the snapshot under one tag per run (`build.tag`) or the container images, downloads that snapshot in the extended pipeline, releases the files that passed the gate as the tag (or pushes the NuGet release of a .NET service) and deploys to RD and QC (gated by `release-gate.json`) |
| **Regression / Smoke / Performance** (Stages 8, 9, 10) | `tests.regression.jobs` (`urls`), `tests.smoke.jobs` (`urls`), `tests.performance.jobs` (`urls`) | Local Jenkins jobs or Parameterized Remote Trigger plugin | Triggers test jobs in parallel batches and records results in HTML report and InfluxDB |
| **HCL AppScan DAST** (Stage 11) | `dast.enabled: true`, `dast.targetUrl`, `dast.scanName`, `appId` | Running service in RD reachable at `dast.targetUrl` (optional `dast.presenceId`) | Executes dynamic runtime security scan, downloads HTML/PDF reports, enforces policy, and raises DAST findings PR |

#### C. Breakdown per Pipeline Type

| Pipeline Entry Point | Stages Executed | Required Config Sections | Produced Artifacts & PRs |
| :--- | :--- | :--- | :--- |
| `devSecOpsPipeline` *(Full Pipeline)* | All stages: 1 (Monitor), 0 (Node.js optional), 2 (Build + Unit Tests + Coverage), 3 (Nexus IQ + GoldenFix), 4 (AppScan SAST), 5 (SonarQube), 6 (Nexus Snapshot), 7 (RD Deploy), 8 (Regression), 9 (Smoke), 10 (Performance), 11 (AppScan DAST), 12 (Nexus Release), 13 (QC Deploy) | `appId`, `tools.nexusIq`, `tools.sonar`, `deploy.<target>`, `tests.<regression\|smoke\|performance>`, `dast` | `report/pipeline-report.html`, `appscan-report*.html`, `appscan-dast-report*.pdf`, `pipeline-config.yaml`, `release-gate.json`, GoldenFix PR, Static Security PR (inline SAST + SonarQube comments), DAST PR |
| `devSecOpsSecurityPipeline` *(Security Pipeline)* | Stages 1, 0 (optional), 2, 3, 4, 5, 6; optionally triggers `extendedPipeline` | `appId`, `tools.nexusIq`, `tools.sonar`, `deploy.<target>.rd` | `report/pipeline-report.html`, `appscan-report*.html`, `pipeline-config.yaml`, `release-gate.json`, `build.tag`, GoldenFix PR, Static Security PR |
| `devSecOpsExtendedPipeline` *(Extended Pipeline)* | Stages 1 (copies state and `build.tag` from `securityPipeline`), Download artifacts from Nexus Repo, 7, 8, 9, 10, 11, 12, 13 | `appId`, `deploy.<target>`, `tests.<regression\|smoke\|performance>`, `dast` | `report/pipeline-report.html`, `appscan-dast-report*.html/.pdf`, `pipeline-config.yaml`, `release-gate.json`, DAST PR |
| `devSecOpsSASTScanningPipeline` *(SAST-Only Pipeline)* | Stages 1, 0 (optional), 4 (AppScan SAST) | `appId` | `report/pipeline-report.html` (SAST view), `appscan-report*.html`, `pipeline-config.yaml`, `release-gate.json` |
| `devSecOpsNexusIqGoldenFixPipeline` *(Nexus IQ + GoldenFix)* | Stages 1, 0 (optional), 2 (Build), 3 (Nexus IQ + GoldenFix) | `tools.nexusIq.application` + `scanPatterns`, `goldenFix`, `scm.bitbucket` | `report/pipeline-report.html` (Nexus IQ + GoldenFix view), `pipeline-config.yaml`, `release-gate.json`, GoldenFix PR |

---

## 2. The Jenkinsfile: Defining Your Pipeline

The `Jenkinsfile` in your repository root specifies the services and Jenkins agent labels:

```groovy
@Library('DSOEnhanced@DSOEnhancedWithoutPortal') _

devSecOpsPipeline(
    projectNames: 'backend-api,web-gui',
    agentNames: ['linux-rhel8', 'linux-docker']
)
```

[The integration guide](INTEGRATION_GUIDE.html) has a tutorial for the first service and a diagram of each pipeline, stage by stage.

### Available Pipeline Entry Points:
- `devSecOpsPipeline`: Complete delivery pipeline (Build, Unit Tests, SAST, DAST, SonarQube, Nexus IQ, Delivery, Deployment).
- `devSecOpsSecurityPipeline`: Fast security validation (Build, Unit Tests, SAST, SonarQube, Nexus IQ, Snapshot Delivery).
- `devSecOpsExtendedPipeline`: Downstream deployment, functional/performance testing, DAST, and release promotion pipeline.
- `devSecOpsSASTScanningPipeline`: Dedicated HCL AppScan SAST pipeline.
- `devSecOpsNexusIqGoldenFixPipeline`: Dedicated automated dependency scan and GoldenFix remediation pipeline.

### A Pipeline of Your Own Design:
- When none of the five fits, a custom `Jenkinsfile` calls `devSecOpsApi` and `devSecOpsSteps` stage by stage. [The integration guide](INTEGRATION_GUIDE.html) shows a whole such pipeline, from the code to the higher test environment, with a diagram and the list of the calls that are required; the file is `examples/CustomPipelineWithoutPortal/Jenkinsfile`, and chapter 21 of the library documentation (`documentation.html`) describes every method.
- `devSecOpsStepApi`, whose calls carry a pipeline key that is checked in OneView before every step and take `failPipelineIfStepFail`, belongs to the version with the portal; see chapter 19 of `docs/USER_GUIDE_PORTAL.md`. This branch reads no pipeline key and has no `devSecOpsStepApi`.

---

## 3. The devsecops_config.yaml Configuration File

The `devsecops_config.yaml` file resides in the root directory of your repository.

### File Evaluation Order:
- The library looks for `devsecops_config.yaml` first.
- If not found, it checks for `config.yaml` (100% backward compatible).
- The library reads the `projects:` section where each service of your application is declared.

### How a value is chosen:
- A key you set is always used, also when it equals the default, so the files of earlier releases keep working.
- A value of the wrong kind (text for a number, a word for `true`/`false`, a map for a list) falls back to the library default, with an `[INIT] [WARN]` line that names the key, the value and the default.
- A name in `projectNames` that the file does not have is left out with an `[INIT] [WARN]` line; when no name is left, the run builds every service of the file.
- A key whose value the library would use anyway (the library default, or what the auto-detection finds in the repository, such as `buildTool: maven` next to a `pom.xml`) is named in an `[INIT] [INFO] ... - the key can be removed from devsecops_config.yaml` line, so you can shorten the file.

---

## 4. Multi-Service and Multi-Repository Bitbucket Support

The standalone pipeline natively supports complex project architectures:

### 1. Multiple Services in One Pipeline (Multi-Service)
- Declare multiple services under `projects:` (e.g., `backend-api` and `web-gui`).
- Each service can point to **its own independent Bitbucket repository** (`scm.bitbucket.repositoryUrl`).
- Each service maintains its own target branch (`scm.bitbucket.targetBranch`) and pull request reviewers list (`scm.bitbucket.reviewers`).

### 2. Multi-Module Projects & Version Catalogs
- Multi-module Maven projects (`pom.xml`), Gradle subprojects, and `.NET` solutions (`.sln`) are automatically discovered and built.
- Shared version catalogs across all ecosystems — Gradle (`gradle/libs.versions.toml`, `gradle.properties`, `settings.gradle(.kts)`, `java-platform`, `buildSrc`), Maven (parent `pom.xml`, imported BOMs), and .NET (`Directory.Packages.props`, `Directory.Build.props`, custom `.props`), as well as external version catalog repositories (`versionCatalogRepo`) — are parsed and updated in a single consolidated Pull Request by GoldenFix.

---

## 5. Supported Languages and Build Tools

The pipeline supports all enterprise programming languages and build tools (with automatic detection and `[WARN]` fallback when an invalid value is configured):

- **Java / Kotlin / Groovy / Android:**
  - Build via Maven (`buildTool: 'maven'`) or Gradle (`buildTool: 'gradle'` / `'android'`).
  - Standard command: `clean package -DskipTests` or `clean assemble -x test`.
  - **Plugins from the BBH Nexus:** when a Gradle or Maven step fails because a plugin is not in the repositories of the build, the step runs once more with the plugin repository of the BBH Nexus (`pluginRepositories` of the library defaults), and the console says which plugins came from it and where to add the repository.
- **Node.js / TypeScript / Angular / React / Vue:**
  - Build via npm (`buildTool: 'npm'`).
  - Standard command: `npm ci && npm run build --prod`.
  - Can also run as **Stage 0** (`build.node.enabled: true`) before Maven, Gradle, or .NET backend builds. The Gradle or Maven build and the unit test command of such a service then run with the same Node.js (`NODE_HOME`, `PATH`, `build.node.env` and the npm registry), checked first with `node -v` and `npm -v`, each within `build.node.timeoutMin` (30 minutes unless set).
- **Python:**
  - Build via pip (`buildTool: 'pip'`), auto-detected from `requirements.txt`, `pyproject.toml`, `setup.py`, or `Pipfile`.
- **SQL / PL-SQL (Liquibase):**
  - Automatic detection of database changelogs when `buildTool` is empty. With the auto-resolve of the settings on (the default), the application files come first (`pubspec.yaml`, the iOS files, `pom.xml`, `build.gradle` and the .NET files), then the Liquibase files (`liquibase.properties`, `changelog.xml`, `changelog.yaml`, `db/changelog/db.changelog-master.xml`, `src/main/resources/db/changelog/db.changelog-master.xml` and the others of chapter 14), then the Python and Node.js files, so a Maven or Gradle application that ships a Liquibase changelog stays a Maven or Gradle service; with `autoresolve parameters: false`, `detectTool()` checks them after Flutter, Maven, Gradle and .NET.
  - Command: `liquibase updateSQL` in Build artifact and `liquibase validate` in Unit tests, both with `--changelog-file=` and the changelog found in the repository, when the auto-resolve fills them (the default); with `autoresolve parameters: false`, `liquibase validate` with the flags of `build.liquibase` when it sets no command. A service with a database block gets no command from the auto-resolve: it runs `build.liquibase` and `tests.unitTests.liquibase` only when it sets them (`validate` when it sets only flags).
  - With `database.changelogFile` the service gets the database block: the Build artifact stage validates and packages the changes offline, Unit tests deploys them to a test database and runs utPLSQL with coverage, and the zip is delivered to Nexus and deployed to RD and QC with Jenkins credentials and a compile check. See [chapter 14 of the library documentation](../documentation.html#ch14).
  - The database block is for Oracle. In a repository with an application, the folder of the changelogs is a Liquibase service of its own, listed before the application service; chapter 14 shows four complete repository layouts.
  - `buildTool: sql` (also `plsql`) is for a repository of SQL and PL/SQL files without a changelog. The library writes the changelog `dso-changelog.xml` itself at the start of the run and then treats the service as a database block: files that start with `--liquibase formatted sql` are included as they are, `CREATE OR REPLACE` code runs again whenever its file changes, every other file runs once in the natural order of its path, and the files of the utPLSQL test folder go to the test database only. A repository with only such files and no `buildTool` is detected as `sql`, with `database.searchPath` set to the one top folder of the files and the JDK from the auto setup. A service with `buildTool: sql` that has a changelog after all runs as `buildTool: liquibase`, with a warning.
  - Static code analysis and validation through SonarQube (`sonar-scanner`) and AppScan SAST.
- **C# / F# / VB.NET and .NET (`dotnet` / `msbuild`):**
  - Build via `buildTool: 'dotnet'` (aliases: `'csharp'`, `'c#'`, `'net'`, `'fsharp'`, `'vbnet'`) or `'msbuild'` (aliases: `'vs'`, `'netfx'`), auto-detected from `.sln`, `.csproj`, `.fsproj`, `.vbproj`, `global.json`, `Directory.Packages.props`, `Directory.Build.props`, `packages.config`, `build.cake`, or `.nuke`.
  - **Build Modes (`build.dotnet.mode`, default `'auto'`):**
    - `'auto'`: always `'msbuild'` for `buildTool: 'msbuild'` (and `'vs'`, `'netfx'`); for `buildTool: 'dotnet'` it automatically chooses `'dotnet'` for modern SDK-style projects (`<Project Sdk="...">` targeting `net5.0`+ / `net8.0`, `global.json`, `Directory.Packages.props`), `'msbuild'` on Windows for classic `.NET Framework` projects (`packages.config`, `net48`, `<TargetFrameworkVersion>v4.*`, or explicit MSBuild/OpenCover settings), `'hybrid'` on Windows when a solution mixes classic `.NET Framework` and modern SDK projects, or `'cake'` / `'nuke'` when Cake/NUKE build scripts are used.
    - `'msbuild'`: classic Windows `NuGet.exe restore` + `MSBuild.exe` (`JAVA_HOME` is not required).
    - `'dotnet'` (or `useDotnetCli: true`): `.NET` SDK CLI (`dotnet restore`, `dotnet build`, optional `dotnet pack` & `dotnet publish`).
    - `'hybrid'`: runs `dotnet restore` + `NuGet.exe restore`, builds with `MSBuild.exe`, and executes both `vstest.console.exe` and `dotnet test`.
    - `'cake'` / `'nuke'`: runs `dotnet cake` or `build.cmd` / `./build.sh` / `nuke`.
  - **Unit Test Runners (`tests.unitTests.dotnet.runner`, default `'auto'`):** `'auto'`, `'dotnet'` (`dotnet test`), `'vstest'` (`vstest.console.exe`), `'mstest'` (`MSTest.exe`), `'nunit'` (`nunit3-console.exe`), `'xunit'` (`xunit.console.exe`), `'hybrid'`.
  - **Coverage Tools (`tests.unitTests.dotnet.coverageTool`, default `'auto'`):** `'auto'`, `'coverlet'` / `'xplat'` (`XPlat Code Coverage` in OpenCover format, the default for `dotnet test`, read by the report and by SonarQube), `'cobertura'` (Cobertura XML, counted by the report but not imported by SonarQube for C#, so a `[WARN]` is logged), `'opencover'` (`OpenCover.Console.exe`), `'dotcover'` (`dotCover.exe`), `'none'`.
  - **Invalid Parameter Handling:** any invalid `buildTool`, `mode`, `useDotnetCli`, `runner`, or `coverageTool` logs a `[WARN]` message and falls back to the auto-detected value.
  - **Build Tools and Their Paths (since 2026-12-09):** `dotnet`, `MSBuild.exe`, `nuget.exe`, `vstest.console.exe`, `MSTest.exe`, `nunit3-console.exe`, `xunit.console.exe`, `OpenCover.Console.exe`, `dotCover.exe` and `SonarScanner.MSBuild.exe` are looked for in this order: the path of the step (for example `tests.unitTests.dotnet.vstestPath`), the path of the service (`build.dotnet.dotnetPath`, `msbuildPath`, `nugetPath`, `vstestPath`, `mstestPath`, `nunitPath`, `xunitPath`, `opencoverPath`, `dotcoverPath`, `sonarScannerPath`), the path for every service (`tools.dotnet.<tool>Path` of `defaults.yaml` of the library), then the agent: `PATH`, the usual folders and, on Windows, the Visual Studio installations. A path is the folder of the tool or its file and may start with a variable of the agent (`%ProgramFiles%\dotnet`). A path that is not on the agent falls back to the next place with a `[WARN]` line for each attempt; a path that equals the default gets an `[INFO]` line that it can be removed. Most services need no path. See [chapter 8 of the integration guide](INTEGRATION_GUIDE.html#8-c-and-net-services-the-build-tools-and-their-paths).
  - **Unit Tests Without a Setting (since 2026-12-09):** a .NET service with nothing under `tests.unitTests` runs its unit tests with the runner of its build mode and with coverage. Before, the stage skipped them. With `autoresolve parameters: false` it skips them as before.
  - **Agents Without `nuget.exe`:** the MSBuild build restores the packages itself (`/restore /p:RestorePackagesConfig=true`) and says so in the console.
- **Flutter / Dart & iOS / Swift:**
  - Mobile, web, and desktop packaging with LCOV test coverage and SonarQube analysis.

---

## 6. Unit Testing and Multi-Report Code Coverage

- **Automated Multi-Report Discovery:**
  - The pipeline automatically searches all workspace directories for test reports:
    - **JaCoCo XML:** Java, Kotlin, Groovy test coverage reports.
    - **Cobertura XML & OpenCover XML:** C# / .NET Coverlet (`XPlat Code Coverage`) and `OpenCover.Console.exe` reports (supported on both Windows and Linux agents).
    - **LCOV (`lcov.info`):** JavaScript, TypeScript, Angular, Python, Flutter, and Cypress reports.
  - Visual Studio `.trx` test results (`**/TestResults/*.trx`) and JUnit XML are automatically parsed for `.NET` unit tests.
- **Node.js & Cypress Unit Testing:**
  - Dedicated support for Node.js unit and component tests via Cypress (`tests.unitTests.cypress`).
  - Seamless execution of Cypress tests (`npx cypress run --component` or custom command) within the Node.js environment.
  - Ingestion of JUnit XML test results and automatic aggregation of Cypress LCOV coverage data (`coverage/lcov.info`).
- **Per-Module Reporting:**
  - Every individual report has a dedicated log and report line showing file path, tool (`JaCoCo`, `Cobertura`, `OpenCover`, `LCOV`, `Flutter`), line count, and percentage.
- **Project Run Summary:**
  - Calculates an aggregated average line for the entire project (`All services`).
- **Release Quality Gate:**
  - `coverage.minLine` (enterprise default `60` in bundled `defaults.yaml`) enforces code coverage. If the project average is below the minimum, the release gate blocks promotion.
- **Stopping on Failed Unit Tests:**
  - By default a failing unit test command turns the stage orange and the pipeline goes on, so Nexus IQ, SAST and SonarQube still report.
  - `tests.unitTests.failPipelineOnTestFailure: true` of a Gradle, Android or Maven service stops the pipeline instead: the stage records `Unit tests failed (<reason>), pipeline was stopped` and the later stages do not run.

---

## 7. Static Application Security Testing (SAST) – HCL AppScan

Static security analysis executed in the cloud:

- **One after another by default, in parallel on request:**
  - By default the unit tests, Nexus IQ, SAST and SonarQube run one after another, as four stages of the pipeline.
  - A parallel run is asked for explicitly: tick the build parameter `RUN_SECURITY_STEPS_IN_PARALLEL` for one build, set `staticAnalysis.parallel: true` in a service of `devsecops_config.yaml` for every build of the job, or set `DSO_STATIC_ANALYSIS_PARALLEL=true` in the Jenkins environment. SAST then runs at the same time as the unit tests, Nexus IQ and SonarQube, in the Jenkins stage *Static analysis*: it generates the IRX archive in a copy of the workspace, submits the scan to HCL ASOC and reads the results when the scan ends. On a Windows agent the unit tests, Nexus IQ and SonarQube also take turns on the workspace, because a .NET build there locks the files Nexus IQ scans.
  - Jenkins shows each of the four once, as a block of its own inside the stage *Static analysis*, with its own state, time and log, in both orders. In a parallel run the report marks the stages that ran at the same time and shows how long they took one after another and in parallel ([chapter 19](#19-one-after-another-by-default-credentials-from-ois-first-2026-12-09)).
  - `staticAnalysis.parallel: false` in a service, or `DSO_STATIC_ANALYSIS_PARALLEL=false` in the Jenkins environment or in the node properties of one agent, keeps the four stages one after another.
- **Credentials Configuration:**
  - SAST and DAST of every service sign in with the one API key of the functional HCL ASOC user, kept by the DevSecOps team in the library defaults (`asoc.keyId` and the Jenkins Secret text credential named in `asoc.token` of `resources/com/bbh/devsecops/defaults.yaml`).
  - The key secret, like every credential the library hands to a tool, is looked up in OIS first and read from the Jenkins credential only when OIS does not return it ([chapter 19](#19-one-after-another-by-default-credentials-from-ois-first-2026-12-09)).
  - A service sets only its application ID; a `keyId`, `token` or `credentialsId` of a service is ignored with a `[WARN]` line:
    ```yaml
    asoc:
      appId: '10982'
    ```
- **Custom Scan Name:**
  - Optional `sast.scanName` defines custom scan naming in ASOC. `${GIT_BRANCH}` in it becomes the branch of the build, without a leading `origin/`, so the scans of two branches keep apart: `sast.scanName: 'PAYHUB-API-${GIT_BRANCH}'`.
- **Waiting for the Scan:**
  - The stage waits 50 minutes for a scan and asks every 30 seconds (`sast.pollTimeoutMin`, `sast.pollIntervalSec` of the library defaults). A service whose scan takes longer sets `asoc.pollTimeoutMin` and `asoc.pollIntervalSec`.
- **Scan Client:**
  - The IRX archive is prepared with SAClientUtil 8.0.1744, downloaded from the BBH Nexus. `saClientUtil.Linux` and `saClientUtil.Windows` in the first service of the run name another archive.

---

## 8. Dynamic Application Security Testing (DAST) – HCL AppScan

Runtime security scanning against deployed web applications:

```yaml
dast:
  targetUrl: 'https://dev-payhub.bbh.com'
  presenceId: 'presence-internal-bbh-id'
  credentialsId: 'dast-test-user-creds'
```
- `presenceId` allows secure scanning of internal applications behind the BBH firewall.

---

## 9. Code Quality – SonarQube & Alternative Badge Tokens

SonarQube analysis configuration:

```yaml
tools:
  sonar:
    installationName: 'BBH-SonarQube'
    authToken: 'sonar-auth-token-id'
    # Option 1: Direct raw badge token
    badgeToken: 'raw-token-from-sonarqube'
    # Option 2 (Alternative): Jenkins credentials secret
    badgeCredentialsId: 'jenkins-sonar-badge-secret-id'
```
> [!TIP]
> Provide **either** `badgeToken` OR `badgeCredentialsId`. Configuring both is not required.

### How the Analysis Runs:
- **Gradle, Android and Maven with analysis commands of their own** (`tools.sonar.gradle.tasks`, for Android as well, or `tools.sonar.maven.goals`) run them with the plugin of the build.
- **Every other Gradle, Android and Maven service, and every npm, pip and iOS service** is analysed with the `sonar-scanner` CLI: the Jenkins tool `sonar-scanner-cli-<version>` named in `tools.sonar.sonarScannerVersion`, otherwise `sonar-scanner` on the `PATH` of the agent. It gets `tools.sonar.<tool>.flags` (of a Gradle, Android or Maven block only the arguments that start with `-Dsonar.`), the sources of the service and the coverage report of pip (`coverage.xml`) and npm (`coverage/lcov.info`). An argument of the service wins over the one the library would add.
- **Branch and retry:** the branch of the build is passed as `-Dsonar.branch.name`. A server that refuses the branch name, as the Community Edition does, fails that attempt; the library logs a `[SONAR]` line and runs the analysis once more without the branch, and the stage fails only when the second attempt fails as well. `tools.sonar.branchAnalysis: false` skips the first attempt.
- **Quality gate:** the stage waits for the quality gate of SonarQube, 5 minutes by default (`tools.sonar.qualityGate` of the library defaults). A service sets its own `tools.sonar.qualityGate.timeoutMinutes`, or `waitForQualityGate: false` to leave the quality gate out. The console names the wait and the answer; a wait that ran out is `TIMEOUT`, an answer that could not be read is `ERROR`.

---

## 10. Dependency Security & GoldenFix – Nexus IQ

- **Nexus IQ:**
  - Open-source component vulnerability analysis:
    ```yaml
    tools:
      nexusIq:
        applicationId: 'payhub-backend-api'
    ```
- **GoldenFix Automated Pull Requests:**
  - Automatically raises vulnerable dependencies to safe versions:
    ```yaml
    goldenFix:
      enabled: true
      pullRequest: true
    ```
  - Creates a dedicated branch and opens a Bitbucket Pull Request with the updated `pom.xml`, `build.gradle`, `package.json`, `requirements.txt`, `libs.versions.toml`, `*.csproj` / `*.fsproj` / `*.vbproj`, `Directory.Packages.props`, or `packages.config` (supported on both Linux and Windows agents).

- **Shared External Version Catalog Repository (`versionCatalogRepo` Priority Upgrade):**
  - When version catalogs, parent POMs, imported BOMs, or Central Package Management files (`libs.versions.toml`, `Directory.Packages.props`, `Directory.Build.props`, `pom.xml`, `gradle.properties`) reside in a shared external Bitbucket repository used across multiple projects:
    ```yaml
    goldenFix:
      versionCatalogRepo:
        url: 'ssh://git@bitbucket.bbh.com/shared/version-catalogs.git'
        credentialsId: 'bitbucket-http-credentials'
        branch: 'main'
        path: 'catalogs/libs.versions.toml'
    ```
  - **Priority Upgrade Rule:** GoldenFix (`SharedCatalogRepositoryService`) inspects the shared `versionCatalogRepo` **first**. Any vulnerable dependency (or version property referenced by the project) that is managed in the shared catalog repository is upgraded there first, committed, pushed, and raised/updated as a shared Pull Request in the catalog repository across all participating projects.
  - Only remaining dependencies that are **not** managed in the shared version catalog are upgraded in the local project repository.
  - Without `branch` the catalog repository is read from `master` (before 2026-12-08 from `main`).
- **Pre-check build:** before GoldenFix raises a version it builds the project with it. A Maven service runs the `mvn` of `build.maven.mvnPath` for that build, and a Gradle service starts its wrapper with `sh`, so a `gradlew` without the executable bit works as well.

### Decoupled Multi-Module & Multi-Repository Static Security Flow:
For every module in a multi-module project and every repository attached to a multi-repository project:

1. **Stage 1: Build Artifact (without tests):** The pipeline first builds application artifacts for every service/module without executing unit tests (e.g., `-DskipTests` / `-x test`, or `NuGet.exe` + `MSBuild.exe` / `dotnet build` for .NET). If a Node.js build is configured (`build.node.enabled: true`), npm commands run as Stage 0 before compiling the backend application.
2. **Stage 2: Static analysis (Unit Tests with Coverage + Nexus IQ + SAST + SonarQube -> Golden PR):** the four are four blocks of the Jenkins stage *Static analysis*, each shown once. By default they run one after another; with the build parameter `RUN_SECURITY_STEPS_IN_PARALLEL` or `staticAnalysis.parallel: true` they run as parallel branches of that stage.
   - **Unit Tests & Coverage (per module/repository):** Runs automated unit tests (`vstest.console.exe`, `dotnet test`, Gradle, Maven, pytest, npm, Flutter, Cypress), parses `.trx` and JUnit XML results, and aggregates JaCoCo, Cobertura, OpenCover & LCOV code coverage per module/repository.
   - **Nexus IQ & GoldenFix:** Evaluates open-source dependencies against security policies, upgrades shared `versionCatalogRepo` catalogs first and local manifests second, and raises/updates the Golden Pull Request.
   - **SAST (HCL AppScan):** In a parallel run it compiles and queues the scan of every service in a copy of the workspace (`<WORKSPACE_TMP>/dso-sast-workspace`, on a Windows agent `<WORKSPACE_TMP>\dso-sast`), so its compile never touches the files the other branches read, then waits for the results and the reports.
   - **SonarQube:** In a parallel run it starts a service once the unit tests of every service in the same source folder have written their coverage. If code coverage was not yet calculated during Unit tests, SonarQube triggers coverage collection (`checkCoverage()`) automatically before executing the scanner, ingests test & coverage reports, and renders SonarQube badges.
3. **Stage 3: Results:** In a parallel run a failing branch turns its block red while the other branches finish, and the console and the report show how long the four stages would take one after another and how long they took at the same time.
   - The full and extended pipelines run the regression, smoke and performance tests and DAST in the same way: as four blocks of the Jenkins stage *Dynamic analysis*: one after another by default, and at the same time with `RUN_SECURITY_STEPS_IN_PARALLEL` or `dynamicAnalysis.parallel: true`.
4. **Stage 4: Static Security PR Decoration & Final Report:**
   - Posts inline SAST and SonarQube vulnerability comments with suggested remediation directly on the exact file and line of the Golden Pull Request (resolved relative to each repository root).
   - Generates the final HTML report containing the **Unit Tests** card (listed per module/repository + all-modules summary), **Code Coverage** card (listed per module/repository + summary), **SAST** report links, **SonarQube** dashboard link & badges, and **Nexus IQ GoldenFix** card with Golden Fix link, Golden Pull Request link, and SAST inline comments list.

---

## 11. Deployments and "Disable Nexus Delivery" (OpenShift & VM)

### Skipping Nexus Artifact Publishing:
If your deployment does not require publishing binaries to Nexus, toggle delivery off:

- For Virtual Machines (VM): `deploy.vm.rd.nexusDeliveryEnabled: false`
- For OpenShift containers: `deploy.openshift.rd.nexusDeliveryEnabled: false`
- For either target: `delivery.nexusDeliveryEnabled: false`, or `delivery.enabled: false`, the same switch under the name BBH uses.
- The delivery of a service is off when any of these four keys is `false`. Before 2026-12-08, `delivery.nexusDeliveryEnabled: true` won over the two keys of the deploy target.
- The pipeline skips artifact upload and suppresses delivery validation errors.

### Snapshot tag, download and release:
- Stage 6 publishes the snapshot of every service under one tag per run, `<BUILD_NUMBER>-<yyyyMMdd-HHmmss>` (UTC), and writes it to `build.tag`. A Gradle service names the files to publish in `delivery.push.gradle.artifacts`; without them it is not required. A Maven service uses `delivery.push.maven` (or the earlier `delivery.maven` with `build.buildPath`). An npm or pip service uploads its package with the Maven goals of `delivery.push.maven`, for example `deploy:deploy-file`. Stage 6 records the coordinates and the SHA-256 of every uploaded file in `nexus-delivery.json`, which the security pipeline archives and the extended pipeline copies with `build.tag`.
- The extended pipeline copies `build.tag` from the security job. Its stage *Download artifacts from Nexus Repo* downloads that snapshot into `delivery.pull.outputDirectory` when `delivery.pull` is set; an OpenShift service deploys its image instead.
- `delivery.useProjectVersion: true` in the first service that stage 6 delivers names the snapshot of the run after the project version of that service, taken from `pom.xml` or from the Gradle build files, instead of `<BUILD_NUMBER>-<yyyyMMdd-HHmmss>`. The console names it: `[NEXUS] Artifact version: <tag>`.
- A VM service is deployed to the lower test region with UrbanCode Deploy (DOD); the component versions carry the tag of `build.tag`, otherwise the build number.
- Stage 12, after the release gate, publishes the files that stage 6 uploaded once more as the release `<tag>` to `delivery.release.repositoryUrl`, without building again: a Maven, npm or pip service with its Maven goals, with `delivery.release.repositoryId` as the server ID (default: that of the snapshot upload), a Gradle service with its Gradle wrapper, logged in with `delivery.release.credentialsId` when it is set. The stage checks the SHA-256 of every file first, looks the release up before it uploads and never replaces one. `delivery.release.enabled: false` keeps the snapshot as the delivered artifact. Without a release repository (the bundled library defaults set none) the stage is not required and the snapshot stays the delivered artifact, as before; an OpenShift service delivers its image.
- In the full pipeline a .NET service pushes its NuGet package in stage 12 to `delivery.nuget.releaseSource` with `--skip-duplicate`. Without a release feed, on a virtual machine with the Nexus delivery on, the package that stage 6 pushed to `delivery.nuget.source` is the delivered package; with the Nexus delivery off, and on OpenShift, stage 12 pushes the package to `delivery.nuget.source`, as before. The extended pipeline builds no NuGet package and pushes none: on a virtual machine with the Nexus delivery on, the package that stage 6 of the security pipeline pushed stays the delivered package; with the Nexus delivery off, and on OpenShift, only stage 12 of the full pipeline pushes the package.

### The Order of the Extended Pipeline:
`devSecOpsExtendedPipeline` takes the build of the security job named in `securityPipeline` of its Jenkinsfile and runs:

1. **Monitor:** copies `pipeline-config.yaml`, `release-gate.json`, `build.tag` and `nexus-delivery.json` of the last successful build of the security pipeline.
2. **Download artifacts from Nexus Repo:** the snapshot that the security pipeline delivered.
3. **Lower test region deployment** (RD).
4. **Tests and DAST:** the regression, smoke and performance tests and DAST against the lower test region, as four blocks of the Jenkins stage *Dynamic analysis*, one after another by default; at the same time with the build parameter `RUN_SECURITY_STEPS_IN_PARALLEL` or `dynamicAnalysis.parallel: true`.
5. **Nexus release of the safe artifact** (stage 12), only while the release gate is open.
6. **Higher test environment deployment** (QC, stage 13), only when the build parameter `DEPLOY_HIGHER_ENV` is ticked and the release gate is open: every stage of the security pipeline and of the extended pipeline is green, and no scanner count is above the policy.

The verdict of the security pipeline is its `release-gate.json`. Since 2026-12-08, when the last successful build of the security job left none, or the file cannot be read, its stages are not known to be green, so the release and the QC deployment are blocked: "the previous pipeline <job> left no release-gate.json, so its stages are not known to be green". Before, such a run released and deployed as if the security pipeline had been green. An extended pipeline without `securityPipeline` copies nothing and is judged on its own stages, as before.

### Optional OpenShift QC Region:
- The `deploy.openshift.rd.regions.qc` block is entirely optional. Omitting it will not cause validation errors.

---

## 12. Telemetry, DORA Metrics, InfluxDB, and Grafana

Every stage automatically emits telemetry points to InfluxDB:

- **DORA Metrics:** Deployment Frequency, Lead Time for Changes, Change Failure Rate, Time to Restore Service (MTTR).
- **Quality & Duration Metrics:** Build duration, test counts, JaCoCo/LCOV coverage points, vulnerability totals.
- Visualize results across BBH enterprise Grafana dashboards.

The pipeline report of every run also shows:

- **Manual Actions vs DevSecOps** (at the bottom): one line per step that ran, in the order of the pipeline, recalculated on every run. *Step* shows the step with its own time. *Manual actions* adds what a person needs to start it: 10 minutes of a manual trigger for the build, Nexus IQ, SAST, SonarQube and each of the regression, smoke and performance tests, 6 hours of the CyberTrack ticket for a DAST, and nothing for the unit tests, the Nexus delivery and the deployments (the SRM ticket of the higher region counts 0 minutes). *DevSecOps Automated Actions* shows the time of the pipeline; of the steps that run in parallel only the longest has a time. *Time gained* is the saving in percent, and the line *Summary* gives both totals and the gain in seconds, minutes and percent. With more than one service, every step lists all configured services with the time the step took for each. The minutes are `report.manualEffort` in the library defaults.

---

## 13. Complete devsecops_config.yaml Template with Field Reference

```yaml
# ==============================================================================
# BBH DevSecOps Pipeline Configuration (Standalone / Without Portal)
# Place this file at repository root: devsecops_config.yaml
# ==============================================================================

projects:
  # ----------------------------------------------------------------------------
  # SERVICE 1: Backend API (Java / Spring Boot with Maven)
  # ----------------------------------------------------------------------------
  backend-api:
    # 1. Source Control Management (Bitbucket)
    scm:
      bitbucket:
        repositoryUrl: 'ssh://git@bitbucket.bbh.com/pay/payhub-backend.git'
        credentialsId: 'bitbucket-ssh-key'
        targetBranch: 'main'
        reviewers: ['john.doe@bbh.com', 'jane.smith@bbh.com']

    # 2. Build Stage
    build:
      tool: 'maven'                               # Supported: maven, gradle, android, dotnet, msbuild, npm, pip, ios, liquibase, sql, flutter
      tasks: 'clean package -DskipTests'          # Build command

    # 3. Unit Tests & Code Coverage
    unitTests:
      tasks: 'test'                               # Test execution command
    coverage:
      minimum: 80                                 # Minimum required coverage (%)
      # reportPath: empty = auto-detect JaCoCo XML, Cobertura XML, OpenCover XML & LCOV throughout project

    # 4. Static Application Security Testing (HCL AppScan SAST)
    asoc:
      appId: '10982'                              # Application ID in HCL ASOC (the API key comes from the library defaults)
    sast:
      scanName: 'PAYHUB-BACKEND-API'              # Optional custom scan label

    # Stages one after another by default: set true to run them at the same time in every build of the job
    # staticAnalysis:  {parallel: true}           # Unit tests, Nexus IQ, SAST and SonarQube at the same time
    # dynamicAnalysis: {parallel: true}           # Regression, smoke and performance tests and DAST at the same time

    # 5. Security & Code Quality Tools
    tools:
      nexusIq:
        applicationId: 'payhub-backend-api'       # Exactly ONE app per service
      sonar:
        installationName: 'BBH-SonarQube'         # Jenkins SonarQube tool name
        authToken: 'sonar-auth-token-id'          # Jenkins credentials ID
        badgeCredentialsId: 'sonar-badge-secret'  # Or use badgeToken: '...'

    # 6. Automated Vulnerability Remediation (GoldenFix)
    goldenFix:
      enabled: true                               # Run GoldenFix analysis
      pullRequest: true                           # Open automated Bitbucket PR
      versionCatalogRepo:
        url: 'ssh://git@bitbucket.bbh.com/shared/catalogs.git'
        credentialsId: 'bitbucket-http-credentials'
        branch: 'main'
        path: 'catalogs/libs.versions.toml'

    # 7. Deployment & Delivery
    deploy:
      openshift:
        rd:
          nexusDeliveryEnabled: false             # false = skip Nexus artifact push
          appName: 'payhub-backend'
          namespace: 'payhub-dev'
          deployment: 'payhub-backend-deployment'

    # 8. Optional settings that came with the corrections made at BBH (chapter 18)
    # tests:
    #   unitTests:
    #     failPipelineOnTestFailure: true         # Gradle, Android, Maven: stop the pipeline when the unit tests fail
    # asoc:
    #   pollTimeoutMin: 90                        # Minutes to wait for the SAST scan (library default 50)
    #   pollIntervalSec: 30                       # Seconds between two status polls (library default 30)
    # sast:
    #   scanName: 'PAYHUB-API-${GIT_BRANCH}'      # ${GIT_BRANCH} becomes the branch of the build
    # saClientUtil:                               # First service of the run only: another SAClientUtil archive
    #   Linux: 'https://tools.bbh.com/nexus/.../SAClientUtil_Linux.zip'
    #   Windows: 'https://tools.bbh.com/nexus/.../SAClientUtil_Win.zip'
    # tools:
    #   sonar:
    #     qualityGate:
    #       waitForQualityGate: true              # false leaves the quality gate out
    #       timeoutMinutes: 15                    # Minutes to wait for the quality gate (library default 5)
    # delivery:
    #   enabled: false                            # Same switch as nexusDeliveryEnabled: false
    #   useProjectVersion: true                   # Snapshot named after the version of pom.xml or the Gradle build

  # ----------------------------------------------------------------------------
  # SERVICE 2: Web Frontend (Angular / Node.js)
  # ----------------------------------------------------------------------------
  web-gui:
    scm:
      bitbucket:
        repositoryUrl: 'ssh://git@bitbucket.bbh.com/pay/payhub-gui.git'
        credentialsId: 'bitbucket-ssh-key'
        targetBranch: 'main'
        reviewers: ['john.doe@bbh.com']

    build:
      tool: 'npm'
      tasks: 'npm ci && npm run build --prod'

    unitTests:
      tasks: 'npm test -- --watch=false --browsers=ChromeHeadless'
      cypress:
        enabled: true                             # Enable Cypress component/unit tests
        command: 'npx cypress run --component'    # Custom test execution command
        reportsDir: 'cypress/results'             # Folder containing JUnit XML results
    coverage:
      minimum: 80

    asoc:
      appId: '10983'

    tools:
      nexusIq:
        applicationId: 'payhub-web-gui'
      sonar:
        installationName: 'BBH-SonarQube'
        authToken: 'sonar-auth-token-id'
        badgeToken: 'raw-badge-token-gui'

    goldenFix:
      enabled: true
      pullRequest: true

    deploy:
      openshift:
        rd:
          nexusDeliveryEnabled: false
          appName: 'payhub-gui'
          namespace: 'payhub-dev'
          deployment: 'payhub-gui-deployment'
```

---

### Non-Technical Field Quick Reference:

| YAML Key | Meaning | Example Value | Required? |
|---|---|---|:---:|
| `projects.<service>` | Identifier name of your component | `backend-api` | <span class="badge badge-required">YES</span> |
| `scm.bitbucket.repositoryUrl` | Git repository SSH URL | `ssh://git@bitbucket.bbh.com/...` | <span class="badge badge-required">YES</span> |
| `scm.bitbucket.targetBranch` | Main branch to build | `main` | <span class="badge badge-required">YES</span> |
| `build.tool` | Compilation tool | `maven`, `gradle`, `android`, `dotnet`, `msbuild`, `npm`, `pip`, `ios`, `liquibase`, `sql`, `flutter` | <span class="badge badge-required">YES</span> |
| `build.tasks` | Build command string | `clean package -DskipTests` | <span class="badge badge-required">YES</span> |
| `unitTests.tasks` | Test command string | `test` or `npm test` | <span class="badge badge-optional">OPTIONAL</span> |
| `unitTests.cypress.enabled` | Enable Cypress component tests | `true` or `false` | <span class="badge badge-optional">OPTIONAL</span> |
| `unitTests.cypress.command` | Custom Cypress command | `npx cypress run --component` | <span class="badge badge-optional">OPTIONAL</span> |
| `unitTests.cypress.reportsDir` | Cypress JUnit reports dir | `cypress/results` | <span class="badge badge-optional">OPTIONAL</span> |
| `coverage.minimum` | Quality gate threshold | `80` | <span class="badge badge-default">DEFAULT 80</span> |
| `asoc.appId` | AppScan application ID of the service (SAST and DAST); the API key is set once in the library defaults | `10982` | <span class="badge badge-required">YES</span> |
| `sast.scanName` | ASOC scan display name | `PAYHUB-NIGHTLY` | <span class="badge badge-optional">OPTIONAL</span> |
| `tools.sonar.authToken` | SonarQube authentication secret | `sonar-token-id` | <span class="badge badge-required">YES</span> |
| `tools.sonar.badgeToken` | Sonar badge token (raw) | `raw-token-string` | <span class="badge badge-optional">1 OF 2</span> |
| `tools.sonar.badgeCredentialsId` | Sonar badge secret in Jenkins | `sonar-badge-cred` | <span class="badge badge-optional">1 OF 2</span> |
| `tools.nexusIq.applicationId` | Single app ID in Nexus IQ | `payhub-backend-api` | <span class="badge badge-required">YES</span> |
| `goldenFix.pullRequest` | Auto-create remediation PR | `true` | <span class="badge badge-default">DEFAULT TRUE</span> |
| `nexusDeliveryEnabled` | Toggle Nexus delivery | `false` | <span class="badge badge-optional">OPTIONAL</span> |
| `delivery.enabled` | Toggle Nexus delivery, the name BBH uses | `false` | <span class="badge badge-optional">OPTIONAL</span> |
| `delivery.useProjectVersion` | Name the snapshot after the project version | `true` | <span class="badge badge-optional">OPTIONAL</span> |
| `tests.unitTests.failPipelineOnTestFailure` | Stop the pipeline when the unit tests fail | `true` | <span class="badge badge-optional">OPTIONAL</span> |
| `asoc.pollTimeoutMin` | Minutes to wait for the SAST scan | `90` | <span class="badge badge-default">DEFAULT 50</span> |
| `tools.sonar.qualityGate.timeoutMinutes` | Minutes to wait for the quality gate | `15` | <span class="badge badge-default">DEFAULT 5</span> |

---

## 14. Auto-Resolve in Standalone Mode (`autoresolve parameters: true`)

The standalone library features automated repository stack detection (`RepoStackAutoResolver`).

### Default Behaviour:
Auto-resolve is enabled by default (`autoresolve parameters: true`). Application teams can omit build tool details, compiler paths, Node.js directories, and Sonar properties from `devsecops_config.yaml`.

### Minimal Configuration Example:
Application teams need to provide only the application ID in `devsecops_config.yaml`; the AppScan API key is the one of the functional user in the library defaults:
```yaml
projects:
  payment-service:
    appId: "APP-54321"
```

The pipeline automatically resolves the build tool (Maven, Gradle, Android, iOS, Flutter, C# / .NET, Liquibase, SQL / PL/SQL files, Python or npm), compiler version, Stage 0 Node.js frontend, OpenShift target, and SonarQube properties from the repository workspace files.

### Disabling Auto-Resolve:
To mandate strict manual configuration and disable heuristic resolution, set `autoresolve parameters: false`:
```yaml
projects:
  payment-service:
    autoresolve parameters: false
    buildTool: maven
    deployTarget: vm
    appId: "APP-54321"
```

---

## 15. Auto-Resolved Parameters Reference

The build tool is detected in this order, in the library and in **Read sources / Autofill** of OneView alike: `pubspec.yaml` (Flutter), the iOS files, `pom.xml` (Maven), the Gradle files (Android with an `AndroidManifest.xml`), the .NET files, a Liquibase changelog, the Python files, `package.json` or `angular.json` at the root (npm), and at last a repository of only SQL and PL/SQL files (`sql`).

| Setting / Field | Target Key / Form Field | Workspace Indicator / Manifest | Resolved Default Value |
|---|---|---|---|
| Build Tool | `buildTool` | `pom.xml` present | `maven` |
| Build Tool | `buildTool` | `Podfile`, `Package.swift`, `*.xcodeproj` or `*.xcworkspace` present | `ios` |
| Build Tool | `buildTool` | `build.gradle(.kts)`, `settings.gradle(.kts)` or `gradle/wrapper/gradle-wrapper.properties` present | `gradle` |
| Build Tool | `buildTool` | Gradle files and `AndroidManifest.xml` at the root or in `app/src/main` | `android` |
| Build Tool | `buildTool` | `changelog.xml`, `changelog.yaml`, `liquibase.properties` | `liquibase` |
| Build Tool | `buildTool` | `pubspec.yaml` present | `flutter` |
| Build Tool | `buildTool` | `requirements.txt`, `pyproject.toml`, `setup.py`, `Pipfile` | `pip` |
| Build Tool | `buildTool` | `package.json` or `angular.json` at the root and none of the files above | `npm` |
| Build Tool Auto Setup | `buildToolAutoSetup` | Set to `true` whenever Maven or Gradle is detected | `true` |
| Java / JDK Version | `build.maven.javaVersion` / `build.gradle.javaVersion` | `<java.version>`, `<maven.compiler.source>`, `<maven.compiler.target>`, `<release>` in `pom.xml`, or `jvmToolchain`, `sourceCompatibility` in `build.gradle` | Matched JDK version (`17`, `21`, `11`, `8`) |
| Gradle Version | `build.gradle.version` | `distributionUrl` in `gradle/wrapper/gradle-wrapper.properties` | Exact Gradle wrapper version (e.g. `8.7`, `7.6`) |
| Node.js Stage 0 Enabled | `build.node.enabled` | `package.json` exists in root or standard frontend folders | `true` |
| Node.js Directory | `build.node.dir` | Detected subfolder holding `package.json` | `.`, `frontend`, `web`, `client`, or `ui` |
| Node.js Engine Version | `build.node.version` | `engines.node` in `package.json` (e.g. `>=20.0.0`) | Major Node version (e.g. `20`) |
| Cypress Unit Testing | `tests.unitTests.node.cypress` | `cypress` in `devDependencies` / `dependencies` of `package.json` | `true` |
| Jest Unit Testing | `tests.unitTests.node.jest` | `jest` in `devDependencies` / `dependencies` of `package.json` | `true` |
| Liquibase Build Command | `build.liquibase.commands` | Detected `changelog.xml` / `liquibase.properties` | `['updateSQL']` |
| Liquibase Test Command | `tests.unitTests.liquibase.commands` | Liquibase build tool | `['validate']` |
| Deployment Target | `deployTarget` | `Dockerfile`, `Containerfile`, `openshift/`, `k8s/`, `helm/` present | `openshift` (otherwise defaults to `vm`) |
| Sonar Project Key | `tools.sonar.projectKey` | Empty or missing in config | `com.bbh:<projectName>` or `com.bbh:<appName>` |
| Sonar Language | `sonar.language` | Source tree inspection (`pubspec.yaml` -> `dart`, `requirements.txt` -> `py`, Kotlin files -> `kotlin`, Liquibase -> `sql`, else `java`) | Detected language code |
| Sonar Sources Directory | `sonar.sources` | Missing `sonar-project.properties` | `src/main/java` (Java), `src/main/kotlin` (Kotlin), `lib` (Dart), `db` (SQL), `src` or `.` (Python) |
| Sonar Tests Directory | `sonar.tests` | Missing `sonar-project.properties` | `src/test/java` (Java), `src/test/kotlin` (Kotlin), `test` (Dart), `tests` (Python) |
| Sonar Java Binaries | `sonar.java.binaries` | Maven: `target/classes`; Gradle: `target/classes,build/classes/java/main` | Standard build output directories |
| Sonar Submodules | `sonar.modules` | Submodules in `pom.xml` (`<module>`) or `settings.gradle` (`include '...'`) | Comma-separated module names |
| Sonar Branch Pinning | `sonar.branch.name` | Auto-detected from pipeline branch (`CHANGE_BRANCH`, `BRANCH_NAME`, `GIT_BRANCH`) | Active evaluated branch (never master) |

---

## 16. Bitbucket Pull Request Decoration & Shift-Left Feedback

Security feedback is reported directly in Bitbucket Pull Requests:

1. **Static Analysis Consolidated Pull Request**:
   - Nexus IQ GoldenFix safe dependency updates, AppScan SAST inline vulnerability comments, and SonarQube quality findings are presented together in a single Pull Request review.
   - Findings marked as `Noise` are automatically excluded.
2. **Dynamic Analysis Dedicated Pull Request**:
   - DAST dynamic runtime findings are placed in a dedicated separate Pull Request to isolate runtime operational issues from source code changes.

### Pull Request of the Analysed Branch, Limits and Repeated Runs:
- **Where a comment goes:** the findings and the fix AppScan recommends are read from the AppScan on Cloud REST API (`Issues/Scan/<scan id>` and `Issues/<issue id>/Details`), not from the PDF or HTML report. A finding in a file the pull request changes is a comment of that file under the line of the finding. A finding in a file the pull request does not change is written in one pull request comment per file, which names the file and the line. A Nexus IQ upgrade is commented in the same way on the manifest that declares the dependency, with the version Nexus IQ recommends; AppScan knows only its own findings, so that fix comes from Nexus IQ. If the AppScan API gives no list of issues, a `[WARN]` line says so and the comments are built from the HTML report as before.
- **The pull request of the developer:** in a pull request build, or when the analysed branch has an open pull request in Bitbucket, that pull request gets the comments of the SAST, Nexus IQ and SonarQube findings and one summary comment. Branches the library creates itself (`GoldenFix-*`, `security-*`) are left out.
- **Limits:** `pullRequestDecoration.maxComments` (default 25) is the number of comments one run adds to one pull request; `pullRequestDecoration.sastMinSeverity` (default `MEDIUM`) and `pullRequestDecoration.sonarMinSeverity` (default `MAJOR`) leave out the findings below them. A wrong value falls back to its default with a `[WARN]` line, and a value equal to the default is named in an `[INFO]` line as a key that can be removed.
- **Repeated runs:** the library reads the comments that are already on the pull request and adds only those that are missing, so a second run of the same commit adds no duplicate.
- **Shared version catalog repository:** the clone of `goldenFix.versionCatalogRepo` signs in the way the push of the GoldenFix branch does: an SSH URL with the SSH key credential, an HTTPS URL with `authType: bearer` with a Secret text credential as the access token, any other HTTPS URL with a username and password credential. `credentialsId` and `authType` of the catalog fall back to those of `scm.bitbucket` of the service, and the credential never appears in the log.

---

## 17. SAST REST API and the AppScan API key

Static analysis communicates directly with HCL AppScan on Cloud via REST API v4:

- **Authentication:** Obtains an API bearer token with the one API key of the functional user, `asoc.keyId` and the Secret text credential named in `asoc.token` of `resources/com/bbh/devsecops/defaults.yaml` of the library. DAST reuses the token of SAST. A `keyId`, `token` or `credentialsId` under `asoc`, `sast` or `dast` of a service is ignored with a `[WARN]` line.
- **Kind of the credential:** `asoc.credentialsType` of the library defaults is `secretText`, as before, or `usernamePassword`: one Jenkins Username with password credential, named in `asoc.token`, that holds the Key ID as the user name and the key secret as the password. Another value stops the sign-in with the two supported values. Like the key itself it is a library default, not a setting of a service.
- **Upload:** the IRX archive is uploaded as `uploadedFile` and the scan is queued with `ApplicationFileId`, as the REST API of AppScan on Cloud expects now.
- **Proxy password:** the password of the proxy account is fetched from the OIS host `qcoisapi.bbh.com` with the API key of that host, and the shell does not trace the call.
- **No secret on the console:** the sign-in body is written to the temporary folder of the build and removed after the call.
- **Noise Filtering:** Findings marked with status `Noise` in the AppScan portal are filtered out and not counted against the release quality gate.

---

## 18. Corrections Made at BBH (2026-12-08)

The corrections that BBH made on its copy of this branch while its projects ran the pipelines are part of the library since 2026-12-08. Every new key is optional, and a `devsecops_config.yaml` without them keeps working.

### New Optional Keys of a Service:

| Key | What it does | Without it |
|---|---|---|
| `tests.unitTests.failPipelineOnTestFailure` | `true` stops the pipeline when the unit test command of a Gradle, Android or Maven service fails | The stage turns orange and the pipeline goes on |
| `delivery.enabled` | `false` switches the Nexus delivery of the service off | `delivery.nexusDeliveryEnabled` and the keys of the deploy target decide |
| `delivery.useProjectVersion` | `true` in the first delivering service names the snapshot of the run after the project version of `pom.xml` or of the Gradle build files | `<BUILD_NUMBER>-<yyyyMMdd-HHmmss>` |
| `asoc.pollTimeoutMin`, `asoc.pollIntervalSec` | The wait for the SAST scan of the service | 50 minutes, every 30 seconds |
| `tools.sonar.qualityGate.waitForQualityGate`, `timeoutMinutes` | Whether and how long the service waits for its quality gate | It waits, 5 minutes |
| `saClientUtil.Linux`, `saClientUtil.Windows` | Another SAClientUtil archive, read from the first service of the run | SAClientUtil 8.0.1744 from the BBH Nexus |
| `${GIT_BRANCH}` in `sast.scanName` | The branch of the build in the name of the SAST scan | The name as written |

`asoc.credentialsType` (`secretText` or `usernamePassword`) is a key of the library defaults, see [chapter 17](#17-sast-rest-api-and-the-appscan-api-key).

### What Changes Without a New Key:
- **Build artifact** is `PASS`, no longer `NOT_REQUIRED`, when no service of the run has a Node.js build.
- The Nexus delivery of a service is off when any of `delivery.enabled`, `delivery.nexusDeliveryEnabled`, `deploy.openshift.rd.nexusDeliveryEnabled` and `deploy.vm.rd.nexusDeliveryEnabled` is `false`; before, `delivery.nexusDeliveryEnabled: true` won over the keys of the deploy target.
- The version catalog repository of GoldenFix is read from `master` when it names no branch; before, from `main`.
- A service with `build.node.enabled: true` needs Node.js on the agent for its Gradle or Maven build and its unit tests as well, and each of them is limited to `build.node.timeoutMin` (30 minutes unless set).
- The archive of the Linux AppScan client is downloaded with `curl -k`, and the AppScan `prepare` step shows its output in the console.
- An OpenShift service applies its BuildConfig on every build.

### What Was Not Taken Over From the Copy of BBH:
- The SAST scanning pipeline keeps its *Build artifact* stage.
- `tools.sonar.addBadges`, the SonarQube badges in the description of the job, stays a setting that is off unless a service sets it.
- A service cannot set an AppScan API key of its own, nor the kind of its credential; both stay library defaults.
- The security pipeline keeps `pipeline-config.yaml` and `nexus-delivery.json` among the files it archives.

---

## 19. One After Another by Default, Credentials From OIS First (2026-12-09)

### The Order of the Stages:
Since 2026-12-09 every pipeline runs its stages one after another by default. Before, the unit tests, Nexus IQ, SAST and SonarQube ran at the same time by default, and so did the regression, smoke and performance tests and DAST. A parallel run is now asked for explicitly. For each of the two groups the first of these that holds `true` or `false` decides:

| Order | Where | What it does |
|---|---|---|
| 1 | The Jenkins environment variable `DSO_STATIC_ANALYSIS_PARALLEL` or `DSO_DYNAMIC_ANALYSIS_PARALLEL` | `true` runs the group at the same time, `false` one after another, whatever the build and the settings say |
| 2 | The build parameter `RUN_SECURITY_STEPS_IN_PARALLEL` of the full, security and extended pipelines | Ticked, both groups of that build run at the same time. Not ticked, the default, the settings are read |
| 3 | `staticAnalysis.parallel` and `dynamicAnalysis.parallel` of a service in `devsecops_config.yaml`, or of the library defaults | `true` runs the group at the same time, unless another service of the run sets `false` |
| 4 | Nothing set | One after another |

- A `devsecops_config.yaml` that holds `staticAnalysis.parallel: true` or `dynamicAnalysis.parallel: true` from before keeps its parallel run. A file without the keys now runs one after another; `false` equals the default and the console says that the key can be removed.
- `RUN_SECURITY_STEPS_IN_PARALLEL` appears on the page *Build with Parameters* from the second build of a job after the update, as Jenkins reads the parameters of a job from its last build. A security pipeline that starts the extended pipeline hands the ticked parameter on. The parameter was named `RUN_IN_PARALLEL` until 2026-12-15: a build that still receives the former name ticked runs in parallel as before and the console names the new parameter, and from the second build of a job after the update a job or a script that starts it passes `RUN_SECURITY_STEPS_IN_PARALLEL`.
- The first `[STATIC]` and `[DYNAMIC]` line of a run names what decided, for example `[STATIC] Unit tests, Nexus IQ, SAST and SonarQube run one after another, the default - the build parameter RUN_SECURITY_STEPS_IN_PARALLEL or staticAnalysis.parallel: true runs them at the same time` or `[STATIC] Unit tests, Nexus IQ, SAST and SonarQube run at the same time (the build parameter RUN_SECURITY_STEPS_IN_PARALLEL is ticked)`.

### What Jenkins and the Report Show in a Parallel Run:
- The Jenkins stage *Static analysis* holds four blocks, *Unit tests*, *Dependencies scan (Nexus IQ)*, *SAST - Static Application Security Tests - HCL AppScan* and *SCA (SonarQube)*, and *Dynamic analysis* holds the three tests and DAST. Each block has its own state, time and log, so it is visible what is running, what has ended and what failed. Since 2026-12-15 a pipeline lists the checks of a group once and runs that one list one after another or as parallel branches (*Unit tests*, *Nexus IQ*, *AppScan* and *SonarQube*; *Regression tests*, *Smoke tests*, *Performance tests* and *DAST*), so Jenkins shows every check once in both orders and no stage as skipped because of the order.
- The panel *Pipeline Stages* of the report opens a group that ran at the same time with a *Parallel block* line that names its stages, the time together and the time one after another; a dashed *AT THE SAME TIME* link joins the stages where a run one after another has an arrow; each stage says with which stages it ran in parallel; and the header of the report names the groups. A run one after another shows none of these.

### Credentials From OIS First:
Every credential that the library itself hands to a tool is looked up in OIS (One Identity Safeguard, the host of `platform.oisHost`) first, with the A2A certificate that already fetches the password of the proxy account. Only when OIS does not return it, the library reads the Jenkins credential of the same ID, as before. Nothing has to be set for it, and a job whose credentials are in Jenkins only keeps running.

For a credentials ID the library tries, in this order:

1. the A2A key of the credential in `platform.ois.credentials.<credentials ID>`;
2. the account of that name: the accounts that the certificate may retrieve are listed once per build, and the one named like the credentials ID (or like `account:` of its entry) is read;
3. the Jenkins credentials store, with the credentials ID;
4. the settings as they are: a step without a credentials ID runs as before, and a credential that neither OIS nor Jenkins has fails the step as before.

| Looked up in OIS first | Read from Jenkins only |
|---|---|
| The AppScan API key secret (`asoc.token`), the SonarQube token of the calls the library makes itself (`tools.sonar.authToken`) and the badge token, the Nexus IQ user of GoldenFix (`nexusiqP`), the Nexus user of the release with Gradle, the Bitbucket user or token (`scm.bitbucket.credentialsId`), the InfluxDB token and the database user of a Liquibase target | What a Jenkins plugin reads by its ID: the Nexus IQ scan and the SonarQube analysis themselves, the checkout with `git` and Git over SSH, the OpenShift token, the `.npmrc` Secret file, the user and token of a remote test job, the secrets of a Flutter build and the NuGet API key; and every credential of a build on a Windows agent |

- The console names the source of every credential once: `[OIS] <ID>: read from OIS on <host> (...)`, `[OIS] <ID>: ... - the Jenkins credentials are used` or `[WARN] [OIS] <ID>: <reason> - falling back to the Jenkins credentials`.
- The password never passes through Jenkins: a shell step on the agent reads it into a file only the user of the agent can read, outside the workspace, the step that needs it reads the file with the trace of the shell off, and the file is removed when the step ends. It is not in the console log and not in the *Pipeline Steps* view.
- A password that OIS returned is used; when the tool refuses it, the step fails and the Jenkins credential is not tried after it. `platform.ois.credentials.<credentials ID>: false` leaves one credential to Jenkins, and `platform.ois.enabled: false` all of them.
- OIS returns a password and no user name: for a user and password credential the user name is `username:` of its entry, else the name of the account.
- Not yet run against the OIS of BBH: the two requests that list the accounts, the answers of `get-a2a-password.sh` and the trust of the certificate of OIS are to be confirmed in a pilot build. Until then a refusal of OIS costs one request per build and the Jenkins credentials are used.

```yaml
platform:                                  # in resources/com/bbh/devsecops/defaults.yaml of the library, next to defaults:
  ois:
    enabled:             true              # false: the Jenkins credentials only
    certificate:         "PROXY_ASOCJenk"  # the A2A certificate files under resources/a2a-certs
    lookupByAccountName: true              # false: only the credentials listed below are read from OIS
    caBundle:            ""                # CA file on the agent for the request that lists the accounts
    insecure:            false             # true: that request does not check the certificate of OIS
    credentials:
      sonar-token: "<A2A key>"             # a Secret text credential
      nexusiqP:                            # a user and password credential
        account:  "svc_nexusiq"            # the account in OIS [default: the credentials ID]
        username: "svc_nexusiq"            # the user name for the tool [default: the name of the account]
      influx-token: false                  # read from Jenkins only
```

---

## 20. Every Check Once in Jenkins (2026-12-15)

### What Jenkins Shows:
Until 2026-12-15 a build showed the unit tests, Nexus IQ, SAST and SonarQube twice: four stages for the order one after another and the stage *Static analysis (in parallel)* for the parallel run, one of the two skipped. The regression, smoke and performance tests and DAST were shown twice in the same way. A pipeline now holds one list of the checks of a group and runs that list one after another or in parallel, so Jenkins shows every check once.

| Stage in Jenkins | Blocks inside it, in both orders | Names of the branches in a parallel run |
|---|---|---|
| *Static analysis* (full and security pipelines) | *Unit tests*, *Dependencies scan (Nexus IQ)*, *SAST - Static Application Security Tests - HCL AppScan*, *SCA (SonarQube)* | *Unit tests*, *Nexus IQ*, *AppScan*, *SonarQube* |
| *Dynamic analysis* (full and extended pipelines) | *Regression tests (>60% user stories coverage)*, *Smoke tests*, *Performance tests*, *DAST - Dynamic Application Security Tests - HCL AppScan* | *Regression tests*, *Smoke tests*, *Performance tests*, *DAST* |

- Each block has its own state, time and log, as a stage had before. No stage is shown as skipped because of the order.
- The names of the stages in the report, in the pull request comments and in the metrics are unchanged, and so is the *Parallel block* of the report in a parallel run ([chapter 19](#19-one-after-another-by-default-credentials-from-ois-first-2026-12-09)).

### The Build Parameter RUN_SECURITY_STEPS_IN_PARALLEL:
- The build parameter of the full, security and extended pipelines that asks for the parallel run is named `RUN_SECURITY_STEPS_IN_PARALLEL`. It is not ticked by default: the checks run one after another unless a setting asks otherwise. Ticked, both groups of that build run at the same time.
- It was named `RUN_IN_PARALLEL` from 2026-12-09 to 2026-12-15. A build that still receives the former name ticked runs in parallel, and the console says: `the build parameter RUN_IN_PARALLEL is the former name of RUN_SECURITY_STEPS_IN_PARALLEL - it still works, name the new one in the jobs and scripts that start this pipeline`.
- Jenkins hands a parameter to a build only while the job declares it. The first build of a job after the update still knows the former name; from the second build on the page *Build with Parameters* shows the new one. A job or a script that starts a pipeline with `RUN_IN_PARALLEL=true` has to name `RUN_SECURITY_STEPS_IN_PARALLEL` from then on. The security pipeline hands the tick to the extended job under both names, so the two jobs need not be updated at the same moment.
- `staticAnalysis.parallel` and `dynamicAnalysis.parallel` of `devsecops_config.yaml`, the environment variables `DSO_STATIC_ANALYSIS_PARALLEL` and `DSO_DYNAMIC_ANALYSIS_PARALLEL` and the order in which they decide are unchanged.

### In a Pipeline of Your Own Design:
`devSecOpsSteps.staticAnalysis(devSecOpsApi)` and `devSecOpsSteps.dynamicAnalysis(devSecOpsApi)`, each called in one stage of the Jenkinsfile, show the same blocks. To offer the tick on the page *Build with Parameters*, declare the parameter; the two steps read it. `examples/CustomPipelineWithoutPortal/Jenkinsfile` does so:

```groovy
parameters {
    booleanParam(name: 'RUN_SECURITY_STEPS_IN_PARALLEL', defaultValue: false, description: 'Run security and quality checks in parallel')
}

stage('Static analysis') {
    steps { script { devSecOpsSteps.staticAnalysis(devSecOpsApi) } }
}
```

A Jenkinsfile that calls `devSecOpsSteps.unitTests`, `dependenciesScan`, `sast` and `sonarQube` in stages of its own keeps its stages as they are: the library opens no further stage inside them.

### Image Labels of an OpenShift Build:
A correction from the `developer` branch of BBH. The labels `com.bbh.app.name`, `com.bbh.app.version` and `com.bbh.image.build` are now also written to the `Dockerfile` of the build context (`buildContext` of `deployment.openshift.rd`), the file the image is built from. Before, they were appended only to the file of `dockerFilePath`, after it had been copied to the build context, so an image whose Dockerfile lies in another folder than its build context was built without them. Nothing has to be set. The console names the file: `[OPENSHIFT] <service>: the image labels are written to <build context>/Dockerfile, the Dockerfile the image is built from`.
