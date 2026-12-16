# DevSecOps Jenkins Shared Library — Change Roadmap

A record of the work delivered on this library, grouped by theme and ordered as it was released. Each entry states what changed and why it mattered. Details for any item are in `documentation.confluence`, the complete single-page documentation of the library, and in the `documentation.html` and `documentation.md` rendered from it.

**Sections 1 to 8, delivered across six releases** — 30 files changed, six new components, and the automated check suite grown from 176 to 191 checks, all passing. Sections 9 to 15 bring the suite to 742 checks: 14 static checks, 11 query script scenarios, 27 coverage scan scenarios, 167 sandbox scenarios, 16 coverage scenarios, 5 static analysis scenarios, 411 pipeline scenarios, 72 portal scenarios and 19 compatibility scenarios, all passing.

---

## 1. Pipeline state integrity

| Change | Description |
|--------|-------------|
| **Single pipeline state per build** | Jenkins gives every shared-library global its own binding, so the stage layer and the reporting layer were each working against a separate, private copy of the pipeline state. Every stage now receives the entry point's own API instance, leaving exactly one state per build. |
| **Release gate restored** | The same defect meant the release gate evaluated an empty state and returned `allowed: true` with no violations on every run, so findings above policy never blocked a release or a QC deployment. Builds released while that defect was live should be reviewed. |
| **Report diagnostics** | The report now writes an explicit warning to the build log when it is handed a state no stage ever populated, so this class of failure announces itself instead of rendering a plausible-looking empty report. |

## 2. Security finding accuracy

| Change | Description |
|--------|-------------|
| **Single AppScan report parser** | SAST and DAST severity counts were read by two different parsers that disagreed, and a report whose findings live only in the summary table was counted as zero — a stage with real High findings reported green. Both paths now share one parser that reads the figures printed in the AppScan report itself. |
| **Count reconciliation at reporting time** | The archived report is re-read when the HTML report is produced; if it disagrees with what was recorded during the scan, the stage status, the Security Gates table and the release gate all follow the archived report and the discrepancy is logged. |
| **DAST report validation** | A failed report request previously wrote the error payload into the report file, which was then parsed as zero findings and passed the stage. The downloaded file is now validated as a genuine report, and a DAST stage can only be green when one was parsed. |
| **DAST report polling** | The fixed 30-second wait before download was replaced with polling against a configurable timeout, removing the timeout-driven failures on scans whose reports take longer to render. |

## 3. Automated dependency remediation (GoldenFix)

| Change | Description |
|--------|-------------|
| **Backward-compatible version policy** | Upgrade selection was rewritten to two explicit rules: only the patch version may change, and among those the newest version free of known vulnerabilities wins. A vendor-recommended version that would move the minor now loses to a plain patch upgrade. |
| **Pre-check build** | Proposed upgrades are applied in an isolated worktree and the project is built before anything is proposed; a failing build lowers the versions, reverts and retries, and if no version set builds, no pull request is opened at all. |
| **Full ecosystem coverage** | The pre-check now plans one check per changed manifest — Maven, Gradle, npm/Angular, pip/Python and Dart — each in its own directory, instead of only exercising the project's primary build tool. |
| **Remediation lookup performance** | Nexus IQ was queried once per component, each query costing three Jenkins steps executed serially. All lookups for a project now run in a single step with eight requests in flight, reducing a twenty-component project from sixty round trips to one. |
| **Resilience to incomplete Nexus IQ data** | Components that Nexus IQ returns without identification data aborted the whole remediation run. JSON null handling was corrected centrally, so partial data no longer prevents a pull request. |

## 4. Platform and toolchain support

| Change | Description |
|--------|-------------|
| **Flutter on SonarQube without a commercial plugin** | Flutter analysis depended on the paid `sonar-flutter` plugin and ran only on Windows agents. Coverage and static findings are now converted into SonarQube's generic import formats, which every edition supports, and the scanner runs on any agent operating system. |

## 5. Reporting and communication

| Change | Description |
|--------|-------------|
| **Plain-language remediation outcomes** | GoldenFix results were reported as raw status codes and exception text. Every outcome now opens with a sentence a non-specialist can act on, naming the missing configuration or the required follow-up, with technical detail kept as a secondary line. |
| **Coverage presentation** | The coverage line in the report was relabelled to state the governing standard explicitly. |

## 6. Architecture and code health

| Change | Description |
|--------|-------------|
| **Build verification behind a port** | Running the pre-check build was moved out of the remediation application service and behind a `BuildVerifier` port with a dedicated adapter, keeping shell execution and build-tool knowledge outside the domain layer in line with the library's ports-and-adapters structure. |
| **Redundancy removed** | Duplicated report parsing, string helpers and path helpers were consolidated into shared components, and report-shape knowledge was moved next to the parser that owns it. |
| **Packaging defect corrected** | An over-broad ignore rule excluded the library's own `build` package from version control, leaving a class that the library imports absent from the published repository; the rule was anchored and the file restored. |

## 7. Test infrastructure

| Change | Description |
|--------|-------------|
| **Harness fidelity** | The sandbox harness resolved every shared-library global from one shared map, which is not how Jenkins behaves and is why the state-integrity defect passed every test. It now reproduces Jenkins' per-binding resolution, and reverting the fix reproduces the reported failure exactly. |
| **Regression coverage** | Fifteen checks were added covering the defects above — empty reports, report validation, version selection, pre-check outcomes, ecosystem planning and the Flutter converters — so each remains a build failure if reintroduced. |
| **Static guards** | The API check now fails any pipeline that does not pass its own API instance to the stage layer, preventing the state-integrity defect from returning by construction. |

## 8. Documentation

| Change | Description |
|--------|-------------|
| **Single-page documentation** | The overview, the onboarding guide with a chapter per pipeline, the worked examples and the Grafana queries were consolidated into one document, replacing five separate files. The source is `documentation.confluence`, written in Confluence wiki markup so it can be published without conversion, and `documentation.html` is generated from it. |
| **Reference documentation** | The documentation, `defaults.yaml` and `config.yaml.template` were updated for every behavioural change, including the new configuration surface for report polling and pre-check commands. A chapter stating the business case for the shared pipeline, with published industry benchmarks, was added to the overview. |

## 9. Configuration from ITSS COE OneView

| Change | Description |
|--------|-------------|
| **Pipeline keys instead of config.yaml** | A Jenkinsfile now names only the pipeline key OneView issued for a service (`pipelineKey`, or `pipelineKeys` for several services, primary first). Every pipeline and step setting, and the global thresholds that lived in `resources/defaults.yaml`, come from the portal; `config.yaml`, `config.yaml.template` and `resources/defaults.yaml` are gone from the library. Invalidating a key in the portal stops its pipeline. A Jenkinsfile that names no key at all reads `devsecops_config.yaml` of its repository instead (section 14), unless `DSO_REQUIRE_PIPELINE_KEY` is set. |
| **Read-only HTTPS read** | `PortalConfigReader` asks the portal for the configuration of each key with one `GET /api/dso/config/<key>` per key, sent by `curl` from a Linux or macOS agent and asked again twice when the portal is briefly unavailable. Jenkins holds no database account, credentials or driver: the only setting is the portal address `DSO_PORTAL_URL`, and no key appears in any script or log. |
| **Fail-closed checks** | A missing, malformed, unknown or invalidated key, a key of another pipeline type or product, a service given twice, an unreachable portal and every portal error stop the build before it starts, each with a message that names what to do and whom to ask. |
| **Same configuration semantics** | The services are merged with the Library defaults of OneView exactly as `config.yaml` was merged with `defaults.yaml`. The run-state file is now `pipeline-config.yaml`; the extended pipeline takes its own key's settings plus only the run-time build tags of its security run. A compatibility test runs the former loader beside the new one and proves both produce the same configuration. |
| **Platform values and secrets** | The AppScan, proxy and Nexus addresses and the iOS build agent come from the portal, with the agent's own environment still winning and today's values as the fallback. Remote test job tokens are bound from Jenkins credentials (`tokenCredentialsId`). |
| **Change evidence** | Each build records which configuration it used (key hint, rendering time, sha256 hint) in the console, the report header and a new `build_evidence` InfluxDB measurement, together with the artifact version, the SonarQube quality gate and the report links; unit test totals are written as `test_execution` with `suite=unit`. |
| **Tests** | Golden runs recorded on the previous release pin every pipeline's steps, log, release gate, metrics and report; new scenarios cover every portal failure, the query script with the real `curl` against a local HTTP portal, the extended handoff and the compatibility comparison. The check suite then held 266 checks, all passing. |

## 10. Nexus IQ GoldenFix pipeline

| Change | Description |
|--------|-------------|
| **A fifth entry point** | `devSecOpsNexusIqGoldenFixPipeline` runs the dependency side of the flow on its own: source checkout, an artifact build and the Nexus IQ scan, after which GoldenFix raises the golden pull request with the safe versions when the policy is violated. It is configured by a pipeline key of the new portal pipeline type `nexusiq`, refuses a key of any other type and a service without a Nexus IQ application or scan patterns, so a green run always means a scan, and its Jenkins job is `DevSecOps/<CODE>/<service>-nexusiq`. The GoldenFix mechanism and the Nexus IQ stage are unchanged; the only new stage method is `buildArtifacts`. |
| **Its own report layout** | The report shows the checkout, the Build artifact and the Nexus IQ stages, one Nexus IQ row per project and the GoldenFix card with the pull request. It has no SonarQube rows and no release policy card, because the pipeline releases nothing, and the closing console line gives the Nexus IQ critical, high and medium counts instead of the SAST and DAST totals. |
| **Pull request in the metrics** | Runs are tagged `variant=nexusiq` and `project=<influx.project>nexusiq`. The `goldenfix` point carries `pr_url` and `pr_title` when a pull request was raised, so the portal and dashboards can link it; a point without a pull request is written exactly as before. The pipeline dashboard shows the Build artifact stage as `Build`. |
| **Tests** | The pipeline runs green, orange and with a failing build under the real sandbox; the orange run raises the pull request through the real wiring, and the three runs are pinned by new golden files, recorded when the pipeline was added and compared exactly. The portal scenarios refuse a mismatched key in either direction and a service the pipeline would not scan, and the demo reports gain a passing and a failing Nexus IQ GoldenFix page. The check suite then held 329 checks, all passing. |
| **Documentation** | A new chapter, *Integration Guide: Nexus IQ GoldenFix Pipeline*, follows the SAST chapter; the later chapters are renumbered, and the entry point tables, the stage, API and metrics references, the demo reports and the test suite description name the new pipeline. |

## 11. Service settings per service (2026-10-29)

Library pull request #6 and portal pull request #4.

| Change | Description |
|--------|-------------|
| **AppScan key per service** | SAST logs in with the key ID and the `asoc.token` secret of each service before its IRX is queued and before its results are read, and DAST signs in with the same credentials, instead of the shared `hcl-app-scan-acount` account. A service without `asoc.keyId` stops the build at the start. |
| **SAST scan name** | `sast.scanName` names the scan of a service in AppScan on Cloud. The IRX, the queue log, the scan ID file, the reports and the DAST scan name keep the service name. |
| **SonarQube badge credentials** | `tools.sonar.badgeCredentialsId` names a Secret text credential that wins over a literal `badgeToken`. A credential that cannot be read is logged with `[SONAR]` and leaves the stage result unchanged. |
| **Nexus delivery switch** | `deploy.<target>.rd.nexusDeliveryEnabled: false` turns off the snapshot delivery of a service; the build and the unit test reports still run. An OpenShift RD or QC deployment of such a service without a pinned build tag is `NOT_REQUIRED` instead of failing, and the `dora` point counts only deployments that passed. The release delivery is unchanged. |
| **Service forms in the portal** | A service can be imported from a `config.yaml` or copied from another service. The AppScan key moved to the services, and the forms gained the SAST scan name, the badge credentials and the Disable Nexus Delivery switch. Every field has a help text; the Library defaults are shown in the fields and saved as empty when they are not changed; the QC rules are marked where they apply; a service scans one Nexus IQ application; and the build agents are asked when the product is created. |
| **Tests** | New scenarios cover the per-service AppScan login, the scan name, the badge credentials (with a fake `withCredentials` that can fail) and the Nexus delivery switch. The DAST sign-in lines of five golden runs and the AppScan baseline were changed by hand for the intended change. The check suite then held 363 checks, all passing. |
| **Documentation** | The guide no longer names the shared AppScan account and documents the new keys. |

## 12. Shared version catalogs and an optional Node.js build

| Change | Description |
|--------|-------------|
| **Shared version catalogs in GoldenFix** | GoldenFix finds the catalogs of a repository by itself: every `*.versions.toml`, the catalogs a `settings.gradle` imports or declares, the files a build applies with `apply from`, `java-platform` modules, and the Maven parents and imported BOMs of the repository. Other shared files are listed in `goldenFix.versionCatalogs`. A version is raised in the catalog first, and a declaration of the same dependency elsewhere is aligned with it, named in the notes and labelled with the catalog in the pull request. A settings file changes only in its catalog block. What GoldenFix cannot raise, such as a range in a catalog, a `strictly` or `require` range that excludes the target in the version order of Gradle, a BOM, a catalog artifact or a constant in `buildSrc`, is named with its reason. |
| **One pull request per repository** | The services of one build that share a repository share one branch and one pull request. A later service adds its commit and a comment on Bitbucket Server or Bitbucket Cloud, never lowers a version, and links the pull request when a shared catalog on the branch already carries its upgrades. A push that collides with a parallel GoldenFix job of the same repository is named as such. |
| **Verification where the change takes effect** | A shared catalog is built in every build that uses it, and a Maven parent or BOM in the multi-module build above it, otherwise in its own folder, with `mvn -f` for a listed pom with another name. The build with the Nexus IQ version instead of a catalog version comes on top of `goldenFix.verify.maxAttempts`. The npm pre-check refreshes and commits the `package-lock.json` next to a changed `package.json`; an npm command of `goldenFix.verify.commands` runs as before, without the refresh. GoldenFix also raises npm `overrides` and yarn `resolutions`, and takes the name of a pub component from `name` or `packageId`. |
| **Optional Node.js build (stage 0)** | A service with `build.node.enabled` runs its npm commands, by default `npm ci` and `npm run build`, after Monitor in the full, security, SAST and Nexus IQ GoldenFix pipelines, and before the release publish of the extended pipeline. Node.js comes from `nodePath`, a Jenkins NodeJS installation or the agent `PATH`; npm reaches the registry or uses an `.npmrc` Secret file. The report numbers the stage 0, Grafana shows it as `Node.js`, the IRX leaves out `node_modules`, and the Nexus IQ scan adds the `package-lock.json` of the Node.js folder. The npm pre-check of GoldenFix runs in the same Node.js environment. Without a service that enables it the stage is skipped, and every golden run stays as it was. |
| **OneView** | The service forms offer the Node.js build of a frontend and the shared version catalogs. Services that share a repository are grouped under one Jenkinsfile and one job. |
| **Documentation** | `documentation.md`, Markdown without raw HTML, is now generated from `documentation.confluence` beside `documentation.html`, for Bitbucket, and the new `docs-md.sh` check keeps it current. The generator no longer leaks placeholders where code sits in bold text, keeps code spans that end in a brace, and keeps links in table cells. The manual gains the Node.js stage, the shared catalogs, the GoldenFix steps and a troubleshooting entry for every new message. |
| **Tests** | Scenarios cover every catalog form, the alignment and the reasons, the verification plan, the shared pull request with its comment, the lock file refresh, the overrides, the rejected push and the pub names, and the cases that must behave as on the main branch: a `resolutions` block of 300 entries on a 1 MB stack, indented TOML headers and quoted keys, a settings classpath, a service whose component comes from a BOM, an overridden npm command and the number of lowering attempts. A new golden run pins two services that share one catalog. Runs without a golden file cover the Node.js build in the full, SAST, Nexus IQ GoldenFix and extended pipelines, and a sandbox scenario covers it on a Windows agent. The check suite then held 451 checks, all passing. |

## 13. Coverage of every report (2026-10-30)

| Change | Description |
|--------|-------------|
| **Every report** | The Unit tests stage reads every JaCoCo XML and LCOV report of a service instead of one JaCoCo report at a fixed path: the reports of Gradle, Maven and Flutter, the Android and Kover reports in JaCoCo format, and the LCOV report of a frontend. It searches the folder of the unit test command, otherwise of the build command, otherwise the source folder, and the folder of the Node.js build, with every folder below them such as `build`, `target`, `release` and the module folders, and the whole workspace when those hold no report. Tool folders and the folders of the other services are left out, and services tested in one folder each take the reports of their own build tool. A copy of a report, an aggregate whose parts are found with it and the merged LCOV files of the Flutter tests are shown but not counted, while the classes that only an aggregate holds still count. `coverage.reportPath` names the reports that count, as a list, as lines or separated by commas, with `*`, `?` and `**`, now also for Flutter. The search is one `python3` step per service, read as UTF-8, that stops itself after 15 minutes; Windows agents, agents without `python3` and a failed or stopped search read the reports as before. |
| **The mean as the summary** | The line coverage of a service is the mean of its counted reports, and the minimum of the Library defaults, the colour of the stage and the release gate apply to that mean. The summary of the run, the `[COV]` line and the *All services* bar, is the mean of every counted report of the run, each report once, also when another service counts a byte copy of it. A service with one report gets the value it got before. |
| **Report and metrics** | The *Code Coverage* card shows an *All services* bar with the number of services that meet the minimum, a bar per service and one row per report with its service, path, tool, coverage and lines, and the reason when the report is not counted. A new `coverage_report` InfluxDB measurement holds one point per report; `test_coverage` and `code_coverage` are kept, with the mean as their `line_pct`. |
| **OneView** | The *Coverage reports* field takes one report or pattern per line and is usually left empty; an imported list is joined with line ends, and a list longer than the 500 characters the portal keeps is left out with a note. The help texts and the guide say that a service is measured by the average of its reports and that the frontend tests belong in the unit test command of the Gradle or Maven build. |
| **Tests** | A new script runs the scan on report trees: copies, aggregates and their rest, release folders, shared folders, patterns, Android and Kover reports, Flutter packages against `awk`, LCOV variants, non-ASCII names under an ASCII locale, the class listing against the earlier reader and 400 module reports. New coverage scenarios run `checkCoverage()`, the card, the metrics and the release gate with a fake scan, the fallbacks and one real `sh` run of the scan step. The seven golden runs of the full and security pipelines were changed by hand for the scan step, the new log lines, the metrics and the card, with every coverage value as recorded before. The check suite then held 494 checks, all passing. Later checks pin the time limit, the SHA-1 of each report, a byte copy of the report of another service counted once in the run, the services named in a row next to a service with `coverage.reportPath`, the UTF-8 output, equal copies with other bytes, the highest hit count of a line, the source paths of LCOV reports and the skip of the report of another build tool before it is read. |

## 14. Settings in the repository without a pipeline key (2026-10-30)

| Change | Description |
|--------|-------------|
| **devsecops_config.yaml, then config.yaml** | A Jenkinsfile that names neither `pipelineKey` nor `pipelineKeys` reads its services from `devsecops_config.yaml` at the root of the repository, after the checkout in the Monitor stage, or from `config.yaml`, the name the file had before the portal, when there is none. When both are there the first is read and the console says so; when neither is there the stage fails with a message that names both and the way to give a key. Only the `projects:` part is read: other parts are named in the console and ignored. A Jenkinsfile with a key never reads either file. |
| **Same configuration as before the portal** | The library defaults come from the library resource `resources/com/bbh/devsecops/defaults.yaml`, which the DevSecOps team keeps equal to the Library defaults of the portal, and the services are merged with them exactly as `config.yaml` was merged with `defaults.yaml`. `agentNames` is required, `projectNames`, `PROJECT_NAMES` and `securityPipeline` work as before the portal, the extended pipeline reads the file of its own checkout and takes only the run-time tags of its security build, and a custom Jenkinsfile that calls `devSecOpsApi.initialize()` without `configure()` reads the file too. |
| **A switch and a trace** | `DSO_REQUIRE_PIPELINE_KEY=true` makes a Jenkinsfile without a key stop before `pipeline {}`, as before. Every message that says where a setting lives names the file that was read instead of the portal (`state.settingsPlace()`, also `devSecOpsApi.settingsPlace()`), the report header says `No pipeline key: settings from <file> in the repository`, and `build_evidence` carries `config_file`. A run with a key writes exactly what it wrote before. |
| **OneView** | The portal names, downloads and imports `devsecops_config.yaml` and offers the Jenkinsfile without a key. |
| **Tests** | The compatibility scenarios run the b815d55 loader beside every entry point without a key, for both file names, and prove the same configuration; they also cover the order of the two files, the bundled resource, a missing file, the ignored parts, a key that wins over the files and a missing resource. New portal scenarios cover the mode choice, the switch, an empty key, `configure()` twice, `initialize()` without `configure()`, the extended handoff, the file errors and the messages. Six golden runs are repeated without a key against their unchanged golden files, a keyed run plants two broken files that it never reads, and one run without either file fails in Monitor. No golden file changed. The check suite then held 621 checks, all passing. |
| **Documentation** | Chapter 4 gains *Without a pipeline key: devsecops_config.yaml in the repository*; the stage, API, metrics, error and troubleshooting references, the cutover steps and the test suite description name the files, the switch and `config_file`. |

## 15. Nexus IQ and SonarQube while AppScan scans (2026-10-30)

| Change | Description |
|--------|-------------|
| **One Static analysis stage** | The full and security pipelines declare the Jenkins stage *Static analysis* next to Nexus IQ, SAST and SonarQube, and a `when` guard runs either it or the three. It queues the SAST scan of every service first, removes the SAST staging copy, runs Nexus IQ with GoldenFix and SonarQube, and reads the SAST results last, so the AppScan cloud scan runs while Nexus IQ and SonarQube run: the three scans take the SAST preparation plus the longer of the AppScan scan and Nexus IQ with SonarQube instead of the sum of all four. Nothing runs at the same time inside the build, and each scanner runs its unchanged steps. |
| **A switch that is off until it is turned on** | `DSO_STATIC_ANALYSIS_PARALLEL`, set in the global properties of Jenkins or the node properties of an agent, decides when it is set; otherwise every service of the run needs `staticAnalysis.parallel: true`, which the portal renders from its Library defaults. Without the key the run is exactly the run of before, with *Static analysis* shown as skipped; a Jenkinsfile without a key keeps that order unless the bundled defaults set the key. A service whose SAST compile differs from its build command keeps the run one after another on Linux and macOS and the console says why. |
| **Same results** | `PipelineState.settle` puts the stage results, errors and times and the per-service counts back into the order of a run one scan after another, so the report, the InfluxDB lines and `release-gate.json` are those of that run. A SAST failure before the scans are queued stops the stage before Nexus IQ, which shows SKIP; after a SAST results failure Nexus IQ and SonarQube keep their results. The AppScan client stays in `.appscan-tools` of the workspace in both orders, so the `appscanPath` of a Windows service still finds it and every build unpacks a fresh one. |
| **Tests** | Four twins of the green and orange full and security runs give the release gate, the metrics and the report of their unchanged golden files and the same steps and log in the new order; `full-pipeline-orange-parallel-scans.txt` pins that order. Focused runs cover the compile fallback, the environment override, a service that opts out, a SAST failure before and after the queue, GoldenFix and the AppScan settings per service. `StaticAnalysisScenarios.groovy` covers the switch, the compile rule, `settle` and the removal on Linux and Windows. Each twin checks that the AppScan client stays in the workspace. No existing golden file changed. The check suite now holds 742 checks, all passing. |
| **Documentation** | Chapters 1, 3, 8, 9 and 10 name the stage; chapter 15 describes the key, the environment variable and the compile rule, chapter 16 the stage, its failures and the workspace; the thresholds, API, metrics, troubleshooting and test suite chapters follow. |

## 16. DSOEnhancedWithoutPortal: DevSecOps version 0 (2026-10-30)

| Change | Description |
|--------|-------------|
| **A release without the portal** | The branch `DSOEnhancedWithoutPortal`, created from `main` at b85c226, is the release of the library for a Jenkins without ITSS COE OneView: version 0 of DevSecOps, configured by the Jenkinsfile and `devsecops_config.yaml` only. It is never merged into `main`; the features of `main` are merged into it, so its difference from `main` is kept to what the portal touches. |
| **Removed against main** | `PortalConfigReader` and the read before `pipeline {}`; the pipeline keys `pipelineKey` and `pipelineKeys`, their hints and the key, type and product checks; `DSO_PORTAL_URL`, `DSO_PORTAL_AGENT` and `DSO_REQUIRE_PIPELINE_KEY`; the portal documents of `PipelineState`, the portal line of the report header and `config_rendered_at` and `config_sha256` of `build_evidence`; the `[PORTAL]` lines and every message that sends a user to the portal. Since section 29 `main` names them `OneViewConfigReader`, `ONEVIEW_URL`, `ONEVIEW_AGENT` and `[ONEVIEW]`, and the two former variable names still work there. A Jenkinsfile that still names `pipelineKey` or `pipelineKeys`, also empty, stops before `pipeline {}` with a message that shows the Jenkinsfile to write. |
| **What stayed** | The run without a key of `main` is the only mode: `projectNames`, `agentNames` (required) and `securityPipeline` in the Jenkinsfile; `devsecops_config.yaml`, else `config.yaml`, of which only `projects:` is read; the library defaults from `resources/com/bbh/devsecops/defaults.yaml`; `pipeline-config.yaml` and the extended handoff of the run-time tags; `config_file` in `build_evidence`. The platform values come from an optional `platform:` section of the bundled defaults, which the production file leaves out, and otherwise from the built-in BBH values; an agent or Jenkins environment variable still wins. Every feature of `main` is kept: shared version catalogs and the GoldenFix pull request, the Node.js stage 0, the coverage of every JaCoCo, LCOV and Flutter report and their mean, the Static analysis stage with `staticAnalysis.parallel` and `DSO_STATIC_ANALYSIS_PARALLEL`, the AppScan key of each service, `sast.scanName`, the SonarQube badge credentials, `nexusDeliveryEnabled`, remote test job tokens and the InfluxDB metrics. |
| **Examples and templates** | `examples/CertScanner` holds a Jenkinsfile with `projectNames` and `agentNames` and its `devsecops_config.yaml`; `Jenkinsfile.template` and `devsecops_config.yaml.template` at the root of the library are the starting point of a project. |
| **Tests** | The portal query script, the fake portal of the harness, the portal fixtures and the keyed scenarios are gone; a behaviour whose only test was keyed has a test without a key. `PortalScenarios.groovy` became `ConfigScenarios.groovy`, which adds the stop for a pipeline key, the missing `agentNames`, `DSO_REQUIRE_PIPELINE_KEY` that changes nothing and the `platform:` section. Every run of `PipelineScenarios.groovy` reads a repository file. The eleven b815d55 golden runs are unchanged byte for byte. The four Nexus IQ GoldenFix golden runs and `full-pipeline-orange-parallel-scans.txt`, recorded with keys on `main`, were recorded again without them; before the commit a one-off comparison proved that each new file equals the old one with the steps and lines of the key read removed and the lines that name the settings file added. `CompatibilityScenarios.groovy` keeps the comparison with the b815d55 loader over both file names and the check of the production defaults. The check suite now holds 642 checks (14 static checks, 27 coverage scan scenarios, 167 sandbox scenarios, 16 coverage scenarios, 5 static analysis scenarios, 360 pipeline scenarios, 40 configuration scenarios and 13 compatibility scenarios), all passing. |
| **Documentation** | The documentation describes version 0 throughout, with a note at the top that names this branch and `main` as the release with the portal. Chapter 15 is *Configuration Reference: devsecops_config.yaml*, with the service keys and the bundled defaults as YAML and the file each key lives in; chapter 8 Step 2 writes `devsecops_config.yaml` and the Jenkinsfile; chapters 9 to 14 show the settings in the file and Jenkinsfiles with `projectNames` and `agentNames`; the portal sections of chapters 4 and 6 are gone, and the troubleshooting chapter names the message for a Jenkinsfile of `main`. Of the known limitations below, those that name the portal or a key apply to `main`; on this branch one GoldenFix job for a repository names its services in `projectNames`. |

## 17. DSOEnhancedAppScanApiOnly: REST API SAST and Noise Filtering (2026-11-03)

| Change | Description |
|--------|-------------|
| **SAST via AppScan REST API** | The branch `DSOEnhancedAppScanApiOnly`, forked from `DSOEnhancedWithoutPortal`, transitions SAST from local CLI tool binaries (`appscan.sh` / `appscan.bat`, `queue_analysis`, `status`, `get_result`) to direct HCL AppScan on Cloud (ASoC) REST API v4 calls (`POST /api/v4/FileUpload`, `POST /api/v4/Scans/Sast`, `GET /api/v4/Scans/Sast/{id}` and `POST /api/v4/Reports/Security/Scan/{id}`). This eliminates dependencies on agent-installed CLI wrappers while aligning SAST execution directly with the DAST workflow. |
| **Authentication and TLS alignment** | SAST authenticates via `POST /api/v4/Account/ApiKeyLogin` with automatic bearer token caching and 90-minute refresh. It inherits all networking options configured for DAST, including the HTTP/HTTPS proxy tunnel and `insecureTls: true` (`-k` curl parameter) for corporate TLS inspection. |
| **Noise vulnerability exclusion** | Vulnerabilities marked with status `Noise` are strictly excluded from pipeline policy enforcement and severity counters (`critical`, `high`, `medium`, `low`). Generated report payloads explicitly request `IncludeNoise: false`, and `AppScanReportParser` enforces the exclusion during HTML report ingestion. |
| **InfluxDB and Grafana telemetry** | All pipeline stages publish detailed telemetry points (`stage_event`, `stage_metric`, `pipeline_run`, `dora`, `security_findings`, `policy_status`, `code_coverage`, `coverage_report`, `test_execution`, `build_evidence`) containing execution durations, status codes, application identifiers, vulnerability counts, and test success/failure metrics, enabling long-term trend analysis in Grafana. |
| **Tests and verification** | All baseline commands, scenario verifications, and regression tests were updated to validate REST API SAST workflows under the Jenkins sandbox harness. The full test suite passes at 100% (742+ checks). |

## 18. Pipeline Report Delivery to ITSS COE OneView (2026-11-03)

| Change | Description |
|--------|-------------|
| **Automated report transmission** | `PortalReportService` transmits the build status, execution duration, git commit, branch, outcome counters (passed, warned, failed, blocked, skipped) and the full content of `report/pipeline-report.html` to `${DSO_PORTAL_URL}/api/dso/reports` at the conclusion of each pipeline run. |
| **Fail-safe standalone operation** | When `DSO_PORTAL_URL` is omitted or unconfigured, report dispatch is bypassed cleanly without warnings or failures, preserving exact baseline logs for standalone CI/CD environments. |
| **Interactive portal presentation** | In OneView, the execution report renders inside an interactive card embedding a sandboxed `<iframe>` that preserves all visual badges, status indicators, SVG icons, and clickable outbound links to AppScan, Nexus IQ, SonarQube, artifacts, and Jenkins build consoles. |

## 19. Bitbucket PR Decoration and Shift-Left Feedback (2026-11-04)

| Change | Description |
|--------|-------------|
| **Consolidated Static Security PR** | Static analysis (Nexus IQ GoldenFix, AppScan SAST, SonarQube) consolidates all findings and remediation changes into a single Bitbucket Pull Request. GoldenFix supplies safe manifest upgrades on branch `GoldenFix-YYYYMMDDHHMM`. AppScan SAST findings (skipping `Noise`) and SonarQube quality and security findings are added as inline line comments on the exact source file and line. |
| **Dedicated DAST Pull Request** | Dynamic application security testing (DAST) in enhanced pipelines creates a separate, dedicated Pull Request (`security-dast-<project>`) when vulnerabilities violate policy or PR creation is configured, isolating operational and infrastructure defects from source code fixes. |
| **Bitbucket Server and Cloud support** | Full compatibility with Bitbucket Server (anchored diff comments) and Bitbucket Cloud (inline comments). |

## 20. SonarQube Default Properties, Heuristic Module Discovery, and Branch Pinning (2026-11-04)

| Change | Description |
|--------|-------------|
| **Default Configuration Synthesis** | When `sonar-project.properties` is omitted, `SonarService` synthesizes a comprehensive default configuration with standard BBH settings (`sonar.java.binaries=target/classes`, `sonar.java.coveragePlugin=jacoco`, `sonar.language=java`, `sonar.jacoco.reportPaths=target/jacoco.exec`, `sonar.junit.reportPaths=target/surefire-reports`, `sonar.sourceEncoding=UTF-8`, `sonar.dynamicAnalysis=reuseReports`). |
| **Heuristic Source and Module Detection** | Automatically detects project keys (`com.bbh:<projectKey>`), multi-module Maven submodules (`pom.xml`), Gradle submodules (`settings.gradle` / `settings.gradle.kts`), and multi-language source trees (Kotlin, Python, Dart/Flutter, Liquibase SQL) without manual pipeline configuration flags. |
| **Branch Pinning** | Guarantees that SonarQube scans the active branch evaluated by the DevSecOps pipeline (`sonar.branch.name=${branch}`) rather than defaulting to `master` or `main`. If `sonar-project.properties` already exists in the repository, `sonar.branch.name` is appended if missing. |

## 21. Repo Auto-Discovery / Smart Auto-Resolve and SAST Credential Isolation (2026-11-04)

| Change | Description |
|--------|-------------|
| **Pipeline-Level Auto-Resolve** | `RepoStackAutoResolver` auto-resolves unspecified pipeline settings directly during pipeline execution when `autoresolve parameters: true` (default). Inspects workspace files to detect build tools (Maven, Gradle, Liquibase, Flutter, Python/pip), compiler versions, Node.js Stage 0 (`engines.node`, Cypress/Jest runners), OpenShift targets (`Dockerfile`, manifests), and Sonar parameters. Preserves full backward compatibility with explicitly provided YAML/OneView configurations. |
| **SAST & DAST Credential Isolation** | `AppScanService` isolates SAST credentials (`sast.keyId`/`asoc.keyId`, `sast.token`/`asoc.token`) from DAST credentials (`dast.keyId`, `dast.token`), ensuring SAST REST authentication never attempts or reports DAST credential authentication. |

### Auto-Resolved Parameters Reference

| Setting / Field | Target Key / Form Field | Workspace Indicator / Manifest | Resolved Default Value |
|---|---|---|---|
| Build Tool | `buildTool` | `pom.xml` present | `maven` |
| Build Tool | `buildTool` | `build.gradle` or `build.gradle.kts` present | `gradle` |
| Build Tool | `buildTool` | `changelog.xml`, `changelog.yaml`, `liquibase.properties` | `liquibase` |
| Build Tool | `buildTool` | `pubspec.yaml` present | `flutter` |
| Build Tool | `buildTool` | `requirements.txt`, `pyproject.toml`, `setup.py`, `Pipfile` | `pip` |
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

### Configuration Instructions by Deployment Mode

#### 1. Version with OneView (`main` branch)
* **OneView Wizard (One-Click Inspect)**: Click **Scan & Auto-fill** in ITSS COE OneView after entering the Bitbucket repository URL and branch. The REST API inspects the repository and pre-populates all form fields.
* **Pipeline Auto-Resolve (`autoResolveParameters: true`)**: If any fields are left blank, `RepoStackAutoResolver` auto-resolves them during Jenkins execution. Explicit fields always override auto-resolution.
* **Jenkinsfile**:
  ```groovy
  @Library('DSOEnhanced@main') _
  devSecOpsPipeline(pipelineKey: '<key from OneView>')
  ```

#### 2. Standalone Version without Portal (`DSOEnhancedWithoutPortal` & `DSOEnhancedAppScanApiOnly` branches)
* **Default Mode**: `autoresolve parameters: true` is enabled by default in `devsecops_config.yaml`.
* **Minimal Configuration**:
  ```yaml
  projects:
    my-service:
      appId: "APP-12345"
      asoc:
        keyId: "11111111-2222-3333-4444-555555555555"
        token: "APPSCAN_CREDENTIALS_ID"
  ```
* **Disabling Auto-Resolve**: Set `autoresolve parameters: false` under the service to enforce strict manual configuration.
* **REST API SAST (`DSOEnhancedAppScanApiOnly`)**: Authenticates via AppScan REST API v4, isolates SAST credentials (`sast.keyId`, `sast.token`), and ignores findings marked as `Noise`.

## 22. Stages at the same time and the time they recover (2026-11-19)

| Change | Description |
|--------|-------------|
| **Static analysis as four branches** | The full and security pipelines run the unit tests, Nexus IQ, SAST and SonarQube as parallel branches of *Static analysis*. Each branch has its own state (service, stage, services of its own) and shares the result maps, so the console, the report, the metrics and the release gate are those of a run one after another. SAST compiles and queues in a copy of the workspace, so a SAST compile with other Gradle tasks or Maven goals no longer forces the order one after another; SonarQube waits for the unit tests of the services of its source folder. A copy that fails falls back to the earlier order with a `[WARN]` line. |
| **Dynamic analysis as four branches** | The full and extended pipelines run the regression, smoke and performance tests and DAST as parallel branches of *Dynamic analysis*. |
| **On by default** | `staticAnalysis.parallel` and the new `dynamicAnalysis.parallel` are `true` by default; `false` in any service, or `DSO_STATIC_ANALYSIS_PARALLEL`/`DSO_DYNAMIC_ANALYSIS_PARALLEL` set to `false`, runs the stages one after another as before. A value that is neither `true` nor `false` is named in a `[WARN]` line and the default is used; a value equal to the default is named in an `[INFO]` line so it can be removed. Windows agents kept the static stages one after another until section 33. |
| **Time in the report** | The console shows each group one after another and in parallel and the time saved. The table *Manual Actions vs DevSecOps* at the bottom of every report lists every step of the run with the time by hand (`report.manualEffort` of the library defaults: 10 minutes of a manual trigger for the build, Nexus IQ, SAST, SonarQube and each test, 6 hours of the CyberTrack ticket for a DAST) next to the time the pipeline took, the time gained in percent and the summary of the run. |
| **Tests** | The base runs switch both groups off, so every golden file stays as it was; six twins of the green and orange security, full and extended runs give the release gate, the metrics and the report of their golden file, and `full-pipeline-orange-parallel-stages.txt` pins the orange full twin. Focused runs cover the failed copy, the compile fallback, the switches, wrong values, failures inside a branch and GoldenFix. Every run checks the Manual actions table against the stage results of its log. |

## 23. A value for every setting and plugins from the BBH Nexus (2026-11-19)

| Change | Description |
|--------|-------------|
| **The set value wins** | A key that a service, the Jenkinsfile or the job sets is used as before, so the files of earlier releases load unchanged. |
| **A wrong value falls back** | A value whose kind differs from the library default (text for a number, a word for a switch, a map for a list) is left out with an `[INIT] [WARN]` line and the default is used; an invalid `buildTool`, `deployTarget` or .NET mode falls back to the auto-detected value as before. A name of `projectNames` that the file does not have is left out, and with no name left the run builds every service of the file. Only a default that does not work either fails the stage that uses it. |
| **Keys that can go** | A key whose value is the library default or the value the auto-resolve finds is named in an `[INIT] [INFO]` line that says it can be removed, and so is a `projectNames` that lists every service in the order of the file. |
| **Plugins from the BBH Nexus** | A Gradle or Maven step that fails because a plugin is missing (the check runs `./gradlew help` or `maven-dependency-plugin:resolve-plugins`) runs once more with `pluginRepositories` of the bundled defaults: an init script for Gradle, a settings copy with an active profile for Maven. The later steps of the same folder use the repository at once; `pluginRepositories.enabled: false` switches it off. Each repository falls back on its own to the bundled defaults when a service leaves it empty or sets an address that is not a plain http or https address. |
| **Tests** | `ConfigScenarios.groovy` covers the fallbacks and the removable keys, `CompatibilityScenarios.groovy` keeps the configuration of release b815d55 (the new lines are rule L4), and `PluginRepositoryScenarios.groovy` the retry for Gradle and Maven, the check, the init script, the settings copy and the callers. |

---

## 24. SQL and PL/SQL with Liquibase (2026-11-19)

| Change | Description |
|--------|-------------|
| **A database block for a Liquibase service** | A `buildTool: liquibase` service with `database.changelogFile` gets the `database:` block; without it the service runs the Liquibase commands of `build.liquibase`, `tests.unitTests.liquibase`, `asoc.liquibase` and `tools.sonar.liquibase` exactly as before. With it, those commands still run and their settings win where they overlap with the block. A repository of PL/SQL only is one service; a repository with a Java module, a Liquibase module and Node.js is several services, the database service first. No stage was added or renamed. |
| **Build without a database** | The Build artifact stage validates the changelog offline, writes the review SQL, packages the changelog folder with a deployment manifest into a zip, validates the zip offline, and checks the sources in one pass: SQL*Plus commands, misplaced `/`, split or stripped PL/SQL, code files no changeset deploys, and, as errors, passwords and agent code in changesets. |
| **Deploy what was delivered** | RD and QC are deployed from the zip delivered to Nexus; the extended pipeline fetches that zip by its coordinates. Each deployment runs status, a baseline of invalid objects, update, a compile check that fails only on new invalid objects, status again and a tag, with the database credentials from Jenkins. The library never rolls back and deploys only to databases that `defaults.database.allowedTargets` allows. |
| **Secrets** | The database password reaches Liquibase only through a step file of mode 0600 and utPLSQL only through an argument file, never through the environment or a command line, and every output line is masked. |
| **Tests and coverage when configured** | With a test database the Unit tests stage deploys the changes with the `test` context and runs utPLSQL; coverage comes from its Cobertura report, and a report without lines does not count as covered. Without a test database, tests and coverage are not required and never block the release. |
| **Other scans** | Nexus IQ is not required; SAST scans the sources without a compile; SonarQube runs when the server has a PL/SQL analyzer, in the folder of `tools.sonar.liquibase.dir` when it is set, which must then hold the package folder and the utPLSQL test folder and from which the block gives its folders and reports. The SAST queue generates every IRX from the folders of its own service. |
| **Report and metrics** | A Database changes card and the InfluxDB measurement `database_deployment`; coverage rows of a service without utPLSQL say not required. |
| **Next to the auto-resolve** | The auto-resolve of section 21 gives a Liquibase service without a block `updateSQL` and `validate` with the changelog it finds, and leaves a service with a block as configured apart from `tools.sonar.projectKey`: it adds no Liquibase command, no Node.js stage 0 and no `deployTarget` to it and never sets `buildTool: liquibase` for a service with `database.changelogFile`. It now resolves each service into its own copy of the settings, so the project key, the Liquibase commands, the Cypress switch and the Flutter platform it fills for one service no longer reach the library defaults and every later service. Its project key `com.bbh:<service>` makes the block ask SonarQube for a PL/SQL analyzer, and the scanner of a block gets the branch of the build like every other scan. The SonarQube defaults of section 20 are written only for a service without a block; the scanner of a block reads no `sonar-project.properties` (`-Dproject.settings` with an empty file of its work folder), so the module settings written for a Gradle or Maven service of the same workspace cannot turn the PL/SQL scan into a multi-module analysis of the Java code. |
| **Tests** | `DatabaseScenarios.groovy` runs the three repository layouts in the five pipelines under the sandbox with fake Liquibase and utPLSQL output taken from real CLI runs, pins them with ten new golden files, checks that no credential reaches a command line, the environment of a tool, the log, a file or a metric, and checks that a Liquibase service without the block behaves as before. It also checks chapter 14 against the repository: every file it shows against its fixture, every console against its golden, the file trees of the three layouts, the application services against the reference implementation, every setting and every troubleshooting message against the library, and the `devsecops_config.yaml` of the three layouts against the settings check. `DatabaseUnitScenarios.groovy` checks the classes of the block one by one. An optional check runs the real Liquibase and utPLSQL CLIs when they are in the tools cache. The goldens of this branch differ from those of `main` only where `main` reads its settings from OneView and sends it the report. |
| **Documentation** | A new chapter 14, *Integration Guide: SQL and PL/SQL with Liquibase*, follows the GoldenFix chapter; the later chapters are renumbered. It describes both ways to configure a Liquibase service, stage by stage, with three complete repository layouts whose files are fixtures of the tests (PL/SQL packages only; a Gradle build with a Java module, a Liquibase module and a Node.js frontend; a Maven API with a database folder), every setting with its full key, the steps in `devsecops_config.yaml` and the library defaults, the changelog rules and static checks, the licences of Liquibase 4.33.0 and 5.0, the credentials, the deployments and the compile check, the report, the metrics and the messages. The Liquibase text of chapter 19 is folded into it. The Liquibase text of chapter 16, the stage order of the other chapters, `CHANGELOG.md` and the user guides follow the code. |

---

## 25. SQL and PL/SQL files without a changelog (2026-11-19)

| Change | Description |
|--------|-------------|
| **`buildTool: sql`** | A service of only SQL and PL/SQL files, also written `plsql`, `pl/sql` or `pl-sql`, is a database block without `database.changelogFile`. At the start of a full or security run the library reads the files of the search root and writes the changelog `dso-changelog.xml`; the validation, the static checks, the review SQL, the zip, utPLSQL and the RD and QC deployments then run as for a Liquibase service with a database block. |
| **How the files are deployed** | A file whose first line is `--liquibase formatted sql` is included as it is. `CREATE OR REPLACE` of a type, synonym, package, view, function, procedure, type body, package body or trigger is one changeset with `runOnChange`. Every other file is one changeset that runs once. The order is: type specifications, the run-once files in the natural order of their paths, then the code by kind. PL/SQL units and anonymous blocks are sent unsplit with their comments, and files under the utPLSQL test folder get the `test` context. |
| **Detection** | A service without `buildTool` whose folder holds only SQL and PL/SQL files, no build file and no Liquibase changelog, is detected as `sql`, after every other build tool. The auto-resolve also sets `database.searchPath` to the one top folder of the files and `buildToolAutoSetup` when the service has no `javaPath`. A service with `database.changelogFile` is never detected as `sql`, and the detection of the other build tools is unchanged. |
| **Backward compatible** | `buildTool: sql` on a service with `database.changelogFile`, `build.liquibase`, `tests.unitTests.liquibase` or a Liquibase changelog in its search root runs as `buildTool: liquibase`, with an `[INIT] [WARN]` line that names the keys to set. A `buildTool` or `database.searchPath` that equals the detected value is named in an `[INIT] [INFO]` line as a key that can be removed. A `dso-changelog.xml` of the repository without the mark of the library stops the build instead of being overwritten. |
| **Tests** | Layout (d) of `test/fixtures/database` is a repository of SQL and PL/SQL files without a changelog. `DatabaseScenarios.groovy` runs it in the full (golden `database-full-sql-only-green.txt`), security and SAST pipelines and checks the generated changelog, the explicit `plsql`, the fall back to `liquibase`, a foreign and a stale `dso-changelog.xml`, an empty file, files at the repository root and a search root without files. `DatabaseUnitScenarios.groovy` checks the kinds, the natural order, the real `awk` facts and that the static checks find nothing in the generated changelog. With the tools in the cache, the real Liquibase 4.33.0 and 5.0.4 validate the generated changelog and write its update SQL. |
| **Documentation** | Chapter 14 has the third way to configure a database service, layout (d) with its generated changelog and console, the section *The changelog of buildTool sql*, the new settings defaults and the new messages; chapters 16 and 19 name `sql`. |

---

## 26. Review of the three sources (2026-11-20)

The library branches `DSOEnhancedWithoutPortal` and `main` and ITSS COE OneView were read against each other after sections 22 to 25. The open work it found is in `TODO.md`; the overview for senior management is `docs/MANAGEMENT_OVERVIEW.md`.

| Area | Result |
|------|--------|
| **Corrections of the BBH pull requests 70 to 76** | Every behaviour of the uploaded patch is in both branches: the `nexusDeliveryEnabled` switch, the build tag in `build.tag` that is archived and copied, the check of the deployment repositories, the stage *Download artifacts from Nexus Repo*, the deployment to the lower test region with UrbanCode Deploy and its component version from the build tag, and the QC publication. Lines that differ from the patch are the reworked Nexus delivery, the AppScan key of the library defaults and the Gradle script moved to the library resources. |
| **Deployment** | `src/com/bbh/deploy` (OpenShift and UrbanCode Deploy) is equal file by file in both branches. |
| **SAST and DAST** | AppScan differs between the branches only in where the settings come from; both sign in with the key of the functional user of the library defaults. |
| **Supported technologies** | Gradle, Maven (Java, Kotlin, Groovy), .NET and C# (SDK and classic MSBuild), npm (Angular, Node.js), pip (Python), Liquibase, SQL and PL/SQL files, Flutter, Android and iOS are build tools of both branches and, since section 27, of the portal. MSBuild as a choice of its own in the portal is item 2.5 of `TODO.md`. |
| **Detection** | Both branches detect in one order (chapters 14 and 16 of the documentation). The new detection matrix of `StaticAnalysisScenarios.groovy` plants the marker files of every technology, with the files of a later one next to them, and checks the build tool: 24 repositories from Flutter to SQL and PL/SQL files, and one without a marker. |
| **Stages at the same time** | `staticAnalysis.parallel` and `dynamicAnalysis.parallel` are `true` by default in both branches and in the Library defaults of the portal; the parallel twins of the pipeline scenarios pass in both. |
| **Backward compatibility** | The compatibility scenarios and every golden file recorded before section 22 pass unchanged in both branches. |
| **Differences that are not the portal** | Closed in section 27: the pull request decoration, the SonarQube runner and the sign-in to a shared catalog repository are the same files in both branches. |
| **Documentation** | The stale known limitation about Nexus IQ and SonarQube one after another was replaced. The user guides of the library and of the portal had drifted; section 27 merged them. |

---

## 27. One behaviour in the three sources (2026-11-20)

The open points of the review of section 26 that made the three sources differ are closed. Changed first in `DSOEnhancedWithoutPortal`, then in `main` and the portal.

| Item of `TODO.md` | Result |
|---|---|
| **2.1 Pull request decoration** | The same in both branches: every service of the run, the open pull request of the analysed branch, `pullRequestDecoration.maxComments` (25), `sastMinSeverity` (`MEDIUM`), `sonarMinSeverity` (`MAJOR`), no comment twice. A wrong limit falls back to its default with a warning; a limit equal to the default is logged as removable. |
| **2.2 SonarQube runner** | The same in both branches: the plugin of the build when the service has analysis commands of its own (Gradle, Android, Maven), otherwise the `sonar-scanner` CLI; one retry without the branch name when the server refuses it; `tools.sonar.branchAnalysis`. Backward compatible: `tools.sonar.<tool>.flags` of an npm, pip or iOS service and `tools.sonar.gradle.tasks` of an Android service keep working with the new runner. |
| **2.3 Shared version catalog repository** | The same in both branches: SSH key, bearer token or username and password, with the credentials of `scm.bitbucket` as the fallback. |
| **1.3 and 2.5 OneView build tools** | The portal has npm, pip, Android and iOS in the form, the import, the rendering and the database. For npm the Node.js build is the build; pip and iOS take one command line; Android writes the Gradle blocks. |
| **2.4 Detection in the portal** | The repository scan of the portal uses the order and the markers of `RepoStackAutoResolver`. |
| **2.6 User guides** | One merged version of `docs/USER_GUIDE_PORTAL` and `docs/USER_GUIDE_WITHOUT_PORTAL` in the three sources, rendered by `tools/render-user-guides.sh` and kept by `test/checks/user-guides.sh`. |

Verified with `test/run-all.sh` of both branches and the backend and front-end tests of the portal. Not run against the real BBH systems; the pilot stays item 1.1 of `TODO.md`.

## 28. Recommended fixes in pull requests and the time table of the report (2026-11-20)

Changed first in `DSOEnhancedWithoutPortal`, then in `main`; the user guides are the same files in the portal.

| Topic | Result |
|---|---|
| **AppScan findings from the API** | The open issues of the SAST scan are read from `GET /api/v4/Issues/Scan/<scan id>` and the fix AppScan recommends from `GET /api/v4/Issues/<issue id>/Details`, once per issue type. The PDF and the HTML report are not parsed for the comments; the HTML report is only the fallback when the API gives no list. |
| **Where a comment goes** | A file the pull request changes: a comment under the line. A file it does not change: one comment of the pull request per file, with the file and the lines. The changed files come from Bitbucket Server or Cloud. |
| **Nexus IQ** | AppScan knows only its own findings, so the fix of a Nexus IQ finding is the version Nexus IQ recommends (GoldenFix): commented on the manifest line in the pull request of the developer, and the untouched dependencies are listed. |
| **Report** | The table *Manual Actions vs DevSecOps* at the bottom of every report has one line per step in the order of the pipeline: the own time of the step, the time by hand (the run plus the manual trigger or the ticket of the step), the time with DevSecOps (of the steps of a parallel group only the longest), the time gained in percent and a summary in seconds, minutes and percent. With more than one service every step lists all configured services with their times. It replaces the table of the time one after another and in parallel. The demo reports show it and record the build before the static analysis. |

Verified with `test/run-all.sh` of both branches. Not verified against the real AppScan on Cloud tenant and the real Bitbucket of BBH: the names of the fields of an issue and the layout of the `Details` answer are read tolerantly and have to be confirmed in the pilot (item 1.1 of `TODO.md`).

## 29. The portal is ITSS COE OneView (2026-11-22)

The portal has a new name: ITSS COE OneView (OneView), the portal of the ITSS Center of Excellence that joins the areas DevSecOps, QA and Agile. Its repository is `ITSS-COE-OneView`. Changed in the three sources; this branch stays the release without the portal and reads nothing from it.

| Topic | Result |
|---|---|
| **Names** | The message for a Jenkinsfile that names a pipeline key says `[INIT] pipelineKey and pipelineKeys are settings of OneView, which this release of the library does not read: ...`. The note at the top and the troubleshooting chapter of the documentation, `test/README.md`, `CHANGELOG.md` and this file say OneView. The sections above keep the names that the classes, variables and log lines had when they were delivered (`PortalConfigReader`, `PortalReportService`, `PortalScenarios.groovy`, `DSO_PORTAL_URL`, `DSO_PORTAL_AGENT`, `[PORTAL]`). |
| **The release with the portal** | On `main` the Jenkins variables are `ONEVIEW_URL` and `ONEVIEW_AGENT`. Their former names `DSO_PORTAL_URL` and `DSO_PORTAL_AGENT` still work, and the console says how to rename them; they stay set, with the same values, while a job is pinned to an older release of the library, which reads only them. The report upload still reads `PORTAL_URL` and the settings block `portal:` too, whose new name is `oneview:`, and takes a former name with every value it took before. A run with a pipeline key in its Jenkinsfile now uploads its pipeline report with that key, one `POST /api/dso/reports` for each key, without `DSO_PIPELINE_KEY` in its job. The classes are `OneViewConfigReader` and `OneViewReportService` and the log lines start with `[ONEVIEW]`. The API paths `/api/dso/...`, the pipeline keys and the file names are unchanged. |
| **This branch** | No code for OneView was added, and no setting, file name, step or metric changed: every `Jenkinsfile`, `devsecops_config.yaml` and `config.yaml` works as before. The branch name `DSOEnhancedWithoutPortal` and the files `docs/USER_GUIDE_PORTAL` and `docs/USER_GUIDE_WITHOUT_PORTAL` keep their names. |
| **Tests** | `ConfigScenarios.groovy` expects the new message. No golden file changed. |

## 30. Nexus IQ counts in the metrics and the release gate (2026-11-23)

Changed first in `DSOEnhancedWithoutPortal`, then in `main`. No setting changed: every `Jenkinsfile`, `devsecops_config.yaml` and `config.yaml` works as before.

| Topic | Result |
|---|---|
| **Nexus IQ in `security_findings`** | The point of each service with `scanner=niq` carries the critical, high and medium counts of that service against the Nexus IQ limits of the library policy, so the points add up to `vulnerabilities` with `scanner=nexusiq`. Before, every count was 0: recording the stage result replaced the counts Nexus IQ had just written. |
| **Release gate** | The *Release policy* card, `release-gate.json` and the `[RELEASE-GATE]` line list the Nexus IQ counts above the policy, for example `gui Dependencies (Nexus IQ) critical 2 > 0`, as the documentation described. The verdict does not change: an orange Nexus IQ stage blocked the release before too. |
| **The `release_gate` point** | Every violation is counted once. Before, the run read its own `release-gate.json` again after writing it, so the point counted each violation twice and repeated it with `(previous pipeline)`. A pipeline now reads that file once, before it writes its own. |
| **SAST counts** | A service whose SAST HTML report is missing records 0, as its log line says, instead of the counts of the service before it. |
| **History** | Points written before this change keep 0 for `scanner=niq` and the doubled `violations`, so the panels show a step on the day of the upgrade. |
| **Tests** | `StaticAnalysisScenarios.groovy` checks the counts, the release gate and the point, and the single read of `release-gate.json`. Every run of `PipelineScenarios.groovy` with a `vulnerabilities` point of Nexus IQ checks that the `security_findings` points add up to it. Nine golden files were recorded again (`test/README.md`). |

Verified with `test/run-all.sh` of both branches. The points were not written to the BBH InfluxDB.

## 31. Continuous integration of the library (2026-11-23)

Changed first in `DSOEnhancedWithoutPortal`, then in `main`; the CI files are the same files on both branches. Nothing a project reads changed.

| Topic | Result |
|---|---|
| **CI build** | `ci/Jenkinsfile`, run by a multibranch job of the BBH Jenkins on every push and pull request and every night on both branches: the tools, `test/run-all.sh` with its results as JUnit, and the shared files. `test/README.md` describes the job and its parameters. |
| **Tool set inside BBH** | `test/setup-tools.sh` fills the tool folder of the suite and is sourced by `test/run-all.sh`. `DEVSECOPS_MAVEN_REPO`, `DEVSECOPS_JENKINS_REPO` and `DEVSECOPS_JDK_URL` are tried before the built-in addresses, `DEVSECOPS_JDK_HOME` names a JDK 21 of the agent, a download is kept only when it is complete, two builds on one agent take turns with a lock, and a complete folder is only read. |
| **What fails the build** | A failing check, and a run that changed a committed file: a page rendered again, a recreated AppScan baseline or a golden file, which `test/run-all.sh` repairs and passes when it runs by hand. Shared files that differ between the three sources make the build UNSTABLE by default (`CI_SHARED_FILES`). |
| **Shared files** | `tools/check-shared-files.sh` compares the files the three sources share, the CI files of the two branches and the database configurations of `main` and OneView, and never changes a file. It and `tools/requirements-docs.txt` (the `markdown` version of the pages) are shared files themselves. |
| **Tests** | `test/ci/ci-scenarios.sh` runs the scripts against fakes, and `ci/Jenkinsfile` is compiled with the library and passes the ASCII, comment and sandbox checks. The user guides check runs only with the `markdown` version of `tools/requirements-docs.txt`. |

Verified with `test/run-all.sh` of both branches. Not verified on the BBH Jenkins, its agents and the BBH Nexus mirrors; the job and the global variables are set up by the BBH Jenkins administrators.

## 32. Release of the safe artifact (2026-11-23)

Changed first in `DSOEnhancedWithoutPortal`, then in `main`. The design was chosen on 2026-11-23: the build tag as the release version, npm and pip through Maven, a new `delivery.release` block. Every `Jenkinsfile`, `devsecops_config.yaml` and `config.yaml` works as before; for a Maven, Gradle, npm or pip service without a release repository, which the bundled defaults do not set, stage 12 is `NOT_REQUIRED` as before.

| Topic | Result |
|---|---|
| **What is released** | The files that stage 6 uploaded as `<tag>-SNAPSHOT`, published once more as `<tag>` after the release gate, without building again. `nexus-delivery.json` of stage 6 records their coordinates and SHA-256; the security pipeline archives it and the extended pipeline copies it with `build.tag`. |
| **Proof** | A file is released only when its SHA-256 is the recorded one: from the workspace, from `delivery.pull.outputDirectory` or downloaded again from the snapshot repository. A file whose SHA-256 cannot be computed is not released. |
| **Running again** | The release is looked up first: with the same file the stage passes without an upload, with another file it fails and the release is not replaced. |
| **Settings** | `delivery.release` (`enabled`, `repositoryUrl`, `repositoryId`, `credentialsId`) in the library defaults, overridable per service, with `[WARN]` and the library default for a wrong value. `delivery.nuget.releaseSource` and `releaseCredentialsId` for .NET. |
| **Build tools** | Maven and Gradle as in stage 6; npm and pip upload their package file with `delivery.push.maven`; .NET pushes to the release feed with `--skip-duplicate` in the full pipeline only; without a release feed, stage 12 no longer pushes on a VM with Nexus delivery on, and the extended pipeline pushes none; OpenShift and Flutter keep the artifacts of stage 6 and say so. |
| **Tests** | `test/sandbox/ReleaseScenarios.groovy`: 8 pipeline runs and 28 runs of `NexusDeliveryService`; twelve golden files recorded again (`test/README.md`). |

Verified with `test/run-all.sh` of both branches. Not verified against the BBH Nexus: the release repository and its id are not known yet, and the version of the Pipeline Utility Steps plugin at BBH (the `sha256` step) was not checked, so the shell fallback is in place.

## 33. Static analysis at the same time on Windows agents (2026-11-23)

Changed first in `DSOEnhancedWithoutPortal`, then in `main` and the portal, item 3.1 of `TODO.md`. The design was chosen on 2026-11-23: SAST in a robocopy copy outside the workspace and turns on the workspace for the others, on by default and with no new key. Every `Jenkinsfile`, `devsecops_config.yaml` and `config.yaml` works as before; on Linux and macOS agents every script, log line and report is the same.

| Topic | Result |
|---|---|
| **The switch** | `staticAnalysis.parallel` (default `true`) and `DSO_STATIC_ANALYSIS_PARALLEL` decide on Windows agents as on Linux, with the same `[WARN]` and `[INFO]` lines; the line "Windows agent: Unit tests, Nexus IQ, SAST and SonarQube run one after another" is gone, and the `[INFO]` line that `DSO_STATIC_ANALYSIS_PARALLEL=true` can be removed is true on Windows too. `DSO_STATIC_ANALYSIS_PARALLEL=false` in the node properties of an agent keeps that agent one after another. |
| **The SAST copy** | One PowerShell step copies the workspace with `robocopy /E /XJ /A-:R /R:2 /W:2 /MT:16` to `<WORKSPACE_TMP>\dso-sast`, a short path outside the workspace, without the AppScan client folders, `appscan-source-staged`, `sast_directory`, `.sonarqube` and `.scannerwork`. It first removes the copy of an earlier build and checks the 259 characters of every path in the copy and that the workspace holds no junction or symbolic link. SAST compiles and prepares there with `WORKSPACE` set to the copy, `DSO_WORKSPACE` to the workspace, `MSBUILDDISABLENODEREUSE=1` and `UseSharedCompilation=false`; a relative `appscanPath` is read below the workspace. The copy is removed after the scans are queued, with a `[WARN]` line when it stays. |
| **Turns on the workspace** | Nexus IQ waits until the unit tests have ended, and SonarQube until the unit tests and Nexus IQ have ended, because a .NET build in the workspace locks and rewrites the files Nexus IQ scans; a failed branch counts as ended. `devSecOpsApi.awaitWorkspaceTurn` waits only for branches of the running group and adds the wait to the waiting time of the branch, so the `[PARALLEL]` line, the time saved and the time of each step in the *Manual Actions vs DevSecOps* table leave it out; the note of the longest branch in that table names the wait of that branch when it waited, and the other waits are not named. On Linux it runs no step. |
| **Fallbacks** | A copy that fails, with each exit code of the script named as the reason, or a copy step that throws, gives a `[WARN]` line and the queued order, and the order one after another for a service with `asoc.<tool>` compile overrides, as on Linux. A copy or a staging folder that cannot be removed only gives a `[WARN]` line. |
| **The Windows IRX staging** | In every order: robocopy retries a locked file twice after 2 seconds, an exit code of 8 or more stops SAST instead of scanning fewer files, `sast_directory` and the AppScan client folders are left out for every service, `sast_directory` is removed after the prepare, and the script ends with the exit code of the prepare, saved right after it, so a prepare that fails still fails SAST as before and the exit code of the robocopy that removes the folder does not decide the step. |
| **Tests** | New `test/sandbox/WindowsStaticScenarios.groovy` (`test/run-all.sh` runs it): Windows runs of the security and full pipelines with the copy, a .NET service whose SAST compile runs with the copy as its current folder and `WORKSPACE` and with `MSBUILDDISABLENODEREUSE=1` and `UseSharedCompilation=false`, which its `build.dotnet.env` and `asoc.dotnet.env` override, each copy failure, the compile overrides, both opt-outs, the turns in two branch orders that make them wait (in one SonarQube still waits for Nexus IQ after the unit tests have ended), a failed unit test branch, the failed removal, the relative `appscanPath`, the staging script and the dynamic group. The fake Jenkins can let the branches of a `parallel` step take turns (`interleave`) and leave `WORKSPACE_TMP` unset. No golden file changed. |

Verified with `test/run-all.sh` of both branches. Not run on a real Windows agent; see the known limitations.

## 34. SAST of Android, npm, pip, iOS and Flutter services (2026-11-25)

Changed first in `DSOEnhancedWithoutPortal`, then in `main`, item 2.11 of `TODO.md`. No setting changed: every `Jenkinsfile`, `devsecops_config.yaml` and `config.yaml` works as before, and Gradle, Maven, C# / .NET, MSBuild, Liquibase and SQL services run the same steps with the same lines on every agent.

| Topic | Result |
|---|---|
| **The defect** | On a Linux or macOS agent the SAST stage handed the build tool of an Android, npm, pip, iOS or Flutter service unchanged to the Gradle and Maven runner, which knows neither, and stopped with "Build Tool is not specified in configuration" before the IRX, unless `asoc.doCompile` was false. |
| **Android** | Compiles as Gradle, as its build does: `asoc.gradle` when the service sets it, else `build.gradle`, then the Liquibase SAST step of `asoc.liquibase`, else `build.liquibase`. |
| **npm, pip, iOS and Flutter** | No compile step, as their build runs no Gradle, Maven or `build.liquibase` step: one line, "[SAST] <service>: build tool <tool> - the scan has no compile step, the IRX is prepared from the sources", and the SAST stage prepares the IRX as with `asoc.doCompile: false`. Aliases such as `angular`, `python`, `xcode` and `dart` count as their tool (`BuildUtils.sastCompiles`). |
| **The rest of the SAST path** | The SAST copy of the workspace compiles through the same step. Windows agents are unchanged: only .NET compiles there. |
| **Tests** | New `test/sandbox/SastCompileScenarios.groovy` (`test/run-all.sh` runs it): `generateIrx` for each build tool on Linux and Windows agents, the three helpers, six runs of the SAST scanning pipeline and two of the security pipeline; 11 of its 17 checks fail on the code before the fix. The fake Jenkins reads a variable that `withCredentials` binds as a property of the script, as Jenkins does, so the Flutter build runs in a pipeline scenario. No golden file changed. |

Verified with `test/run-all.sh` of both branches. Not run on a real agent with AppScan on Cloud and an Android, npm, pip, iOS or Flutter service.

## 35. One name for the Library defaults (2026-11-26)

Changed first in `DSOEnhancedWithoutPortal`, then in `main`, item 2.9 of `TODO.md`. The name was chosen on 2026-11-25: *Library defaults*, the name of the page Admin, Library defaults of ITSS COE OneView, in the messages of the library, in OneView and in every document. Only texts changed: no setting, key or behaviour, and every `Jenkinsfile`, `devsecops_config.yaml` and `config.yaml` works as before.

| Topic | Result |
|---|---|
| **What was renamed** | *Global Settings*, *global settings* and *global defaults*, which no page or menu entry of OneView is called, for the thresholds, the required coverage, the timeouts, the release gate, the GoldenFix policy, the tool defaults and the platform values that the DevSecOps team keeps for every service. A text names the copy it means: the Library defaults of OneView, which a run with a pipeline key of `main` reads, or the library defaults of the library release (`resources/com/bbh/devsecops/defaults.yaml`), which a run without a key and every run of `DSOEnhancedWithoutPortal` read. The lines of `main` about the Liquibase CLI, the Oracle driver and the allowed databases of a database service keep their meaning and name OneView in every run, also without a key, for example "set tools.oracleJdbc.path, or tools.oracleJdbc.url with its sha256, in OneView under Admin, Library defaults"; a run without a key takes the tools from the library release or from the service in `devsecops_config.yaml`, and the allowed databases from the library release. |
| **Console** | The two `[INIT]` lines about the bundled file: "the library defaults from the library release (resources/com/bbh/devsecops/defaults.yaml)" and "the library defaults come from it". The tag, the meaning and the place of each line are those of before. |
| **What kept its name** | Every key, class, method, field, variable, REST path, file name, InfluxDB tag and Grafana name, such as `defaults:`, `platform:` and `DatabaseSettings.globalProblems`. The *Global properties* of Jenkins are another thing and keep their name. |
| **Documents** | `documentation.confluence` and the pages rendered from it, this file, `CHANGELOG.md` and the header of `examples/CertScanner/devsecops_config.yaml`; a sentence that tells a rename or quotes an old label for its history keeps it. The heading *Global settings: the bundled defaults* of chapter 6 is *Library defaults: the bundled defaults*. The shared files are changed in OneView and copied to both branches. |
| **Tests** | The scenarios that expect a renamed line expect the new text; `ReleaseScenarios.groovy` and `WindowsStaticScenarios.groovy` stay the same files on both branches. No golden file changed. |

Verified with `test/run-all.sh` of both branches.

## 36. Pull request decorations and ITSS COE OneView (2026-11-26)

Changed first in `DSOEnhancedWithoutPortal`, then in `main`, item 2.10 of `TODO.md`. No setting changed: every `Jenkinsfile`, `devsecops_config.yaml` and `config.yaml` works as before, and every run decorates its pull requests as before, with the same comments and the same console lines.

| Topic | Result |
|---|---|
| **The roadmap** | Section 19 said that the decoration events are synchronized with ITSS COE OneView through `/api/dso/bitbucket/pull-requests/decorate`. This branch has no OneView and never called that path, so the sentence is gone, and so is the known limitation that named it. |
| **The hook** | `SecurityPullRequestService` takes a `DecorationRecorder` of `com.bbh.remediation.port` as an optional fifth argument and hands it one record for each pull request it decorated: the pull request of the analysed branch (`BRANCH`), the GoldenFix pull request or `security-static-<service>` (`STATIC`) and `security-dast-<service>` (`DAST`), with the service, the repository address without user name and password, the pull request, whether the decoration created it (`security-static-<service>` or `security-dast-<service>`, never the GoldenFix pull request), the comments it added, the limit of `pullRequestDecoration.maxComments`, the first 200 findings and the summary (`PullRequestDecoration` of `com.bbh.remediation.model`). A decoration is handed over when it added a comment or created its pull request, so a run whose comments are on the pull request already hands over nothing. A recorder that fails gives one line, "[SECURITY-PR] The decoration of pull request <address> was not recorded: <reason>", and the decoration goes on; an abort of the build stops it. This branch passes no recorder: it records nothing and prints no new line. `main` passes one that reports each decoration to OneView. |
| **Tests** | New `test/sandbox/PullRequestDecorationScenarios.groovy` (`test/run-all.sh` runs it), the same file on both branches: the record of each kind, when a decoration is handed over, also when `devSecOpsSteps.decorateStaticPullRequests` and `devSecOpsSteps.dast` go over two services and in a second run, the cuts of the texts, the first 200 findings, the repository address, a recorder that fails, an abort and a service without a recorder. 17 of its 24 checks fail when the hook hands over nothing, and on the code before the change the file does not compile. `test/checks/undefined-calls.sh` no longer takes a method that a port interface declares for a call. No golden file changed. |

Verified with `test/run-all.sh` of both branches.

## 37. Corrections made at BBH (2026-12-08)

BBH corrected its copy of this branch while its projects ran the pipelines, and sent the corrections as two patch files, one for `src` (35 files) and one for `vars` (7 files). They are part of the library now, first in `DSOEnhancedWithoutPortal`, then in `main`, so the copy of BBH can be replaced by this repository without losing a correction, and nobody has to solve the same differences a second time. Every new key is optional: a `Jenkinsfile`, `devsecops_config.yaml` or `config.yaml` without them works as before, apart from what the row *What changes without a new key* names.

| Topic | Result |
|---|---|
| **How the patches were read** | The patch files compare the copy of BBH with commit 8187424 of this branch, so the corrections are on the side of BBH and the newer work of this repository on the other side. The copy of BBH started from commit 7f1ac8b (its `AppScanService` from caca27b). Every difference was sorted: a correction of BBH, which was taken; newer work of this repository, which stays; or both in the same lines, which were joined by hand. A correction in code that this repository has moved since is in the new place: the call of the OIS host is in `AppScanEnvironmentAdapter`, the switches of the Nexus delivery are in `NexusDeliveryService` and `BuildUtils`. |
| **Merging with the copy of BBH** | Take the files of this repository as they are. A merge line by line still reports conflicts, in 17 of the 42 files, because both sides rewrote the same places after 7f1ac8b, and where it reports none it brings back what the row *Not taken over* names. Apart from that row nothing of the copy of BBH is missing here. The next patch of BBH is read against its copy of 2026-12-08, which is commit 8187424 with the two patch files taken back, so that only what BBH changed since then has to be read. |
| **AppScan on Cloud** | SAClientUtil 8.0.1744 is the built-in archive of Linux and Windows agents, and `saClientUtil.Linux` and `saClientUtil.Windows` of the first service of a run name another one. `prepare` runs with `-X` on Linux and macOS agents, and its output is in the console as well as in `prepare.log`. The upload sends the IRX as `uploadedFile` and the scan is queued with `ApplicationFileId`, as the REST API of AppScan on Cloud expects now. `asoc.pollTimeoutMin` and `asoc.pollIntervalSec` of a service replace the wait of the library defaults. `${GIT_BRANCH}` in `sast.scanName` becomes the branch of the build. `asoc.credentialsType` of the library defaults is `secretText`, as before, or `usernamePassword`, one Username with password credential that holds the Key ID and the key secret; another value stops the sign-in with the two supported values. The password of the proxy account comes from the OIS host `qcoisapi.bbh.com` with the API key of that host, and the shell no longer traces that call. |
| **SonarQube** | `tools.sonar.qualityGate` of a service (`waitForQualityGate`, `timeoutMinutes`) replaces the values of the library defaults. The console names the wait, "[POLICY] Waiting up to <n> minutes for SonarQube Quality Gate", and the answer, and a wait that runs out (`TIMEOUT`) is told apart from an answer that cannot be read (`ERROR`, with the exception in the console). |
| **Build and unit tests** | A Gradle or Maven build and the unit test command of a service with `build.node.enabled: true` run with the Node.js of the service (`NODE_HOME`, `PATH+NODE`, `build.node.env`, `npm_config_registry`), checked first with `node -v` and `npm -v`, within `build.node.timeoutMin`. `tests.unitTests.failPipelineOnTestFailure: true` stops the pipeline when the unit test command of a Gradle, Android or Maven service fails; without it the stage turns orange and the pipeline goes on, as before. A missing Maven lists the `mvn` files found on the agent, and `gradlew` is made executable in the folder of the build (`build.gradle.dir`). |
| **Delivery** | `delivery.enabled: false` switches the Nexus delivery of a service off, like `delivery.nexusDeliveryEnabled: false`. `delivery.useProjectVersion: true` names the snapshot of the run after the project version of `pom.xml` or of the Gradle build files; the console names the version, "[NEXUS] Artifact version: <tag>". The BuildConfig of an OpenShift service is applied on every build. |
| **GoldenFix** | The Maven pre-check build runs the `mvn` of `build.maven.mvnPath`, the Gradle one starts the wrapper with `sh`, also when `gradlew` is not executable, and the version catalog repository is read from `master` when no branch is set. |
| **Entry points** | `devSecOpsApi.validateConfig(variant, config)` checks the Jenkinsfile on its own, and the five entry points call it before `configure()`. |
| **What changes without a new key** | *Build artifact* is `PASS`, no longer `NOT_REQUIRED`, when no service of the run has a Node.js build, so `pipeline_run` counts one more passed stage and none `not_required` for it. The Nexus delivery of a service is off when any of `delivery.enabled`, `delivery.nexusDeliveryEnabled`, `deploy.openshift.rd.nexusDeliveryEnabled` and `deploy.vm.rd.nexusDeliveryEnabled` is `false`; before, `delivery.nexusDeliveryEnabled: true` won over the switch of the deploy target. The version catalog repository of a service that names no branch is read from `master`, before from `main`. A service with a Node.js build needs Node.js on the agent for its Gradle or Maven build as well, and that build and the unit test command are each limited to `build.node.timeoutMin` (30 minutes unless set). The archive of the Linux AppScan client is downloaded with `curl -k`. |
| **Not taken over** | The SAST scanning pipeline keeps its *Build artifact* stage, and `tools.sonar.addBadges` with `fullBadges`, the SonarQube badges in the description of the job, stays a setting that is off unless a service sets it; BBH removed both. A service cannot set an AppScan API key or the kind of its credential: both stay library defaults, where BBH reads `asoc.keyId` and `asoc.credentialsType` of the service. The security pipeline keeps `pipeline-config.yaml` and `nexus-delivery.json` among the files it archives. The name of the files of a scan, `APPSCAN_SCAN_NAME`, still comes from `tools.sonar.projectName` or the name of the service; at BBH it follows `sast.scanName`, which names the SAST scan here. |
| **Values of BBH** | Taken as they are in the patch files, to be confirmed by BBH: the OIS host `qcoisapi.bbh.com` with its API key in `AppScanEnvironmentAdapter`, the two addresses of SAClientUtil 8.0.1744, of which the one for Linux holds `%09` in its path, and `master` as the branch of the version catalog repository. |
| **A pipeline of a team's own design** | `devSecOpsStepApi` of `main` (section 38 there) is not part of this branch: every call of it carries a pipeline key that it checks in OneView, and this branch reads no key. A custom Jenkinsfile of this branch calls `devSecOpsApi` and `devSecOpsSteps`, as before. |
| **Tests** | New checks in `PipelineScenarios.groovy` for `delivery.enabled`, the Username with password credential, an unknown credentials type and the Node.js environment of a Gradle build. Twenty-six golden files, the AppScan command baseline and the demo reports were recorded again; `test/README.md` lists them. |

Verified with `test/run-all.sh` of both branches. Not run against the real systems of BBH from this repository: the corrections come from the pipelines of BBH, the joined lines and the new place of the moved code were checked in the sandbox only.

## 38. The order of the extended pipeline and the verdict of the security pipeline (2026-12-08)

The extended pipeline runs its steps one after another: the lower test region deployment, then the regression, smoke and performance tests and DAST at the same time, then the release of the safe artifact and, only with `DEPLOY_HIGHER_ENV` ticked and every stage of the security and the extended pipeline green, the higher test region deployment. The order was already this one; what changed is the verdict of the security pipeline.

| Topic | Result |
|---|---|
| **Verdict of the security pipeline** | The gate of the extended pipeline reads the `release-gate.json` it copied from the security job. When the copy has none, or the file cannot be read, the static part is not known to be green, and the gate blocks the release and the QC deployment with the reason. Before, the gate went on as if the static part had passed. |
| **Without a security job** | An extended pipeline whose Jenkinsfile names no `securityPipeline` copies nothing and is judged on its own stages, as before. |
| **Tests** | `PipelineScenarios.groovy` checks the order of the stages with the tests in parallel, a green run without the tick, and a security build without and with an unreadable `release-gate.json`. |

## 39. C# and .NET services and the integration guide (2026-12-09)

Services built with the .NET SDK or with MSBuild did not get through the pipelines on a real Jenkins: the commands of the build started with the word `true` or `false`, a folder was run as if it were the program, and the tools of Visual Studio Build Tools were not found unless they were on `PATH`. The sandbox did not show it, because it does not run the pipeline code the way Jenkins does. The causes are corrected, first in `DSOEnhancedWithoutPortal`, then in `main`, the paths of the build tools are settings, and one guide with diagrams shows how a team brings a service from the code to the higher test environment. Every new key is optional: a `Jenkinsfile`, `devsecops_config.yaml` or `config.yaml` without them works as before, apart from what the row *What changes without a new key* names.

| Topic | Result |
|---|---|
| **Commands that started with `true` or `false`** | The method that puts the program of a .NET command together asked the agent for its operating system from a place where Jenkins cannot run that question, and the answer of Jenkins took the place of the program name. The operating system is asked before, and `test/checks/noncps-calls.groovy` fails the build of the library when such a method calls a step of the pipeline again. |
| **A folder instead of the program** | A path such as `/usr/lib64/dotnet` or `C:\Program Files\dotnet` was run as the command. A configured path is now the folder of the tool or its file: the library looks for the file inside the folder first, then takes the value as the file. |
| **Where the tools are found** | `DotnetToolLocator` looks for `dotnet`, `MSBuild.exe`, `nuget.exe`, `vstest.console.exe`, `MSTest.exe`, `nunit3-console.exe`, `xunit.console.exe`, `OpenCover.Console.exe`, `dotCover.exe` and `SonarScanner.MSBuild.exe` in this order: the path of the stage itself, `build.dotnet.<tool>Path` of the service, `tools.dotnet.<tool>Path` of the library defaults, then the agent (`PATH`, the usual folders of the .NET SDK and of Visual Studio, and `vswhere.exe`), then the bare name. The agent is searched once in a run, in the step *.NET: find the build tools on the agent*, and the answer is kept for the other stages on the same agent. |
| **A wrong path** | A configured path that does not exist on the agent is not an error: the console says "was not found on this agent. Falling back to" with the next place, and the build fails only when the tool is in none of them. A path that equals the value of the library defaults, or the tool the agent has anyway, is named as one that can be removed from the service. |
| **Agents without `nuget.exe`** | The packages of a solution are restored with `MSBuild /restore /p:RestorePackagesConfig=true` when `nuget.exe` is not on the agent, and the NuGet package of the delivery is pushed with `dotnet nuget push` then. |
| **Unit tests** | A .NET service without a `tests.unitTests` block runs its unit tests now: while the automatic recognition of the repository is on, the library sets `tests.unitTests.<dotnet or msbuild>.runner: auto`, and the test assemblies of an SDK project are found under `bin/Release/<target framework>`. A service that sets the block keeps its values. |
| **SonarQube and Java** | The begin and end steps of the SonarScanner for .NET use the tools found above, with the .NET SDK on `PATH` and `DOTNET_ROOT` set for them, and `javaPath` of a .NET service is joined to `PATH` with `;` and a backslash on a Windows agent, where a colon and a slash broke `PATH` before. `tools.sonar.sonarScannerMsbuildPath` of a service still wins over `build.dotnet.sonarScannerPath`. |
| **The portal** | This branch reads the paths from the `devsecops_config.yaml` of the service and from the library defaults. ITSS COE OneView has a field for each of them, for a service and under *Admin*, *Library defaults*, and `main` reads what it writes. |
| **Integration guide** | `docs/INTEGRATION_GUIDE.md` and its page `docs/INTEGRATION_GUIDE.html`, the same file in the library and in ITSS COE OneView: how to choose between the five pipelines and a pipeline of a team's own design, a tutorial with the portal and one without it, which calls and steps are required, the .NET build tools, and the first run. Eight diagrams under `docs/diagrams`, one for each pipeline and for a pipeline of a team's own design with and without the portal, each from the code to the higher test environment. `tools/integration-diagrams.py` draws them, and `test/checks/user-guides.sh` fails when a diagram or a page no longer matches its source. |
| **A pipeline of a team's own design** | `examples/CustomPipelineWithoutPortal/Jenkinsfile` is a whole pipeline of a team's own design, from the checkout to the higher test region deployment: `devSecOpsApi.validateConfig` and `configure`, the steps of `devSecOpsSteps`, `devSecOpsApi.releaseAllowed` in the `when` of the release and the deployment, and `devSecOpsApi.finishPipeline` in `post`. The integration guide prints it word for word, and `OwnPipelineScenarios.groovy` runs it. |
| **What changes without a new key** | A .NET service without `tests.unitTests` gets a *Unit tests* stage that runs, where it was skipped before; with `autoresolve parameters: false` it is skipped as before. A service whose agent has no `nuget.exe` restores with MSBuild instead of failing. |
| **Tests** | `DotnetScenarios.groovy` (20 checks: the commands of Windows and Linux agents, every place of a path, the fallbacks and their messages, the restore without `nuget.exe`, the unit tests without a setting, SonarQube) and `OwnPipelineScenarios.groovy` (5 checks of the example). The corrected commands were also run on the pipeline engine of Jenkins (workflow-cps) outside the sandbox, which is where the first cause shows. |

Verified with `test/run-all.sh` of both branches. Not run on a real Windows agent of BBH from this repository: the folders of Visual Studio Build Tools and the answer of `vswhere.exe` were checked with recorded answers only.

## 40. One after another by default, in parallel on request (2026-12-09)

The stages of every pipeline run one after another unless a run in parallel is asked for. Section 22 made the parallel run the default; it is now the choice of a build, a job or the DevSecOps team.

| Topic | Result |
|---|---|
| **Default** | `staticAnalysis.parallel` and `dynamicAnalysis.parallel` are `false` when nothing sets them: stages 2 to 5 and stages 8 to 11 run in the order of their numbers. The console names the default and how to change it. |
| **Asking for it** | The first of these that holds `true` or `false` decides, for each group: the environment variable `DSO_STATIC_ANALYSIS_PARALLEL` or `DSO_DYNAMIC_ANALYSIS_PARALLEL`; the build parameter `RUN_IN_PARALLEL` of the full, security and extended pipelines, named `RUN_SECURITY_STEPS_IN_PARALLEL` since section 42 (ticked: both groups of that build); the key of a service or of the library defaults, where one `true` is enough unless another service sets `false`. |
| **Backward compatibility** | A file that holds `true` keeps its parallel run. A file without the keys changes from parallel to one after another: the intended change of this section. A wrong value falls back to `false` with a `[WARN]` line, and `false` gets the `[INFO]` line that it can be removed. |
| **Blocks in Jenkins** | Replaced by section 42, which shows the stages in both orders and drops the suffix. The stage of a group is named *Static analysis (in parallel)* or *Dynamic analysis (in parallel)*, and each of its branches opens a stage of its own, named like the stage it replaces. The stage view, Blue Ocean and the Pipeline Graph View show which stage runs, which has ended and which failed; before, the one stage *Static analysis* said none of it. The fallback orders open the same stages. |
| **Report** | The panel *Pipeline Stages* marks what ran with what: a *Parallel block* line before the first stage of a group (its stages, the time together and one after another), an *AT THE SAME TIME* link between its stages, a note in each stage and a line in the header. Nothing is added for a run one after another, and there is still no separate table of the parallel times. |
| **Known limit** | The four stages of the order one after another are declared in every pipeline, so a parallel run shows them as skipped next to the stage of the group, and a run one after another shows the stage of the group as skipped. Removed by section 42. |
| **Tests** | `StaticAnalysisScenarios.groovy` (the table of the switch with the build parameter), `PipelineScenarios.groovy` (the default, the stages inside the stage of the group, the marks of the report, the parameter, a service that asks and one that refuses), `WindowsStaticScenarios.groovy` (the default and the parameter on a Windows agent). |

## 41. Credentials from OIS first (2026-12-09)

Every credential that the library itself hands to a tool is looked up in OIS first; the Jenkins credentials are the fallback, so the solution in place keeps working.

| Topic | Result |
|---|---|
| **Order** | For a credentials ID: the A2A key of `platform.ois.credentials`, then the account of that name among those the A2A certificate may retrieve, then the Jenkins credentials store, then the settings as they are. |
| **One place in the code** | `com.bbh.core.CredentialBinder` binds a credential for a step. The steps that used `withCredentials` for a secret text or a user and password go through it: AppScan sign-in, the SonarQube calls of the library, Nexus IQ for GoldenFix, the release with Gradle, Bitbucket and Git over HTTPS, InfluxDB and the Liquibase targets. |
| **The password stays on the agent** | It is read by a shell step into a file of a private folder outside the workspace; the step gets the path in `DSO_SECRET_DIR`, and `BuildUtils.secretsShell` puts a loader in front of its script only then, so a step on the Jenkins path runs the script it ran before. The folder is removed when the step ends. Handing the value through Jenkins (`withEnv`, a step argument) would put it into the *Pipeline Steps* view and the build files, so it is not done. |
| **Settings** | `platform.ois`: `enabled`, `certificate`, `lookupByAccountName`, `caBundle`, `insecure`, `credentials`; the host is `platform.oisHost`. The defaults look everything up with the certificate of the proxy account. |
| **Stays in Jenkins** | Credentials that a plugin reads by their ID, the Secret file of `.npmrc`, remote test jobs, Flutter build secrets, the NuGet API key, and Windows agents: the lookup needs `bash`, `curl` and `python3`. |
| **Fallbacks** | A missing certificate, accounts that cannot be listed, an account that is not found and a password OIS does not return each give one console line and the Jenkins credential. A password OIS returned is used and not replaced by the Jenkins one when the tool refuses it; `platform.ois.credentials.<ID>: false` takes one credential out. |
| **Not verified at BBH** | The requests that list the accounts, the answers of `get-a2a-password.sh` and the trust of the OIS certificate ran against stand-ins only (item 1.1 of `TODO.md`). |
| **Tests** | `OisCredentialScenarios.groovy`: settings, plan, the three scripts in `bash`, and the flows with a fake Jenkins; the pipeline scenarios run the default path, in which the accounts cannot be listed and Jenkins serves every credential. |

## 42. Every check once in Jenkins (2026-12-15)

Section 40 declared every check of the two groups twice, once for each order, and Jenkins showed the order that did not run as skipped stages. A pipeline now holds one list of the checks of a group and runs that list one after another or in parallel. The same day the important corrections of the `developer` branch of BBH were compared with the library.

| Topic | Result |
|---|---|
| **Cause** | Each pipeline declared four stages with `when` *not parallel* and one stage with `when` *parallel*. Declarative Pipeline draws every declared stage, also one whose `when` is false, so a build showed the unit tests, Nexus IQ, SAST and SonarQube twice, one set of them skipped; the same for the tests and DAST. |
| **One list** | `devSecOpsSteps.staticAnalysis` and `devSecOpsSteps.dynamicAnalysis` build one map from the name of a stage to its check. Not in parallel, the map is called in the order of the stage numbers; in parallel, the same map goes to `devSecOpsApi.runInParallel`. The pipelines declare one stage *Static analysis* and one stage *Dynamic analysis* and no `when` for the order. |
| **Jenkins** | Inside the stage of a group each check opens a stage of its own with the name it always had, in both orders, so the stage view, Blue Ocean and the Pipeline Graph View show its state, time and log once. The parallel branches are named *Unit tests*, *Nexus IQ*, *AppScan*, *SonarQube* and *Regression tests*, *Smoke tests*, *Performance tests*, *DAST*. |
| **Parameter** | `RUN_SECURITY_STEPS_IN_PARALLEL`, default not ticked, replaces `RUN_IN_PARALLEL` in the full, security and extended pipelines. One parameter covers both groups, as before. |
| **Backward compatibility** | `RUN_IN_PARALLEL`, ticked, still asks for the parallel run when the new parameter is not ticked, with a console line that names the new parameter. It reaches a build only while the job declares it, which is the first build after the update, or a pipeline of a team's own design. The security pipeline hands the tick to the extended job under both names. Settings, environment variables, stage names, the report and the metrics are unchanged. |
| **`developer` branch of BBH** | Compared file by file with `DSOEnhancedWithoutPortal` of BBH and with this library. The branch is the older line: what `DSOEnhancedWithoutPortal` of BBH has beyond it was already taken over in the section *Corrections made at BBH*. One correction existed only in `developer` and is ported: the image labels of an OpenShift build are also written to the `Dockerfile` of the build context, the file the image is built from; before, an image whose Dockerfile lies outside its build context was built without the labels. |
| **Not taken from `developer`** | Where `developer` differs otherwise, it holds the earlier code of something that the library, like `DSOEnhancedWithoutPortal` of BBH, replaced, for example an AppScan sign-in at every call of the command line, the search for Maven executables on the whole agent at every build and the console line *Verification failed* of GoldenFix. An AppScan key of a service stays out, as the section *Corrections made at BBH* says. |
| **Tests** | `test/checks/vars-api.sh` (one map per group, no check declared next to its group), `PipelineScenarios.groovy` (every check once in both orders, the names of the branches, the former name of the parameter alone and with the new one, the image labels in both Dockerfiles), `StaticAnalysisScenarios.groovy` (the choice between the two names, the Dockerfile of the build context), `WindowsStaticScenarios.groovy` and `SastCompileScenarios.groovy` (the names of the branches). |

## Known limitations

- The AppScan parser is matched to the standard HCL report layout; a materially different template would need a sample report to support.
- The comments of a pull request read the issues and the recommended fix from the AppScan on Cloud REST API v4. The field names of an issue (`SourceFile`, `Line`, `Location`, `IssueTypeId`) and the answer of `Issues/<issue id>/Details` are read tolerantly and are not yet confirmed against the BBH tenant; when the fix is not found the comment says so.
- The GoldenFix pre-check builds the project and runs its unit tests with the proposed versions; integration tests that are not part of the unit test command are not run.
- Upgrade candidates are limited to the versions Nexus IQ proposes; the library does not enumerate a component's full version history.
- Every build with a key depends on OneView at its start, and the portal must sit behind BBH SSO with role-based access and an audit trail before the OneView-integrated library is used outside test.
- A build without a key applies the library defaults of the library release, a copy of the Library defaults of OneView that follows them with each library release.
- The `vulnerabilities` points with `scanner=sast` and `scanner=dast` hold the counts of the last service of the run, while those with `scanner=nexusiq` and `scanner=sonar` add up all services. The `policy_status` points keep the result of the last service and tag Nexus IQ as `iast`. SonarQube writes its counts as `security_findings` with `scanner=sca` and its status with `scanner=sonar`, so each of the two points misses half. Item 2.12 of `TODO.md`.
- SonarQube indexes Dart as an unknown language, so a Flutter project's quality gate rests on imported coverage and imported findings rather than on rules SonarQube executes itself.
- GoldenFix changes only the repository of the service. A catalog published as an artifact, a catalog in another repository, a BOM or parent resolved from Nexus and a version constant in `buildSrc` are named as the reason, not raised.
- Separate GoldenFix jobs for the services of one repository raise separate pull requests, and two of them that start in the same minute collide on the branch name. One job for the repository with `pipelineKeys` avoids both.
- The name of a pub component is taken from the Nexus IQ coordinates `name` or `packageId`; this has not been checked against a real Nexus IQ report of a pub component.
- When the copy of the workspace for SAST cannot be made, on Linux and on Windows agents, the *Static analysis* stage keeps the earlier order: SAST queues its scans, then Nexus IQ and SonarQube run one after another while AppScan scans. A SAST failure before the scans are queued then skips Nexus IQ and GoldenFix for that build.
- The static analysis in parallel on Windows agents (section 33) was not run on a real Windows agent. The sandbox checks the PowerShell scripts as text and, with the fake Jenkins, the order of the steps and of the `withEnv` blocks around them, and the current folder and the environment variables of the `dotnet.exe` steps of a .NET service (the SAST compile in the copy with `MSBUILDDISABLENODEREUSE=1` and `UseSharedCompilation=false`, the other .NET steps in the workspace without them), the fallbacks and how the waits are counted. Only a real agent shows the rest: the robocopy copy and its removal, the AppScan prepare, whether the switched-off MSBuild nodes and compiler server keep no file of the copy open, two .NET builds at the same time, long paths, Defender locks and the stage times. The pilot on a Windows agent with a .NET service is item 1.1 of `TODO.md`. Until it ran, `DSO_STATIC_ANALYSIS_PARALLEL=false` in the node properties of the Windows agents keeps them one after another.
- Nothing of sections 22 to 27 was run against the real BBH systems (Oracle, Nexus, SonarQube, AppScan on Cloud, OpenShift, UrbanCode Deploy); the suites simulate them and run the real Liquibase command line only. The pilot is item 1.1 of `TODO.md`.
