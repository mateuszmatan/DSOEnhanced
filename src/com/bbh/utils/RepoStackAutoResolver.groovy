package com.bbh.utils

import com.cloudbees.groovy.cps.NonCPS

class RepoStackAutoResolver implements Serializable {

    @NonCPS
    static List<String> flagKeys() {
        return ['autoresolveParameters', 'autoresolve parameters', 'autoResolveParameters', 'autoresolve', 'autoResolve']
    }

    @NonCPS
    static List<String> nodeDirs() {
        return ['frontend', 'web', 'client', 'ui', 'webapp', 'src/main/frontend', 'src/main/webapp']
    }

    @NonCPS
    static List<String> changelogs() {
        return ['changelog.xml', 'changelog.yaml', 'changelog.yml', 'changelog.json', 'changelog.sql',
                'db/changelog.xml', 'db/changelog.yaml', 'db/changelog.sql', 'db/changelog/db.changelog-master.xml',
                'db/changelog/db.changelog-master.yaml', 'sql/changelog.xml', 'sql/changelog.sql', 'liquibase/changelog.xml',
                'src/main/resources/db/changelog/db.changelog-master.xml',
                'src/main/resources/db/changelog/db.changelog-master.yaml', 'src/main/resources/changelog.xml']
    }

    private final def script
    private boolean ownRepository = false
    private boolean quiet = false

    RepoStackAutoResolver(def script) {
        this.script = script
    }

    @NonCPS
    static boolean enabled(Map own, Map defaults) {
        for (String key : flagKeys()) {
            if (own != null && own.containsKey(key)) return BuildUtils.booleanValue(own[key], true)
        }
        for (String key : flagKeys()) {
            if (defaults != null && defaults.containsKey(key)) return BuildUtils.booleanValue(defaults[key], true)
        }
        return true
    }

    @NonCPS
    static boolean has(Map source, String path) {
        def node = source
        for (String part : path.tokenize('.')) {
            if (!(node instanceof Map) || !(node as Map).containsKey(part)) return false
            node = (node as Map)[part]
        }
        if (node == null) return false
        if (node instanceof CharSequence) return node.toString().trim() as boolean
        if (node instanceof Collection || node instanceof Map) return !node.isEmpty()
        return true
    }

    @NonCPS
    static def valueAt(Map source, String path) {
        def node = source
        for (String part : path.tokenize('.')) {
            if (!(node instanceof Map)) return null
            node = (node as Map)[part]
        }
        return node
    }

    @NonCPS
    static void put(Map cfg, String path, def value) {
        List<String> parts = path.tokenize('.')
        Map node = cfg
        for (int i = 0; i < parts.size() - 1; i++) {
            def child = node[parts[i]]
            Map copy = child instanceof Map ? [:] + (child as Map) : [:]
            node[parts[i]] = copy
            node = copy
        }
        node[parts[parts.size() - 1]] = value
    }

    @NonCPS
    static String nodeEngine(String packageJson) {
        def block = packageJson =~ /(?s)"engines"\s*:\s*\{([^}]*)\}/
        if (!block.find()) return ''
        def node = block.group(1) =~ /"node"\s*:\s*"([^"]+)"/
        if (!node.find()) return ''
        def major = node.group(1) =~ /(\d+)/
        return major.find() ? major.group(1) : ''
    }

    @NonCPS
    static List<String> nexusIqPatterns(String tool, boolean node, String nodeDir) {
        List<String> patterns = []
        if (tool == 'maven') patterns << '**/target/*.jar'
        if (tool == 'gradle') patterns << '**/build/libs/*.jar'
        if (tool == 'flutter') patterns << 'pubspec.lock'
        if (tool in ['npm', 'node']) patterns << 'package-lock.json'
        if (BuildUtils.isDotnetTool(tool)) patterns.addAll(['**/bin/Release/**/*.dll', '**/obj/project.assets.json'])
        if (node && !(tool in ['npm', 'node'])) patterns << (nodeDir && nodeDir != '.' ? "${nodeDir}/package-lock.json".toString() : 'package-lock.json')
        return patterns
    }

    Map resolve(Map currentCfg, String serviceName = '') {
        Map cfg = currentCfg != null ? [:] + currentCfg : [:]
        def flag = cfg.get('autoresolve parameters')
        if (flag == null) flag = cfg.autoresolveParameters
        if (flag == null) flag = cfg.autoresolve
        if (flag == null) flag = cfg.autoResolve
        if (flag == null) flag = cfg.autoResolveParameters
        boolean enabled = BuildUtils.booleanValue(flag != null ? flag : true, true)
        if (!enabled) return cfg

        resolveBuildToolDirect(cfg)
        resolveDotnet(cfg, (cfg.buildTool ?: '') as String, '', [])
        resolveNodeStage0(cfg)
        resolveDeployTarget(cfg, serviceName)
        resolveLiquibaseDirect(cfg)
        resolveSqlSearchPath(cfg, baseDir(cfg), [])
        resolveFlutterDirect(cfg)
        resolveSonarDirect(cfg, serviceName)

        return cfg
    }

    private void resolveBuildToolDirect(Map cfg) {
        String existing = ((cfg.buildTool ?: '') as String).trim()
        if (existing) {
            if (BuildUtils.sqlSources(cfg)) {
                existing = 'sql'
                cfg.buildTool = existing
            }
            checkJdkAutoSetup(cfg, existing)
            return
        }
        if (script.fileExists('pubspec.yaml')) {
            cfg.buildTool = 'flutter'
            return
        }
        if (script.fileExists('pom.xml')) {
            cfg.buildTool = 'maven'
            checkJdkAutoSetup(cfg, 'maven')
            return
        }
        if (script.fileExists('build.gradle') || script.fileExists('build.gradle.kts') || script.fileExists('gradle/wrapper/gradle-wrapper.properties')) {
            cfg.buildTool = 'gradle'
            checkJdkAutoSetup(cfg, 'gradle')
            return
        }
        if (dotnetMarker('')) {
            cfg.buildTool = 'dotnet'
            return
        }
        if (isLiquibasePresent()) {
            if (!BuildUtils.databaseBlock([buildTool: 'liquibase', database: cfg.database])) cfg.buildTool = 'liquibase'
            return
        }
        if (isPipPresent()) {
            cfg.buildTool = 'pip'
            return
        }
        if (script.fileExists('package.json') || script.fileExists('angular.json')) return
        if (BuildUtils.databaseBlock([buildTool: 'liquibase', database: cfg.database]) || changelog(baseDir(cfg))) return
        if (sqlFiles(baseDir(cfg))) {
            cfg.buildTool = 'sql'
            checkJdkAutoSetup(cfg, 'sql')
        }
    }

    private List<String> sqlFiles(String base) {
        List<String> files = []
        String prefix = base ? "${base}/".toString() : ''
        List hits = []
        try { hits = (script.findFiles(glob: "${prefix}**/*".toString()) ?: []) as List } catch (Exception ignored) {}
        for (def hit : hits) {
            String path = ((hit?.path ?: '') as String).replace('\\', '/')
            String rel = prefix && path.startsWith(prefix) ? path.substring(prefix.length()) : path
            if (SqlChangelog.source(rel) && !SqlChangelog.hidden(rel)) files << rel
        }
        return files
    }

    private void resolveSqlSearchPath(Map cfg, String base, List<Map> resolved) {
        if (!BuildUtils.sqlSources(cfg) || base || has(cfg, 'database.searchPath')) return
        List<String> files = sqlFiles('')
        if (!files || files.any { String f -> !f.contains('/') }) return
        List<String> tops = files.collect { String f -> f.substring(0, f.indexOf('/')) }.unique()
        if (tops.size() != 1) return
        put(cfg, 'database.searchPath', tops[0])
        resolved << [field: 'database.searchPath', value: tops[0], reason: 'the one top folder that holds every SQL and PL/SQL file']
    }

    String liquibaseChangelogIn(String root) {
        String prefix = root && root != '.' ? "${root}/".toString() : ''
        for (String f : BuildUtils.liquibaseMarkers()) {
            if (f != 'liquibase.properties' && script.fileExists("${prefix}${f}".toString())) return f
        }
        return ''
    }

    private void checkJdkAutoSetup(Map cfg, String tool) {
        if (cfg.javaPath || cfg.buildToolAutoSetup != null) return
        if (tool == 'sql') {
            cfg.buildToolAutoSetup = true
        } else if (tool == 'maven' && script.fileExists('pom.xml')) {
            String pom = readQuiet('pom.xml')
            if (pom =~ /<java\.version>|<maven\.compiler\.source>|<maven\.compiler\.target>|<release>/) {
                cfg.buildToolAutoSetup = true
            }
        } else if (tool == 'gradle') {
            if (script.fileExists('gradle/wrapper/gradle-wrapper.properties') || script.fileExists('build.gradle') || script.fileExists('build.gradle.kts')) {
                cfg.buildToolAutoSetup = true
            }
        }
    }

    private void resolveNodeStage0(Map cfg) {
        if (BuildUtils.databaseBlock(cfg)) return
        Map build = (cfg.build ?: [:]) as Map
        Map node = (build.node ?: [:]) as Map
        if (node.enabled != null) return
        List<String> dirs = ['.', 'frontend', 'web', 'client', 'ui']
        String foundDir = null
        String foundPkgJson = null
        for (String d : dirs) {
            String p = d == '.' ? 'package.json' : "${d}/package.json"
            if (script.fileExists(p)) {
                foundDir = d
                foundPkgJson = p
                break
            }
        }
        if (foundDir == null) return
        Map newBuild = [:] + build
        Map newNode = [:] + node
        newNode.enabled = true
        if (!newNode.dir) newNode.dir = foundDir
        String pkgContent = readQuiet(foundPkgJson)
        if (pkgContent) {
            String nodeVer = extractNodeEngineVersion(pkgContent)
            if (nodeVer && !newNode.version && !newNode.installationName) {
                newNode.version = nodeVer
            }
            if (pkgContent.contains('"cypress"')) {
                Map tests = [:] + ((cfg.tests ?: [:]) as Map)
                Map unitTests = [:] + ((tests.unitTests ?: [:]) as Map)
                Map nodeTests = [:] + ((unitTests.node ?: [:]) as Map)
                if (nodeTests.cypress == null) {
                    nodeTests.cypress = true
                    unitTests.node = nodeTests
                    tests.unitTests = unitTests
                    cfg.tests = tests
                }
            }
        }
        newBuild.node = newNode
        cfg.build = newBuild
    }

    private String extractNodeEngineVersion(String json) {
        def m = json =~ /"node"\s*:\s*"([^"]+)"/
        if (m.find()) {
            String raw = ((m[0] as List)[1] ?: '') as String
            def num = raw =~ /(\d+)/
            if (num.find()) return ((num[0] as List)[1] ?: '') as String
        }
        return null
    }

    private void resolveDeployTarget(Map cfg, String serviceName) {
        if (BuildUtils.databaseBlock(cfg)) return
        String existing = ((cfg.deployTarget ?: '') as String).trim()
        if (existing) return
        if (script.fileExists('Dockerfile') || script.fileExists('Containerfile') ||
                script.fileExists('openshift') || script.fileExists('k8s') || script.fileExists('helm')) {
            cfg.deployTarget = 'openshift'
            if (!cfg.appName) {
                cfg.appName = serviceName ?: 'app'
            }
        }
    }

    private void resolveLiquibaseDirect(Map cfg) {
        if (cfg.buildTool != 'liquibase' || BuildUtils.databaseBlock(cfg)) return
        String changelog = detectChangelogPath()
        Map build = [:] + ((cfg.build ?: [:]) as Map)
        Map liqBuild = [:] + ((build.liquibase ?: [:]) as Map)
        if (!liqBuild.commands) liqBuild.commands = ['updateSQL']
        if (!liqBuild.flags && changelog) liqBuild.flags = ["--changelog-file=${changelog}"]
        build.liquibase = liqBuild
        cfg.build = build
        Map tests = [:] + ((cfg.tests ?: [:]) as Map)
        Map unitTests = [:] + ((tests.unitTests ?: [:]) as Map)
        Map liqTests = [:] + ((unitTests.liquibase ?: [:]) as Map)
        if (!liqTests.commands) liqTests.commands = ['validate']
        if (!liqTests.flags && changelog) liqTests.flags = ["--changelog-file=${changelog}"]
        unitTests.liquibase = liqTests
        tests.unitTests = unitTests
        cfg.tests = tests
    }

    private String detectChangelogPath() {
        List<String> candidates = [
                'changelog.xml', 'liquibase.properties', 'db/changelog.xml',
                'src/main/resources/changelog.xml', 'src/main/resources/db/changelog/db.changelog-master.xml',
                'db/changelog/db.changelog-master.xml', 'sql/changelog.xml'
        ]
        for (String c : candidates) {
            if (script.fileExists(c)) return c
        }
        return 'src/main/resources/changelog.xml'
    }

    private boolean isLiquibasePresent() {
        return ['liquibase.properties', 'changelog.xml', 'changelog.yaml', 'changelog.yml', 'changelog.json',
                'db/changelog.xml', 'db/changelog/db.changelog-master.xml',
                'src/main/resources/db/changelog/db.changelog-master.xml',
                'src/main/resources/changelog.xml'].any { String f -> script.fileExists(f) }
    }

    private boolean isPipPresent() {
        return ['requirements.txt', 'pyproject.toml', 'setup.py', 'Pipfile'].any { String f -> script.fileExists(f) }
    }

    private void resolveFlutterDirect(Map cfg) {
        if (cfg.buildTool != 'flutter') return
        Map fl = [:] + ((cfg.flutter ?: [:]) as Map)
        if (!fl.platform) fl.platform = 'apk'
        cfg.flutter = fl
    }

    private void resolveSonarDirect(Map cfg, String serviceName) {
        Map tools = [:] + ((cfg.tools ?: [:]) as Map)
        Map sonar = [:] + ((tools.sonar ?: [:]) as Map)
        if (!sonar.projectKey) {
            String pKey = serviceName ?: 'service'
            if (!pKey.startsWith('com.bbh:')) pKey = "com.bbh:${pKey}"
            sonar.projectKey = pKey
        }
        tools.sonar = sonar
        cfg.tools = tools
    }

    Map resolveQuietly(Map defaults, Map own, Map merged, String serviceName, boolean separateRepository = false) {
        quiet = true
        try {
            return resolve(defaults, own, merged, serviceName, separateRepository, true)
        } finally {
            quiet = false
        }
    }

    private void say(String line) {
        if (!quiet) script.echo line
    }

    Map resolve(Map defaults, Map own, Map merged, String serviceName, boolean separateRepository = false, boolean keepQuiet = false) {
        quiet = keepQuiet
        ownRepository = separateRepository
        Map cfg = [:] + ((merged ?: [:]) as Map)
        Map ownCfg = (own ?: [:]) as Map
        List<Map> resolved = []
        if (!enabled(ownCfg, defaults ?: [:])) {
            say "[AUTO] ${serviceName}: autoresolveParameters is false - only the values of ${serviceName} and the library defaults are used"
            return [cfg: cfg, resolved: resolved]
        }

        String base = baseDir(ownCfg)
        String tool = resolveBuildTool(cfg, ownCfg, base, resolved)
        resolveJdk(cfg, ownCfg, tool, resolved)
        resolveBuildCommands(cfg, ownCfg, tool, base, resolved)
        Map node = resolveNode(cfg, ownCfg, tool, base, resolved)
        resolveLiquibase(cfg, ownCfg, tool, base, resolved)
        resolveSqlSearchPath(cfg, base, resolved)
        resolveFlutter(cfg, ownCfg, tool, resolved)
        resolveDotnet(cfg, tool, base, resolved)
        resolveSonar(cfg, ownCfg, serviceName, resolved)
        resolveNexusIq(cfg, ownCfg, tool, node, resolved)
        suggestDeployTarget(ownCfg, base, serviceName)

        if (!BuildUtils.databaseBlock(cfg) || BuildUtils.sqlSources(cfg)) {
            for (Map r : resolved) {
                say "[AUTO] ${serviceName}: ${r.field} = ${r.value} (${r.reason})"
            }
        }
        return [cfg: cfg, resolved: resolved]
    }

    private String baseDir(Map own) {
        String dir = ((own.sourceDir ?: '') as String).trim().replaceAll('/+$', '')
        return (!dir || dir == '.') ? '' : dir
    }

    private String at(String base, String file) {
        return base ? "${base}/${file}".toString() : file
    }

    private boolean exists(String base, String file) {
        if (base && script.fileExists(at(base, file))) return true
        return !(base && ownRepository) && script.fileExists(file)
    }

    private String found(String base, String file) {
        if (base && script.fileExists(at(base, file))) return at(base, file)
        return !(base && ownRepository) && script.fileExists(file) ? file : ''
    }

    private String readQuiet(String path) {
        if (!path) return ''
        try {
            return (script.readFile(path) ?: '') as String
        } catch (Exception e) {
            if (e.getClass().getName().endsWith('FlowInterruptedException')) throw e
            return ''
        }
    }

    private String resolveBuildTool(Map cfg, Map own, String base, List<Map> resolved) {
        String explicit = ((own.buildTool ?: '') as String).trim()
        String tool = ''
        String reason = ''
        if (explicit && !explicit.equalsIgnoreCase('auto')) {
            if (BuildUtils.isValidBuildTool(explicit)) {
                if (!BuildUtils.sqlSources([buildTool: explicit])) return explicit
                if (cfg.buildTool != 'sql') {
                    cfg.buildTool = 'sql'
                    resolved << [field: 'buildTool', value: 'sql', reason: "'${explicit}' is the build tool sql".toString()]
                }
                return 'sql'
            }
            cfg.remove('buildTool')
        }
        if (exists(base, 'pubspec.yaml')) {
            tool = 'flutter'; reason = 'pubspec.yaml found'
        } else if (iosMarker(base)) {
            tool = 'ios'; reason = "${iosMarker(base)} found (iOS)"
        } else if (exists(base, 'pom.xml')) {
            tool = 'maven'; reason = 'pom.xml found'
        } else if (exists(base, 'build.gradle') || exists(base, 'build.gradle.kts') || exists(base, 'settings.gradle') || exists(base, 'settings.gradle.kts') || exists(base, 'gradle/wrapper/gradle-wrapper.properties')) {
            if (exists(base, 'AndroidManifest.xml') || exists(base, 'app/src/main/AndroidManifest.xml')) {
                tool = 'android'; reason = 'Gradle build script and AndroidManifest.xml found (Android)'
            } else {
                tool = 'gradle'; reason = exists(base, 'build.gradle.kts') ? 'build.gradle.kts found (Kotlin DSL)' : 'Gradle build script found'
            }
        } else if (dotnetMarker(base)) {
            tool = 'dotnet'; reason = "${dotnetMarker(base)} found (C# / .NET)"
        } else if (changelog(base)) {
            if (!BuildUtils.databaseBlock(cfg)) {
                tool = 'liquibase'; reason = "Liquibase changelog ${changelog(base)} found"
            }
        } else if (pythonMarker(base)) {
            tool = 'pip'; reason = "${pythonMarker(base)} found (Python)"
        } else if (exists(base, 'package.json') || exists(base, 'angular.json')) {
            tool = 'npm'; reason = exists(base, 'angular.json') ? 'package.json and angular.json found (Angular)' : 'package.json found (Node.js)'
        } else if (!BuildUtils.databaseBlock([buildTool: 'liquibase', database: cfg.database]) && !BuildUtils.liquibaseMarkers().any { String f -> exists(base, f) } && sqlFiles(base)) {
            tool = 'sql'; reason = 'only SQL and PL/SQL files found, no build file and no Liquibase changelog'
        }
        if (!tool) {
            if (explicit && !explicit.equalsIgnoreCase('auto')) say "[WARN] Invalid buildTool '${explicit}' in configuration. No build file was found, the stages detect the build tool when they run."
            return ((cfg.buildTool ?: '') as String).trim()
        }
        if (explicit && !explicit.equalsIgnoreCase('auto')) {
            say "[WARN] Invalid buildTool '${explicit}' in configuration. Falling back to auto-detected buildTool '${tool}'."
            reason = "${reason}, replaces the invalid buildTool '${explicit}'".toString()
        }
        if (tool != cfg.buildTool) {
            cfg.buildTool = tool
            resolved << [field: 'buildTool', value: tool, reason: reason]
        }
        return tool
    }

    private String pythonMarker(String base) {
        for (String f : ['requirements.txt', 'pyproject.toml', 'setup.py', 'Pipfile']) {
            if (exists(base, f)) return f
        }
        return ''
    }

    private String iosMarker(String base) {
        for (String f : ['Podfile', 'Package.swift']) {
            if (exists(base, f)) return f
        }
        for (String glob : ['*.xcodeproj', '*.xcworkspace']) {
            List hits = []
            try { hits = (script.findFiles(glob: at(base, glob)) ?: []) as List } catch (Exception ignored) {}
            if (hits) return (hits[0].path ?: glob) as String
        }
        return ''
    }

    private String dotnetMarker(String base) {
        for (String f : ['global.json', 'Directory.Packages.props', 'Directory.Build.props', 'packages.config', 'build.cake', '.nuke']) {
            if (exists(base, f)) return f
        }
        for (String glob : ['*.sln', '**/*.sln'] + DotnetOptions.projectGlobs()) {
            List hits = []
            try { hits = (script.findFiles(glob: at(base, glob)) ?: []) as List } catch (Exception ignored) {}
            if (hits) return (hits[0].path ?: glob) as String
        }
        return ''
    }

    private void resolveDotnet(Map cfg, String tool, String base, List<Map> resolved) {
        if (!BuildUtils.isDotnetTool(tool)) return
        String key = tool == 'msbuild' && valueAt(cfg, 'build.msbuild') instanceof Map ? 'msbuild' : 'dotnet'
        def mode = valueAt(cfg, "build.${key}.mode".toString()) ?: valueAt(cfg, "build.${key}.tool".toString())
        if (!DotnetOptions.isAuto(mode) && !DotnetOptions.mode(mode)) {
            fixDotnet(cfg, "build.${key}.mode".toString(), 'auto', "Invalid .NET build mode '${mode}'", resolved)
        }
        def cli = valueAt(cfg, "build.${key}.useDotnetCli".toString())
        if (cli != null && !DotnetOptions.isBoolean(cli)) {
            fixDotnet(cfg, "build.${key}.mode".toString(), 'auto', "Invalid useDotnetCli value '${cli}'", resolved)
            put(cfg, "build.${key}.useDotnetCli".toString(), null)
        }
        def runner = valueAt(cfg, "tests.unitTests.${key}.runner".toString()) ?: valueAt(cfg, "tests.unitTests.${key}.testRunner".toString())
        if (!DotnetOptions.isAuto(runner) && !DotnetOptions.runner(runner)) {
            fixDotnet(cfg, "tests.unitTests.${key}.runner".toString(), 'auto', "Invalid .NET test runner '${runner}'", resolved)
        }
        for (String path : ["build.${key}.coverageTool".toString(), "tests.unitTests.${key}.coverageTool".toString()]) {
            def cov = valueAt(cfg, path)
            if (!DotnetOptions.isAuto(cov) && !DotnetOptions.coverage(cov)) fixDotnet(cfg, path, 'auto', "Invalid .NET coverageTool '${cov}'", resolved)
        }
        if (!valueAt(cfg, 'tests.unitTests')) {
            String path = "tests.unitTests.${key}.runner".toString()
            put(cfg, path, 'auto')
            resolved << [field: path, value: 'auto', reason: 'no tests.unitTests block - the unit tests run with the runner of the build mode']
        }
    }

    private void fixDotnet(Map cfg, String path, String value, String problem, List<Map> resolved) {
        say "[WARN] ${problem} in configuration. Falling back to auto-detected value '${value}'."
        put(cfg, path, value)
        resolved << [field: path, value: value, reason: "${problem} replaced - detected when the build runs".toString()]
    }

    private String changelog(String base) {
        for (String c : changelogs()) {
            String f = found(base, c)
            if (f) return f
        }
        return found(base, 'liquibase.properties')
    }

    private void resolveJdk(Map cfg, Map own, String tool, List<Map> resolved) {
        if (!(tool in ['maven', 'gradle', 'android', 'sql'])) return
        if (has(own, 'javaPath') || own.containsKey('buildToolAutoSetup') || has(cfg, 'javaPath') || cfg.buildToolAutoSetup != null) return
        cfg.buildToolAutoSetup = true
        String how = tool == 'sql' ? 'no javaPath - Liquibase runs with the JDK of the auto setup' : "no javaPath - the JDK${tool in ['gradle', 'android'] ? ' and Gradle' : ' and Maven'} version are read from the build files".toString()
        resolved << [field: 'buildToolAutoSetup', value: true, reason: how]
    }

    private void resolveBuildCommands(Map cfg, Map own, String tool, String base, List<Map> resolved) {
        if (tool == 'gradle') {
            if (!has(own, 'build.gradle.tasks') && !has(cfg, 'build.gradle.tasks')) {
                put(cfg, 'build.gradle.tasks', ['clean', 'assemble'])
                resolved << [field: 'build.gradle.tasks', value: '[clean, assemble]', reason: 'Gradle build without tests']
            }
            if (!has(own, 'tests.unitTests.gradle.tasks') && !has(cfg, 'tests.unitTests.gradle.tasks')) {
                String gradleScript = readQuiet(found(base, 'build.gradle')) + readQuiet(found(base, 'build.gradle.kts'))
                List tasks = gradleScript.contains('jacoco') ? ['test', 'jacocoTestReport'] : ['test']
                put(cfg, 'tests.unitTests.gradle.tasks', tasks)
                resolved << [field: 'tests.unitTests.gradle.tasks', value: "[${tasks.join(', ')}]".toString(), reason: gradleScript.contains('jacoco') ? 'JaCoCo plugin found' : 'Gradle test task']
            }
        } else if (tool == 'maven') {
            if (!has(own, 'build.maven.goals') && !has(cfg, 'build.maven.goals')) {
                put(cfg, 'build.maven.goals', ['clean', 'package'])
                if (!has(cfg, 'build.maven.flags')) put(cfg, 'build.maven.flags', ['-B', '-DskipTests'])
                resolved << [field: 'build.maven.goals', value: '[clean, package] -DskipTests', reason: 'Maven build without tests']
            }
            if (!has(own, 'tests.unitTests.maven.goals') && !has(cfg, 'tests.unitTests.maven.goals')) {
                String pom = readQuiet(found(base, 'pom.xml'))
                List goals = pom.contains('jacoco-maven-plugin') ? ['test', 'jacoco:report'] : ['test']
                put(cfg, 'tests.unitTests.maven.goals', goals)
                resolved << [field: 'tests.unitTests.maven.goals', value: "[${goals.join(', ')}]".toString(), reason: pom.contains('jacoco-maven-plugin') ? 'jacoco-maven-plugin found' : 'Maven test phase']
            }
        }
    }

    private Map resolveNode(Map cfg, Map own, String tool, String base, List<Map> resolved) {
        if (BuildUtils.databaseBlock(cfg)) return [enabled: false]
        String nodeDir = ''
        String packageJson = ''
        if (tool in ['npm', 'node']) {
            packageJson = found(base, 'package.json')
            nodeDir = base ?: '.'
        } else if (tool in ['maven', 'gradle']) {
            for (String d : nodeDirs()) {
                String p = found(base, "${d}/package.json".toString())
                if (p) {
                    packageJson = p
                    nodeDir = p.substring(0, p.length() - '/package.json'.length())
                    break
                }
            }
            if (!packageJson && script.fileExists('package.json')) {
                packageJson = 'package.json'
                nodeDir = '.'
            }
        }
        if (!packageJson) return [enabled: false]
        String content = readQuiet(packageJson)
        String engine = nodeEngine(content)
        if (engine) say "[AUTO] ${packageJson} asks for Node.js ${engine} (engines.node) - build.node.installationName or build.node.nodePath selects it on the agent"
        if (tool in ['maven', 'gradle'] && !has(own, 'build.node.enabled') && valueAt(cfg, 'build.node.enabled') == null) {
            put(cfg, 'build.node.enabled', true)
            resolved << [field: 'build.node.enabled', value: true, reason: "${packageJson} found next to the ${tool == 'maven' ? 'Maven' : 'Gradle'} build (Node.js build first)"]
            if (!has(own, 'build.node.dir') && !has(cfg, 'build.node.dir') && nodeDir != '.') {
                put(cfg, 'build.node.dir', nodeDir)
                resolved << [field: 'build.node.dir', value: nodeDir, reason: 'folder of package.json']
            }
        } else if (tool in ['npm', 'node'] && nodeDir != '.' && !has(own, 'build.node.dir') && !has(cfg, 'build.node.dir')) {
            put(cfg, 'build.node.dir', nodeDir)
            resolved << [field: 'build.node.dir', value: nodeDir, reason: 'folder of package.json']
        }
        boolean cypressConfig = false
        for (String f : ['cypress.config.js', 'cypress.config.ts', 'cypress.config.mjs', 'cypress.config.cjs', 'cypress.json']) {
            if (script.fileExists(nodeDir == '.' ? f : "${nodeDir}/${f}".toString())) cypressConfig = true
        }
        if (cypressConfig && content.contains('"cypress"') && !has(own, 'tests.unitTests.cypress.enabled') && valueAt(cfg, 'tests.unitTests.cypress.enabled') == null) {
            put(cfg, 'tests.unitTests.cypress.enabled', true)
            resolved << [field: 'tests.unitTests.cypress.enabled', value: true, reason: 'cypress in package.json and a Cypress configuration file']
            if (nodeDir != '.' && !has(cfg, 'tests.unitTests.cypress.dir')) put(cfg, 'tests.unitTests.cypress.dir', nodeDir)
        } else if (content.contains('"jest"')) {
            say "[AUTO] ${packageJson} uses Jest - its LCOV report is read by the Unit tests stage"
        }
        return [enabled: true, dir: nodeDir]
    }

    private void resolveLiquibase(Map cfg, Map own, String tool, String base, List<Map> resolved) {
        if (tool != 'liquibase') return
        if (cfg.database instanceof Map || BuildUtils.databaseBlock(cfg)) return
        String file = changelog(base)
        if (!file || file.endsWith('liquibase.properties')) return
        if (!has(own, 'build.liquibase') && !has(cfg, 'build.liquibase.commands') && !has(cfg, 'build.liquibase.flags')) {
            put(cfg, 'build.liquibase.commands', ['validate'])
            put(cfg, 'build.liquibase.flags', ["--changelog-file=${file}".toString()])
            resolved << [field: 'build.liquibase.flags', value: "--changelog-file=${file}".toString(), reason: 'Liquibase changelog found']
        }
        if (!has(own, 'tests.unitTests.liquibase') && !has(cfg, 'tests.unitTests.liquibase.commands')) {
            put(cfg, 'tests.unitTests.liquibase.commands', ['validate'])
            put(cfg, 'tests.unitTests.liquibase.flags', ["--changelog-file=${file}".toString()])
            resolved << [field: 'tests.unitTests.liquibase.commands', value: '[validate]', reason: 'Liquibase changelog found']
        }
    }

    private void resolveFlutter(Map cfg, Map own, String tool, List<Map> resolved) {
        if (tool != 'flutter') return
        if (has(own, 'flutter.platform') || has(cfg, 'flutter.platform')) return
        put(cfg, 'flutter.platform', 'apk')
        resolved << [field: 'flutter.platform', value: 'apk', reason: 'Flutter default platform']
    }

    private void resolveSonar(Map cfg, Map own, String serviceName, List<Map> resolved) {
        if (has(own, 'tools.sonar.projectKey') || has(cfg, 'tools.sonar.projectKey')) return
        String name = ((own.appName ?: serviceName ?: 'service') as String).trim()
        String key = name.startsWith('com.bbh:') ? name : "com.bbh:${name}".toString()
        put(cfg, 'tools.sonar.projectKey', key)
        resolved << [field: 'tools.sonar.projectKey', value: key, reason: 'com.bbh: and the service name']
    }

    private void resolveNexusIq(Map cfg, Map own, String tool, Map node, List<Map> resolved) {
        if (!has(cfg, 'tools.nexusIq.application')) return
        if (has(own, 'tools.nexusIq.scanPatterns') || has(cfg, 'tools.nexusIq.scanPatterns')) return
        if (valueAt(cfg, 'tools.nexusIq.application') instanceof Map) return
        List<String> patterns = nexusIqPatterns(tool, node.enabled as boolean, (node.dir ?: '') as String)
        if (!patterns) return
        put(cfg, 'tools.nexusIq.scanPatterns', patterns)
        resolved << [field: 'tools.nexusIq.scanPatterns', value: "[${patterns.join(', ')}]".toString(), reason: "artifacts of the ${tool} build"]
    }

    private void suggestDeployTarget(Map own, String base, String serviceName) {
        if (BuildUtils.databaseBlock(own)) return
        if (has(own, 'deployTarget')) return
        if (exists(base, 'Dockerfile') || exists(base, 'Containerfile') || exists(base, 'openshift')) {
            say "[AUTO] ${serviceName}: a Dockerfile or OpenShift folder was found - set deployTarget: openshift for the service to deploy to OpenShift (the deploy target is never changed automatically)"
        }
    }
}
