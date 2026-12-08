package com.bbh.config

import com.bbh.core.PipelineState
import com.bbh.utils.BuildUtils
import com.bbh.utils.DatabaseSettings
import com.bbh.utils.RepoStackAutoResolver
import com.cloudbees.groovy.cps.NonCPS

class ConfigLoader implements Serializable {

    private final def                    script
    private final PipelineState          state
    private final RepositoryConfigReader repositoryReader
    private final RepoStackAutoResolver  autoResolver
    private String                       variant = ''
    private Map                          repository = [:]

    ConfigLoader(def script, PipelineState state) {
        this.script           = script
        this.state            = state
        this.repositoryReader = new RepositoryConfigReader(script)
        this.autoResolver     = new RepoStackAutoResolver(script)
    }

    void validate(String variant, Map jenkinsfile) {
        this.variant = variant
        Map entryPoints = [full: 'devSecOpsPipeline', security: 'devSecOpsSecurityPipeline', extended: 'devSecOpsExtendedPipeline',
                           sast: 'devSecOpsSASTScanningPipeline', nexusiq: 'devSecOpsNexusIqGoldenFixPipeline']
        String security = variant == 'extended' ? ", securityPipeline: '<security job>'" : ''
        String call = "${entryPoints[variant] ?: 'devSecOpsPipeline'}(projectNames: '<services of this repository>', agentNames: ['<agent label>']${security})"
        List<String> files = BuildUtils.repositoryConfigFiles()
        if (jenkinsfile.containsKey('pipelineKey') || jenkinsfile.containsKey('pipelineKeys')) {
            script.error "[INIT] pipelineKey and pipelineKeys are settings of OneView, which this release of the library does not read: " +
                    "write ${call} and commit ${files[0]} at the root of the repository"
        }
        if (!jenkinsfile.agentNames) {
            script.error "[INIT] No agentNames in the Jenkinsfile: write ${call} and commit ${files.join(' or ')} at the root of the repository"
        }
        def names = jenkinsfile.projectNames
        if (names) script.env.PROJECT_NAMES = (names instanceof List ? (names as List).join(',') : names) as String
    }

    void load(String variant, Map jenkinsfile) {
        validate(variant, jenkinsfile)
        repository = [:]
        if (jenkinsfile.securityPipeline) {
            script.env.Security_Pipeline = jenkinsfile.securityPipeline as String
        }
        repository.securityPipeline = variant == 'extended' ? (jenkinsfile.securityPipeline ?: '') as String : ''
    }

    private List<String> requestedProjectNames() {
        def raw = (script.env.PROJECT_NAMES ?: script.env.PROJECT_NAME ?: '').trim()
        return raw ? raw.split(',').collect { it.trim() }.findAll { it } : []
    }

    void initialize() {
        readCommitMetadata()

        Map read = repositoryReader.read()
        state.configFile    = read.file as String
        state.platform      = read.platform as Map
        state.cfgDefaults   = read.defaults as Map
        repository.projects = read.projects
        Map projects = loadedProjects()
        checkRequestedNames(projects)
        Map own = subset(projects, requestedProjectNames())
        if (repository.securityPipeline) overlayRunState(own, repository.securityPipeline as String)
        script.writeYaml(file: BuildUtils.runStateFile(), data: [projects: own], overwrite: true)

        def projectNames = resolveProjectNames()
        if (!projectNames) {
            script.echo "[INIT] No PROJECT_NAMES defined - using defaults."
            state.cfg = [:]
        } else {
            for (int i = 0; i < projectNames.size(); i++) {
                def pName = projectNames[i]
                if (!projects.containsKey(pName)) {
                    script.error "[INIT] Project '${pName}' not found in ${state.configFile}. Available: ${projects.keySet().join(', ')}"
                }
                Map rawProj = ownSettings(pName as String, (projects[pName] ?: [:]) as Map)
                Map merged = SettingsAdvisor.copy(deepMerge(state.cfgDefaults, rawProj))
                state.projectsAllCfg[pName] = sqlOrLiquibase(pName as String, rawProj, autoResolver.resolve(merged, pName, rawProj))
                recordAutoResolved(pName as String, merged, state.projectsAllCfg[pName] as Map)
                warnIgnoredAppScanKey(pName as String, rawProj)
                adviseRemovableKeys(pName as String, rawProj, state.projectsAllCfg[pName] as Map)
            }
            def primaryName = projectNames[0]
            state.cfg = state.projectsAllCfg[primaryName]
            state.currentProjectName = primaryName
            script.env.CURRENT_PROJECT_NAME = primaryName
            script.echo "[INIT] Projects: ${projectNames.join(', ')} | primary: ${primaryName} | buildTool: ${state.cfg.buildTool ?: 'gradle'}"
            script.env.APPSCAN_SCAN_NAME = BuildUtils.scanName(state.cfg.tools?.sonar?.projectName ?: primaryName)
            script.echo "[INIT] APPSCAN_SCAN_NAME=${script.env.APPSCAN_SCAN_NAME}"
        }

        script.env.APPSCAN_KEY_ID = BuildUtils.appScanKeyId(state.cfgDefaults)
        validateCrossServiceRepositories(projectNames as List)
        List databases = (projectNames as List).findAll { BuildUtils.databaseBlock(state.projectsAllCfg[it] as Map) }
        if (variant == 'nexusiq' && databases && databases.size() == (projectNames as List).size()) {
            script.error "[INIT] The Nexus IQ GoldenFix pipeline would scan nothing: ${databases.join(', ')} ${databases.size() == 1 ? 'is' : 'are'} SQL and PL/SQL service(s), which have no dependency components; run it for a service with a Nexus IQ application"
        }
        List unscanned = variant == 'nexusiq' ? withoutNexusIqScan(projectNames as List) : []
        if (unscanned) script.error "[INIT] The Nexus IQ GoldenFix pipeline would scan nothing for ${unscanned.join(', ')}: set tools.nexusIq.application and its scanPatterns for the service in ${state.settingsPlace()}"

        applyPolicy()
        script.echo "[INIT] OS: ${script.env.OS_TYPE ?: 'linux'}"
    }

    private void checkRequestedNames(Map projects) {
        List<String> requested = requestedProjectNames()
        if (!requested) return
        List<String> available = projects.keySet().collect { it as String }
        List<String> unknown = requested.findAll { !available.contains(it) }
        String parameter = script.env.PROJECT_NAMES ? 'projectNames' : 'PROJECT_NAME'
        if (!unknown) {
            if (requested == available) {
                script.echo "[INIT] [INFO] ${parameter}: ${requested.join(', ')} equals the default, every service of ${state.configFile} in its order - the parameter can be removed from the Jenkinsfile"
            }
            return
        }
        List<String> known = requested.findAll { available.contains(it) }
        if (known) {
            script.echo "[INIT] [WARN] ${parameter} names ${unknown.join(', ')}, which ${state.configFile} does not have (it has ${available.join(', ')}) - the run goes on with ${known.join(', ')}"
        } else {
            known = available
            script.echo "[INIT] [WARN] ${parameter} names ${unknown.join(', ')}, which ${state.configFile} does not have - the run goes on with the default, every service of the file: ${available.join(', ')}"
        }
        script.env.PROJECT_NAMES = known.join(',')
    }

    private Map ownSettings(String projectName, Map raw) {
        List<Map> invalid = SettingsAdvisor.invalidValues(raw, state.cfgDefaults)
        if (!invalid) return raw
        List<String> fields = []
        for (Map f : invalid) {
            fields << (f.field as String)
            script.echo "[INIT] [WARN] ${projectName}: ${f.field}: ${f.value} in ${state.configFile} is not ${f.kind} - the library default ${f.field}: ${f.fallback} is used instead"
        }
        return SettingsAdvisor.without(raw, fields)
    }

    private void adviseRemovableKeys(String projectName, Map raw, Map resolved) {
        List<String> lines = []
        for (Map f : SettingsAdvisor.sameAsDefaults(raw, state.cfgDefaults)) {
            lines << "${f.field}: ${f.value} equals the library default".toString()
        }
        for (String field : SettingsAdvisor.setResolvedKeys(raw)) {
            Map stripped = SettingsAdvisor.without(raw, [field])
            Map baseline = autoResolver.resolveQuietly(SettingsAdvisor.copy(deepMerge(state.cfgDefaults, stripped)), projectName, stripped)
            String value = SettingsAdvisor.display(SettingsAdvisor.valueAt(resolved, field))
            if (SettingsAdvisor.display(SettingsAdvisor.valueAt(baseline, field)) != value) continue
            boolean builtIn = SettingsAdvisor.display(SettingsAdvisor.valueAt(state.cfgDefaults, field)) == value
            lines << "${field}: ${value} equals the ${builtIn ? 'library default' : 'auto-detected value'}".toString()
        }
        for (String line : lines) {
            script.echo "[INIT] [INFO] ${projectName}: ${line} - the key can be removed from ${state.configFile}"
        }
    }

    private void validateCrossServiceRepositories(List projectNames) {
        if (!projectNames || projectNames.size() < 2) return
        for (int i = 0; i < projectNames.size(); i++) {
            def nameA = projectNames[i]
            Map cfgA = (state.projectsAllCfg[nameA] ?: [:]) as Map
            String repoA = BuildUtils.normalizeRepositoryUrl(cfgA.scm)
            String sastA = BuildUtils.resolveAppId(cfgA)
            String sonarA = BuildUtils.resolveSonarProjectKey(cfgA)
            List<String> niqA = BuildUtils.resolveNexusIqApplications(cfgA)

            for (int j = i + 1; j < projectNames.size(); j++) {
                def nameB = projectNames[j]
                Map cfgB = (state.projectsAllCfg[nameB] ?: [:]) as Map
                String repoB = BuildUtils.normalizeRepositoryUrl(cfgB.scm)
                boolean diffRepo = !repoA.isEmpty() && !repoB.isEmpty() && !repoA.equalsIgnoreCase(repoB)
                if (diffRepo) {
                    String sastB = BuildUtils.resolveAppId(cfgB)
                    if (sastA && sastB && sastA.equalsIgnoreCase(sastB)) {
                        script.error "[INIT] Services '${nameA}' and '${nameB}' belong to different Bitbucket repositories ('${repoA}' vs '${repoB}') and cannot share AppScan application ID '${sastA}'"
                    }
                    String sonarB = BuildUtils.resolveSonarProjectKey(cfgB)
                    if (sonarA && sonarB && sonarA.equalsIgnoreCase(sonarB)) {
                        script.error "[INIT] Services '${nameA}' and '${nameB}' belong to different Bitbucket repositories ('${repoA}' vs '${repoB}') and cannot share SonarQube project key '${sonarA}'"
                    }
                    List<String> niqB = BuildUtils.resolveNexusIqApplications(cfgB)
                    for (String appA : niqA) {
                        for (String appB : niqB) {
                            if (appA.equalsIgnoreCase(appB)) {
                                script.error "[INIT] Services '${nameA}' and '${nameB}' belong to different Bitbucket repositories ('${repoA}' vs '${repoB}') and cannot share Nexus IQ application '${appA}'"
                            }
                        }
                    }
                }
            }
        }
    }

    private void overlayRunState(Map projects, String job) {
        String file = BuildUtils.runStateFile()
        if (!script.fileExists(file)) {
            script.error "[INIT] The last successful build of ${job} has no ${file}: it was built by a library release that archived config.yaml instead; run ${job} once with this release"
        }
        def copied = script.readYaml(file: file)
        String problem = overlay(projects, ((copied instanceof Map ? copied.projects : null) ?: [:]) as Map, job)
        if (problem) script.error "[INIT] ${problem}"
    }

    @NonCPS
    private String overlay(Map projects, Map copied, String job) {
        List paths = [['deploy', 'openshift', 'rd', 'buildTag'], ['deploy', 'openshift', 'rd', 'internalDockerUrl'],
                      ['delivery', 'buildTagAndroid'], ['delivery', 'buildTagIOS']]
        for (def name : projects.keySet()) {
            if (!(copied[name] instanceof Map)) {
                return "Security pipeline ${job} builds ${copied.keySet().join(', ')}, this run builds ${name}".toString()
            }
            List own = BuildUtils.databaseBlock(projects[name] as Map) ? paths + [['delivery']] : paths
            for (def p : own) {
                List path = p as List
                def value = copied[name]
                for (def step : path) value = value instanceof Map ? (value as Map)[step] : null
                if (!(value instanceof String)) continue
                if (!((value as String) ==~ /[A-Za-z0-9._:\/@+-]{1,512}/)) {
                    return "${BuildUtils.runStateFile()} of ${job} holds an invalid ${path.join('.')} for ${name}: a run-time tag has 1 to 512 letters, digits and . _ : / @ + -".toString()
                }
                Map target = projects[name] as Map
                for (int i = 0; i < path.size() - 1; i++) {
                    if (!(target[path[i]] instanceof Map)) target[path[i]] = [:]
                    target = target[path[i]] as Map
                }
                target[path[path.size() - 1]] = value
            }
        }
        return ''
    }

    @NonCPS
    private List withoutNexusIqScan(List names) {
        return names.findAll { name ->
            if (BuildUtils.databaseBlock(state.projectsAllCfg[name] as Map)) return false
            Map niq = (state.projectsAllCfg[name]?.tools?.nexusIq ?: [:]) as Map
            def app = niq.application
            Map apps = app instanceof Map ? app as Map : (app ? [(app): niq] : [:])
            !apps || apps.values().any { !(it instanceof Map) || !(it as Map).scanPatterns }
        }
    }

    @NonCPS
    private Map subset(Map projects, List names) {
        return names ? projects.findAll { k, v -> names.contains(k) } : projects
    }

    @NonCPS
    private Map loadedProjects() {
        Map projects = [:]
        projects.putAll((repository.projects ?: [:]) as Map)
        return projects
    }

    void readCommitMetadata() {
        state.commitTime = System.currentTimeMillis()
        try {
            String raw = script.sh(returnStdout: true, label: 'Read the commit under test',
                    script: "git log -1 --format='%ct|%H|%ae' 2>/dev/null || true").trim()
            List parts = raw ? (raw.split(/\|/) as List) : []
            if (parts.size() >= 3 && ((parts[0] as String) ==~ /\d+/)) {
                state.commitTime   = ((parts[0] as String) as long) * 1000L
                state.commitSha    = (parts[1] as String)
                state.commitAuthor = (parts[2] as String)
                script.echo "[INIT] Commit under test: ${state.commitSha.take(8)} by ${state.commitAuthor}"
            } else {
                script.echo '[INIT] Commit metadata unavailable - the lead time is measured from the start of the build'
            }
        } catch (Exception e) {
            if (e.getClass().getName().endsWith('FlowInterruptedException')) throw e
            script.echo "[INIT] Commit metadata could not be read (${e.message}) - the lead time is measured from the start of the build"
        }
    }

    List<String> resolveProjectNames() {
        List<String> requested = requestedProjectNames()
        if (requested) return requested
        List keys = loadedProjects().keySet().toList()
        if (keys) script.echo "[INIT] PROJECT_NAMES not set - auto-detected from ${state.configFile}: ${keys.join(', ')}"
        return keys
    }

    void switchProject(String projectName) {
        if (!state.projectsAllCfg.containsKey(projectName)) {
            script.error "[SWITCH] Project '${projectName}' not loaded."
        }
        state.cfg = state.projectsAllCfg[projectName]
        state.currentProjectName = projectName
        script.env.CURRENT_PROJECT_NAME = projectName
        script.env.APPSCAN_SCAN_NAME = BuildUtils.scanName(state.cfg.tools?.sonar?.projectName ?: projectName)
    }

    List<String> switchProject(String projectName, PipelineState branch) {
        if (!state.projectsAllCfg.containsKey(projectName)) {
            script.error "[SWITCH] Project '${projectName}' not loaded."
        }
        branch.cfg = state.projectsAllCfg[projectName]
        branch.currentProjectName = projectName
        return ["CURRENT_PROJECT_NAME=${projectName}".toString(),
                "APPSCAN_SCAN_NAME=${BuildUtils.scanName(branch.cfg.tools?.sonar?.projectName ?: projectName)}".toString()]
    }

    void refreshAutoResolvedConfig(String projectName, String targetDir = '') {
        Map projects = loadedProjects()
        Map rawProj = (projects[projectName] ?: state.projectsAllCfg[projectName] ?: [:]) as Map
        Map current = (state.projectsAllCfg[projectName] ?: [:]) as Map
        if (targetDir && (!current.sourceDir || current.sourceDir == '.')) {
            current = [:] + current + [sourceDir: targetDir]
        }
        Map updated = sqlOrLiquibase(projectName, rawProj, autoResolver.resolve(current, projectName, rawProj))
        recordAutoResolved(projectName, current, updated)
        state.projectsAllCfg[projectName] = updated
        if (state.currentProjectName == projectName) state.cfg = updated
    }

    private Map sqlOrLiquibase(String projectName, Map rawProj, Map resolved) {
        if (!BuildUtils.sqlSources(resolved)) return resolved
        Map fallback = sqlFallback(rawProj, resolved)
        if (!fallback) return resolved
        String tool = ((rawProj?.buildTool ?: resolved.buildTool) ?: 'sql') as String
        String changelog = (fallback.changelog ?: '') as String
        Map raw = [:] + (rawProj ?: [:]) + [buildTool: 'liquibase']
        if (changelog) raw.database = (rawProj?.database instanceof Map ? [:] + (rawProj.database as Map) : [:]) + [changelogFile: changelog]
        if (resolved.buildToolAutoSetup == true && raw.buildToolAutoSetup == null && !raw.javaPath) raw.buildToolAutoSetup = true
        String using = changelog ? " with database.changelogFile ${changelog}".toString() : ''
        String setting = changelog ? " and database.changelogFile: ${changelog}".toString() : ''
        script.echo "[INIT] [WARN] ${projectName}: buildTool ${tool} is for SQL and PL/SQL files without a Liquibase changelog, but ${fallback.reason}: the service runs as buildTool liquibase${using} - set buildTool: liquibase${setting} in ${state.configFile}"
        return autoResolver.resolve(SettingsAdvisor.copy(deepMerge(state.cfgDefaults, raw)), projectName, raw)
    }

    private Map sqlFallback(Map rawProj, Map cfg) {
        Map db = cfg.database instanceof Map ? (cfg.database as Map) : [:]
        if (((db.changelogFile ?: '') as String).trim()) return [reason: 'database.changelogFile is set']
        Map build = rawProj?.build instanceof Map ? (rawProj.build as Map) : [:]
        if (build.liquibase) return [reason: 'build.liquibase is set']
        Map tests = rawProj?.tests instanceof Map ? (rawProj.tests as Map) : [:]
        Map unitTests = tests.unitTests instanceof Map ? (tests.unitTests as Map) : [:]
        if (unitTests.liquibase) return [reason: 'tests.unitTests.liquibase is set']
        Map rawDb = rawProj?.database instanceof Map ? (rawProj.database as Map) : [:]
        String root = DatabaseSettings.join(((cfg.sourceDir ?: '.') as String), ((rawDb.searchPath ?: '.') as String))
        String found = autoResolver.liquibaseChangelogIn(root)
        if (!found) return [:]
        return [reason: "the repository has the Liquibase changelog ${DatabaseSettings.join(root, found)}".toString(), changelog: found]
    }

    private void recordAutoResolved(String projectName, Map before, Map after) {
        List<Map> found = RepoStackAutoResolver.changes(before, after, state.cfgDefaults)
        Map<String, Map> byField = [:]
        for (def r : ((state.projectsAutoResolved[projectName] ?: []) as List<Map>) + found) byField[r.field as String] = r as Map
        state.projectsAutoResolved[projectName] = byField.values() as List
        for (Map r : found) script.echo "[INIT] Auto-resolved for ${projectName}: ${r.field} = ${r.value} (${r.reason})"
    }

    private void warnIgnoredAppScanKey(String projectName, Map rawProj) {
        List ignored = ignoredAppScanKeySettings(rawProj)
        if (!ignored) return
        script.echo "[WARN] ${projectName}: ${ignored.join(', ')} in ${state.settingsPlace()} ignored - the AppScan on Cloud API key of the functional user is read only from asoc.keyId and asoc.token of resources/${BuildUtils.defaultsResource()} of the library; a service sets only its application ID (appId)"
    }

    @NonCPS
    static List ignoredAppScanKeySettings(Map rawProj) {
        List found = []
        for (String block : ['asoc', 'sast', 'dast']) {
            def section = rawProj?.get(block)
            if (!(section instanceof Map)) continue
            for (String key : ['keyId', 'token', 'credentialsId']) {
                def value = (section as Map).get(key)
                if (value != null && value.toString().trim()) found << "${block}.${key}".toString()
            }
        }
        return found
    }

    void applyPolicy() {
        state.policyLimits = [
                sast: limits(state.cfgDefaults.sast),
                sca : limits(state.cfgDefaults.sca),
                dast: limits(state.cfgDefaults.dast),
                niq : limits(state.cfgDefaults.tools?.nexusIq)
        ]
        state.coverage.minRequired = (state.cfgDefaults.coverage?.minLine ?: 60) as int
        logPolicy()
    }

    private void logPolicy() {
        script.echo "[POLICY] Library security policy (resources/${BuildUtils.defaultsResource()}), projects cannot change it:"
        ['sast', 'sca', 'niq', 'dast'].each { key ->
            def limit = state.policyLimits[key] ?: [:]
            script.echo "[POLICY]   ${key.toUpperCase()}: critical<=${limit.maxCritical} high<=${limit.maxHigh} medium<=${limit.maxMedium}"
        }
        script.echo "[POLICY]   Coverage: line coverage >= ${state.coverage.minRequired}%"
        script.echo "[POLICY] A violation marks the stage unstable, the build continues, the Nexus release and the QC deployment stay blocked."
    }

    private Map limits(def cfg) {
        return [
                maxCritical: (cfg?.maxCritical ?: 0) as int,
                maxHigh    : (cfg?.maxHigh ?: 0) as int,
                maxMedium  : (cfg?.maxMedium ?: 0) as int
        ]
    }

    private Map deepMerge(Map base, Map override) {
        def result = [:]
        result.putAll(base)
        override?.each { k, v ->
            result[k] = (v instanceof Map && result[k] instanceof Map)
                    ? deepMerge(result[k] as Map, v as Map) : v
        }
        return result
    }
}
