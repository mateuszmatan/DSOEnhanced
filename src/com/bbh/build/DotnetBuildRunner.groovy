package com.bbh.build

import com.bbh.core.OsHelper
import com.bbh.utils.BuildUtils
import com.cloudbees.groovy.cps.NonCPS

class DotnetBuildRunner implements Serializable {

    private final def                   script
    private final OsHelper              os
    private final Map                   stateCfg
    private final DotnetProjectResolver resolver
    private final DotnetToolLocator     locator

    DotnetBuildRunner(def script, OsHelper os, Map stateCfg = [:]) {
        this.script   = script
        this.os       = os
        this.stateCfg = stateCfg ?: [:]
        this.resolver = new DotnetProjectResolver(script, os, this.stateCfg)
        this.locator  = new DotnetToolLocator(script, os, this.stateCfg)
    }

    void build(Map overrideCfg = null, String tool = 'dotnet') {
        Map baseCfg = DotnetBuildRunner.toolCfg(stateCfg.build as Map, tool)
        Map cfg = overrideCfg ? ([:] + baseCfg + overrideCfg) : baseCfg
        String mode = resolveMode(cfg, baseCfg, tool)
        List commands = BuildUtils.normalizeTokens(cfg.commands ?: cfg.tasks ?: cfg.goals)
        withToolEnvironment(cfg, baseCfg) {
            if (commands) {
                runCustomCommands(commands, cfg, 'Build')
                return
            }
            String target = resolver.resolveTarget(cfg, baseCfg, false)
            String configName = ((cfg.configuration ?: baseCfg.configuration ?: 'Release') as String).trim()
            if (mode == 'cake') {
                runCake(cfg, baseCfg, configName, 'Build')
            } else if (mode == 'nuke') {
                runNuke(cfg, baseCfg, configName, 'Compile')
            } else if (mode == 'dotnet') {
                runDotnetBuild(cfg, baseCfg, target, configName)
            } else if (mode == 'hybrid') {
                runHybridBuild(cfg, baseCfg, target, configName)
            } else {
                runMsbuildBuild(cfg, baseCfg, target, configName)
            }
        }
    }

    void test(String tool = 'dotnet') {
        Map buildCfg = DotnetBuildRunner.toolCfg(stateCfg.build as Map, tool)
        Map cfg = DotnetBuildRunner.toolCfg(stateCfg.tests?.unitTests as Map, tool)
        String mode = resolveMode(cfg, buildCfg, tool)
        List commands = BuildUtils.normalizeTokens(cfg.commands ?: cfg.tasks ?: cfg.goals)
        withToolEnvironment(cfg, buildCfg) {
            if (commands) {
                runCustomCommands(commands, cfg, 'Test')
                return
            }
            String target = resolver.resolveTarget(cfg, buildCfg, true)
            String configName = ((cfg.configuration ?: buildCfg.configuration ?: 'Release') as String).trim()
            if (mode == 'cake') {
                runCake(cfg, buildCfg, configName, 'Test')
                return
            }
            if (mode == 'nuke') {
                runNuke(cfg, buildCfg, configName, 'Test')
                return
            }
            String runner = resolveTestRunner(cfg, buildCfg, mode)
            if (runner == 'dotnet') {
                runDotnetTest(cfg, buildCfg, target, configName)
            } else if (runner == 'hybrid') {
                List<String> dlls = resolver.resolveTestAssemblies(cfg, configName)
                if (dlls) runConsoleTestRunner('vstest', cfg, buildCfg, dlls)
                if (resolver.hasSdkStyleProjects() || !dlls) runDotnetTest(cfg, buildCfg, target, configName)
            } else {
                List<String> dlls = resolver.resolveTestAssemblies(cfg, configName)
                if (!dlls) {
                    if (resolver.hasSdkStyleProjects()) {
                        script.echo '[TEST] Test assemblies not configured; running dotnet test for SDK-style project'
                        runDotnetTest(cfg, buildCfg, target, configName)
                        return
                    }
                    script.echo '[TEST] .NET: No test assemblies found (configure tests.unitTests.dotnet.testAssemblies or tests.unitTests.dotnet.commands)'
                    return
                }
                runConsoleTestRunner(runner, cfg, buildCfg, dlls)
            }
        }
    }

    String resolveMode(Map cfg, Map buildCfg, String tool) {
        return resolver.resolveMode(cfg, buildCfg, tool)
    }

    String autoDetectMode(Map cfg, Map buildCfg, String tool) {
        return resolver.autoDetectMode(cfg, buildCfg, tool)
    }

    String resolveTestRunner(Map cfg, Map buildCfg, String mode) {
        return resolver.resolveTestRunner(cfg, buildCfg, mode)
    }

    String resolveCoverageTool(Map cfg, Map buildCfg, String runner) {
        return resolver.resolveCoverageTool(cfg, buildCfg, runner)
    }

    String tool(String name, Map cfg, Map buildCfg) {
        return locator.executable(name, cfg, buildCfg)
    }

    boolean toolMissing(String name, Map cfg, Map buildCfg) {
        return locator.missing(name, cfg, buildCfg)
    }

    def withTools(Map cfg, String tool, Closure body) {
        return withToolEnvironment(cfg ?: [:], DotnetBuildRunner.toolCfg(stateCfg.build as Map, tool), body)
    }

    @NonCPS
    static Map toolCfg(Map parentCfg, String tool) {
        return DotnetProjectResolver.toolCfg(parentCfg, tool)
    }

    @NonCPS
    static String coverletCollector(String covTool) {
        if (covTool == 'coverlet') return 'XPlat Code Coverage;Format=opencover'
        if (covTool == 'cobertura') return 'XPlat Code Coverage'
        return ''
    }

    private void runDotnetBuild(Map cfg, Map baseCfg, String target, String configName) {
        String dotnetExe = locator.executable('dotnet', cfg, baseCfg)
        String nugetConfig = ((cfg.nugetConfig ?: baseCfg.nugetConfig ?: '') as String).trim()
        boolean doRestore = BuildUtils.booleanValue(cfg.restore != null ? cfg.restore : baseCfg.restore, true)
        if (doRestore) {
            List restoreTokens = [dotnetExe, 'restore']
            if (target) restoreTokens << target
            if (nugetConfig) restoreTokens.addAll(['--configfile', nugetConfig])
            restoreTokens.addAll(BuildUtils.normalizeTokens(cfg.restoreFlags ?: baseCfg.restoreFlags))
            execCommand(formatCommand(restoreTokens), 'dotnet restore')
        }
        List buildTokens = [dotnetExe, 'build']
        if (target) buildTokens << target
        buildTokens.addAll(['--configuration', configName])
        if (doRestore) buildTokens << '--no-restore'
        buildTokens.addAll(BuildUtils.normalizeTokens(cfg.flags))
        execCommand(formatCommand(buildTokens), 'dotnet build')

        if (BuildUtils.booleanValue(cfg.pack != null ? cfg.pack : baseCfg.pack, false)) {
            List packTokens = [dotnetExe, 'pack']
            if (target) packTokens << target
            packTokens.addAll(['--configuration', configName, '--no-build'])
            execCommand(formatCommand(packTokens), 'dotnet pack')
        }
        if (BuildUtils.booleanValue(cfg.publish != null ? cfg.publish : baseCfg.publish, false)) {
            List pubTokens = [dotnetExe, 'publish']
            if (target) pubTokens << target
            pubTokens.addAll(['--configuration', configName, '--no-build'])
            String publishDir = ((cfg.publishDir ?: baseCfg.publishDir ?: '') as String).trim()
            if (publishDir) pubTokens.addAll(['-o', publishDir])
            execCommand(formatCommand(pubTokens), 'dotnet publish')
        }
    }

    private void runHybridBuild(Map cfg, Map baseCfg, String target, String configName) {
        boolean doRestore = BuildUtils.booleanValue(cfg.restore != null ? cfg.restore : baseCfg.restore, true)
        if (doRestore && resolver.hasSdkStyleProjects()) {
            String dotnetExe = locator.executable('dotnet', cfg, baseCfg)
            List restoreTokens = [dotnetExe, 'restore']
            if (target) restoreTokens << target
            String nugetConfig = ((cfg.nugetConfig ?: baseCfg.nugetConfig ?: '') as String).trim()
            if (nugetConfig) restoreTokens.addAll(['--configfile', nugetConfig])
            execCommand(formatCommand(restoreTokens), 'dotnet restore')
        }
        runMsbuildBuild(cfg, baseCfg, target, configName)
    }

    private void runMsbuildBuild(Map cfg, Map baseCfg, String target, String configName) {
        String msbuildExe = locator.executable('msbuild', cfg, baseCfg)
        String nugetConfig = ((cfg.nugetConfig ?: baseCfg.nugetConfig ?: '') as String).trim()
        boolean doRestore = BuildUtils.booleanValue(cfg.restore != null ? cfg.restore : baseCfg.restore, true)
        boolean useMsbuildRestore = BuildUtils.booleanValue(cfg.useMsbuildRestore != null ? cfg.useMsbuildRestore : baseCfg.useMsbuildRestore, false)
        boolean restoreSwitch = false

        if (doRestore && !useMsbuildRestore && resolver.shouldRunNugetRestore(target)) {
            if (os.isWindows() && locator.missing('nuget', cfg, baseCfg)) {
                script.echo "[BUILD] nuget.exe was not found on this agent - MSBuild restores the packages (/restore /p:RestorePackagesConfig=true). Set build.dotnet.nugetPath or tools.dotnet.nugetPath to use nuget.exe."
                restoreSwitch = true
            } else {
                List restoreTokens = [locator.executable('nuget', cfg, baseCfg), 'restore']
                if (target) restoreTokens << target
                if (nugetConfig) restoreTokens.addAll(['-ConfigFile', nugetConfig])
                restoreTokens << '-NonInteractive'
                restoreTokens.addAll(BuildUtils.normalizeTokens(cfg.restoreFlags ?: baseCfg.restoreFlags))
                execCommand(formatCommand(restoreTokens), 'NuGet restore')
            }
        }

        String msbuildTarget = ((cfg.msbuildTarget ?: baseCfg.msbuildTarget ?: '') as String).trim()
        if (!msbuildTarget) {
            boolean rebuild = BuildUtils.booleanValue(cfg.rebuild != null ? cfg.rebuild : baseCfg.rebuild, false)
            String baseTarget = rebuild ? 'Rebuild' : 'Build'
            msbuildTarget = (doRestore && useMsbuildRestore) ? "Restore,${baseTarget}" : baseTarget
        }

        List buildTokens = [msbuildExe]
        if (target) buildTokens << target
        if (restoreSwitch) buildTokens.addAll(['/restore', '/p:RestorePackagesConfig=true'])
        buildTokens.addAll(["/t:${msbuildTarget}", "/p:Configuration=${configName}"])
        String platform = ((cfg.platform ?: baseCfg.platform ?: '') as String).trim()
        if (platform) buildTokens << "/p:Platform=${platform}"
        if (BuildUtils.booleanValue(cfg.publish != null ? cfg.publish : baseCfg.publish, false)) {
            buildTokens << '/p:DeployOnBuild=true'
            String publishDir = ((cfg.publishDir ?: baseCfg.publishDir ?: '') as String).trim()
            if (publishDir) buildTokens << "/p:PublishUrl=${publishDir}"
        }
        buildTokens.addAll(BuildUtils.normalizeTokens(cfg.flags))
        execCommand(formatCommand(buildTokens), "MSBuild ${msbuildTarget}")
    }

    private void runCake(Map cfg, Map baseCfg, String configName, String cakeTarget) {
        String scriptFile = ((cfg.cakeScript ?: baseCfg.cakeScript ?: 'build.cake') as String).trim()
        String target = ((cfg.cakeTarget ?: cakeTarget) as String).trim()
        String dotnetExe = locator.executable('dotnet', cfg, baseCfg)
        List tokens = [dotnetExe, 'cake', scriptFile, "--target=${target}", "--configuration=${configName}"]
        tokens.addAll(BuildUtils.normalizeTokens(cfg.flags))
        execCommand(formatCommand(tokens), "Cake ${target}")
    }

    private void runNuke(Map cfg, Map baseCfg, String configName, String nukeTarget) {
        String target = ((cfg.nukeTarget ?: nukeTarget) as String).trim()
        String exe = os.isWindows() && script.fileExists('build.cmd') ? 'build.cmd' : (!os.isWindows() && script.fileExists('build.sh') ? './build.sh' : 'nuke')
        List tokens = [exe, target, '--configuration', configName]
        tokens.addAll(BuildUtils.normalizeTokens(cfg.flags))
        execCommand(formatCommand(tokens), "NUKE ${target}")
    }

    private void runDotnetTest(Map cfg, Map buildCfg, String target, String configName) {
        String dotnetExe = locator.executable('dotnet', cfg, buildCfg)
        String resultsDir = ((cfg.resultsDirectory ?: 'TestResults') as String).trim()
        String covTool = resolveCoverageTool(cfg, buildCfg, 'dotnet')
        List args = ['test']
        if (target) args << target
        args.addAll(['--configuration', configName, '--logger', 'trx;LogFileName=test-results.trx', '--results-directory', resultsDir])
        String collector = DotnetBuildRunner.coverletCollector(covTool)
        if (collector) args.addAll(['--collect', collector])
        args.addAll(BuildUtils.normalizeTokens(cfg.flags))
        if (covTool == 'opencover' && os.isWindows()) {
            wrapWithOpenCover(dotnetExe, args, cfg, buildCfg)
            return
        }
        if (covTool == 'dotcover') {
            wrapWithDotCover(dotnetExe, args, cfg, buildCfg)
            return
        }
        execCommand(formatCommand([dotnetExe] + args), 'dotnet test')
    }

    private void runConsoleTestRunner(String runner, Map cfg, Map buildCfg, List<String> assemblies) {
        String resultsDir = ((cfg.resultsDirectory ?: 'TestResults') as String).trim()
        String exe
        List args
        String label
        if (runner == 'mstest') {
            exe = locator.executable('mstest', cfg, buildCfg)
            args = assemblies.collect { "/testcontainer:${it}".toString() } + ["/resultsfile:${resultsDir}/test-results.trx".toString()]
            label = 'MSTest unit tests'
        } else if (runner == 'nunit') {
            exe = locator.executable('nunit', cfg, buildCfg)
            args = assemblies + ["--result=${resultsDir}/test-results.xml".toString()]
            label = 'NUnit unit tests'
        } else if (runner == 'xunit') {
            exe = locator.executable('xunit', cfg, buildCfg)
            args = assemblies + ['-xml', "${resultsDir}/test-results.xml".toString()]
            label = 'xUnit unit tests'
        } else {
            exe = locator.executable('vstest', cfg, buildCfg)
            args = assemblies + ['/Logger:trx;LogFileName=test-results.trx', "/ResultsDirectory:${resultsDir}".toString()]
            label = 'VSTest unit tests'
        }
        args.addAll(BuildUtils.normalizeTokens(cfg.flags))
        String covTool = resolveCoverageTool(cfg, buildCfg, runner)
        if (covTool == 'opencover' && os.isWindows()) {
            wrapWithOpenCover(exe, args, cfg, buildCfg)
            return
        }
        if (covTool == 'dotcover') {
            wrapWithDotCover(exe, args, cfg, buildCfg)
            return
        }
        String collector = DotnetBuildRunner.coverletCollector(covTool)
        if (collector && runner == 'vstest') args << "/Collect:${collector}".toString()
        execCommand(formatCommand([exe] + args), label)
    }

    private void wrapWithOpenCover(String targetExe, List targetArgsList, Map cfg, Map buildCfg) {
        String openCoverExe = locator.executable('opencover', cfg, buildCfg)
        String targetArgs = targetArgsList.collect { BuildUtils.cmdQuoteIfNeeded(it as String) }.join(' ')
        String coverOut = ((cfg.opencoverOutput ?: 'coverage.opencover.xml') as String).trim()
        List ocTokens = [openCoverExe, '-register:user', "-target:${targetExe}", "-targetargs:${targetArgs}", "-output:${coverOut}"]
        ocTokens.addAll(BuildUtils.normalizeTokens(cfg.opencoverFlags))
        execCommand(formatCommand(ocTokens), 'VSTest + OpenCover')
    }

    private void wrapWithDotCover(String targetExe, List targetArgsList, Map cfg, Map buildCfg) {
        String dotCoverExe = locator.executable('dotcover', cfg, buildCfg)
        String targetArgs = targetArgsList.collect { BuildUtils.cmdQuoteIfNeeded(it as String) }.join(' ')
        String coverOut = ((cfg.dotcoverOutput ?: cfg.opencoverOutput ?: 'coverage.opencover.xml') as String).trim()
        List dcTokens = [dotCoverExe, 'cover', "/TargetExecutable=${targetExe}", "/TargetArguments=${targetArgs}", "/Output=${coverOut}", '/ReportType=DetailedXML']
        dcTokens.addAll(BuildUtils.normalizeTokens(cfg.dotcoverFlags))
        execCommand(formatCommand(dcTokens), 'dotCover unit tests')
    }

    private void runCustomCommands(List commands, Map cfg, String phase) {
        String label = (cfg.label ?: ".NET ${phase}: ${commands.join(' ')}") as String
        String joined = commands.join(' ')
        if (commands.size() > 1 && commands.every { !(it.toString().contains(' ')) }) {
            execCommand(joined, label)
            return
        }
        for (def c : commands) {
            String cmdText = c.toString().trim()
            if (cmdText) execCommand(cmdText, label)
        }
    }

    private def withToolEnvironment(Map cfg, Map baseCfg, Closure body) {
        List<String> extraEnv = []
        List<String> pathParts = []
        String sep = os.isWindows() ? ';' : ':'
        String pathJoiner = os.isWindows() ? '\\' : '/'

        for (String toolNameKey : ['msbuildInstallationName', 'dotnetInstallationName', 'installationName']) {
            String inst = ((cfg?.get(toolNameKey) ?: baseCfg?.get(toolNameKey) ?: '') as String).trim()
            if (inst) {
                String toolHome = (script.tool(name: inst) ?: '') as String
                if (toolHome) {
                    locator.useInstallations()
                    pathParts << toolHome
                    pathParts << "${toolHome}${pathJoiner}bin".toString()
                }
            }
        }
        for (Map found : locator.onPath(cfg, baseCfg)) {
            String dirPart = (found.dir ?: '') as String
            if (dirPart && !pathParts.contains(dirPart)) pathParts.add(0, dirPart)
            if (found.tool == 'dotnet' && found.root) extraEnv << "DOTNET_ROOT=${found.root}".toString()
        }
        String currentPath = (script.env.PATH ?: '') as String
        List<String> onPath = currentPath.tokenize(sep)
        pathParts = pathParts.findAll { String part -> !onPath.contains(part) }
        if (pathParts) {
            extraEnv << ("PATH=${pathParts.join(sep)}${currentPath ? sep + currentPath : ''}").toString()
        }
        if (baseCfg?.env instanceof Map) {
            baseCfg.env.each { k, v -> extraEnv << "${k}=${v}".toString() }
        }
        if (cfg?.env instanceof Map) {
            cfg.env.each { k, v -> extraEnv << "${k}=${v}".toString() }
        }

        String workDir = ((cfg?.dir ?: baseCfg?.dir ?: '') as String).trim()
        Closure invoke = {
            if (!extraEnv) return body()
            return script.withEnv(extraEnv) { body() }
        }
        return workDir ? script.dir(workDir) { invoke() } : invoke()
    }

    private void execCommand(String cmd, String label) {
        script.echo "Execute .NET Command: ${cmd}"
        if (os.isWindows()) {
            script.bat(label: label, script: cmd)
        } else {
            BuildUtils.execSh(script, cmd, label, false)
        }
    }

    private String formatCommand(List tokens) {
        List nonEmpty = tokens.findAll { (it ?: '').toString().trim() }
        return os.isWindows()
                ? nonEmpty.collect { BuildUtils.cmdQuoteIfNeeded(it.toString()) }.join(' ')
                : nonEmpty.collect { BuildUtils.shellQuoteIfNeeded(it.toString()) }.join(' ')
    }
}
