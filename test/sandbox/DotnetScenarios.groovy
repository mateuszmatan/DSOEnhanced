import devsecops.test.FakeScript
import devsecops.test.SandboxHarness

File root = new File(args.length > 0 ? args[0] : '.').canonicalFile
SandboxHarness harness = new SandboxHarness(new File(root, 'src'), new File(root, 'test/sandbox/stub'))

int failures = 0
Closure check = { String name, boolean ok, Object detail ->
    if (ok) {
        println "PASS  ${name}"
    } else {
        failures++
        println "FAIL  ${name}"
        if (detail) println "      ${detail}"
    }
}

String VS = 'C:\\Program Files\\Microsoft Visual Studio\\2022\\BuildTools'
String MSBUILD_DIR = "${VS}\\MSBuild\\Current\\Bin".toString()
String VSTEST_DIR = "${VS}\\Common7\\IDE\\Extensions\\TestPlatform".toString()
String PROBE = '.NET: find the build tools on the agent'

Closure agent = { Map spec ->
    boolean windows = spec.windows == true
    FakeScript sc = new FakeScript(unix: !windows)
    sc.env.vars.putAll([WORKSPACE: windows ? 'C:/ws' : '/ws', NODE_NAME: (spec.node ?: 'agent-1') as String, PATH: windows ? 'C:\\Windows\\system32' : '/usr/bin:/bin'])
    ((spec.env ?: [:]) as Map).each { k, v -> sc.env.vars.put(k as String, v as String) }
    ((spec.files ?: [:]) as Map).each { k, v -> sc.files[k as String] = v as String }
    ((spec.tools ?: []) as List).each { sc.files[it as String] = 'exe' }
    if (spec.found != null) sc.dotnetTools = spec.found as Map
    sc.shHandler = { Map a ->
        String cmd = String.valueOf(a.script ?: '')
        if (cmd.contains('uname')) return 'Linux'
        if (cmd.contains('/api/issues/search')) return '0,0,0,0'
        return a.returnStdout ? '' : (a.returnStatus ? 0 : null)
    }
    sc
}

Closure run = { FakeScript sc, Map cfg, List<String> actions ->
    Map out = [error: '']
    try {
        harness.run {
            def state = harness.type('com.bbh.core.PipelineState').newInstance()
            def os = harness.type('com.bbh.core.OsHelper').newInstance(sc)
            os.detect()
            def policy = harness.type('com.bbh.core.PolicyEngine').newInstance(sc, state, os)
            def build = harness.type('com.bbh.build.BuildService').newInstance(sc, state, os, policy)
            state.currentProjectName = 'orders-api'
            state.cfgDefaults = [sca: [enabled: true, maxCritical: 0, maxHigh: 0, maxMedium: 0], tools: [sonar: [qualityGate: [waitForQualityGate: false]]]]
            state.cfg = cfg
            for (String action : actions) {
                if (action == 'build') build.buildArtifact()
                if (action == 'tests') build.unitTests()
                if (action == 'sonar') harness.type('com.bbh.scanner.SonarService').newInstance(sc, state, os, build).scan()
                if (action == 'push') {
                    state.currentStage = 'snapshot'
                    harness.type('com.bbh.deploy.NexusDeliveryService').newInstance(sc, state, os).pushToNexus('orders-api')
                }
            }
            null
        }
    } catch (Throwable t) {
        out.error = SandboxHarness.rejectionOf(t) ?: t.toString()
    }
    out.calls = sc.calls.collect { it as String }
    out.steps = (out.calls as List<String>).findAll { !it.startsWith('withEnv ') && !it.startsWith('withCredentials ') && !it.startsWith('sh uname ') }
            .collect { it.replaceAll(/\s+/, ' ').trim().replace(' #!/usr/bin/env bash set -euo pipefail ', ' ') }
    out.envs = (out.calls as List<String>).findAll { it.startsWith('withEnv ') }
    out.log = sc.log.collect { it as String }
    out.lookups = sc.probes.count { it == 'dotnetTools' }
    out
}
Closure<Boolean> noBoolean = { Map r -> !(r.steps as List<String>).any { it ==~ /(?s)(bat|sh|powershell)( \[[^\]]*\])? '?(true|false)'? .*/ } }
Closure<List<String>> warns = { Map r -> (r.log as List<String>).findAll { it.startsWith('[WARN]') } }
Closure<List<String>> infos = { Map r -> (r.log as List<String>).findAll { it.startsWith('[INFO]') } }

Map sdkWin = [buildTool: 'dotnet', build: [dotnet: [solution: 'Orders.sln', dotnetPath: 'C:\\Program Files\\dotnet']], tests: [unitTests: [dotnet: [runner: 'auto']]]]
Map folderWin = run(agent(windows: true, files: ['Orders.sln': 'sln', 'Orders.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>'], tools: ['C:\\Program Files\\dotnet\\dotnet.exe']), sdkWin, ['build', 'tests'])
check('Windows, build.dotnet.dotnetPath is the folder of the SDK: restore, build and test run its dotnet.exe, the folder is DOTNET_ROOT and first on PATH, and no command starts with true or false',
        !folderWin.error && noBoolean(folderWin)
                && (folderWin.steps as List<String>).take(3) == ['bat [dotnet restore] "C:\\Program Files\\dotnet\\dotnet.exe" restore Orders.sln',
                                                               'bat [dotnet build] "C:\\Program Files\\dotnet\\dotnet.exe" build Orders.sln --configuration Release --no-restore',
                                                               'bat [dotnet test] "C:\\Program Files\\dotnet\\dotnet.exe" test Orders.sln --configuration Release --logger "trx;LogFileName=test-results.trx" --results-directory TestResults --collect "XPlat Code Coverage;Format=opencover"']
                && (folderWin.envs as List<String>).every { it.contains('DOTNET_ROOT=C:\\Program Files\\dotnet') && it.contains('PATH=C:\\Program Files\\dotnet;') }
                && !warns(folderWin),
        folderWin)

Map classicCfg = [buildTool: 'dotnet',
                  build    : [dotnet: [solution: 'Legacy.sln', msbuildPath: "${MSBUILD_DIR}\\MSBuild.exe".toString(), nugetPath: 'C:\\tools\\nuget']],
                  tests    : [unitTests: [dotnet: [vstestPath: VSTEST_DIR, opencoverPath: 'C:\\tools\\opencover', testAssemblies: ['bin/Legacy.Tests.dll']]]]]
Map classicFiles = ['Legacy.sln': 'sln', 'packages.config': '<packages/>', 'bin/Legacy.Tests.dll': 'dll']
Map classicWin = run(agent(windows: true, files: classicFiles,
        tools: ["${MSBUILD_DIR}\\MSBuild.exe".toString(), 'C:\\tools\\nuget\\nuget.exe', "${VSTEST_DIR}\\vstest.console.exe".toString(), 'C:\\tools\\opencover\\OpenCover.Console.exe']),
        classicCfg, ['build', 'tests'])
check('Windows, classic build: a file for MSBuild.exe, folders for nuget.exe, vstest.console.exe and OpenCover.Console.exe, also a folder named like its tool, give the commands of each tool with its full path',
        !classicWin.error && noBoolean(classicWin) && !warns(classicWin)
                && (classicWin.steps as List<String>) == ['bat [NuGet restore] C:\\tools\\nuget\\nuget.exe restore Legacy.sln -NonInteractive',
                                                         "bat [MSBuild Build] \"${MSBUILD_DIR}\\MSBuild.exe\" Legacy.sln /t:Build /p:Configuration=Release".toString(),
                                                         "bat [VSTest + OpenCover] C:\\tools\\opencover\\OpenCover.Console.exe -register:user \"-target:${VSTEST_DIR}\\vstest.console.exe\" \"-targetargs:bin/Legacy.Tests.dll \\\"/Logger:trx;LogFileName=test-results.trx\\\" /ResultsDirectory:TestResults\" -output:coverage.opencover.xml".toString()],
        classicWin)

Map defaultsCfg = [buildTool: 'dotnet', tools: [dotnet: [msbuildPath: MSBUILD_DIR, nugetPath: 'C:\\tools\\nuget\\nuget.exe']],
                   build    : [dotnet: [solution: 'Legacy.sln', msbuildPath: 'D:\\gone\\MSBuild.exe']]]
Map wrongPath = run(agent(windows: true, files: classicFiles, tools: ["${MSBUILD_DIR}\\MSBuild.exe".toString(), 'C:\\tools\\nuget\\nuget.exe']), defaultsCfg, ['build'])
check('A tool path of the service that is not on the agent falls back to tools.dotnet of the library defaults with a [WARN] line, and a tool the service does not name takes the library default',
        !wrongPath.error
                && (wrongPath.steps as List<String>) == ['bat [NuGet restore] C:\\tools\\nuget\\nuget.exe restore Legacy.sln -NonInteractive',
                                                        "bat [MSBuild Build] \"${MSBUILD_DIR}\\MSBuild.exe\" Legacy.sln /t:Build /p:Configuration=Release".toString()]
                && warns(wrongPath) == ["[WARN] build.dotnet.msbuildPath 'D:\\gone\\MSBuild.exe' was not found on this agent. Falling back to tools.dotnet.msbuildPath '${MSBUILD_DIR}'.".toString()],
        wrongPath)

Map bothWrong = run(agent(windows: true, files: classicFiles, found: [msbuild: "${MSBUILD_DIR}\\MSBuild.exe".toString(), nuget: 'PATH']),
        [buildTool: 'dotnet', tools: [dotnet: [msbuildPath: 'E:\\old']], build: [dotnet: [solution: 'Legacy.sln', msbuildPath: 'D:\\gone\\MSBuild.exe']]], ['build'])
check('When the path of the service and the library default are both wrong, each attempt is logged and MSBuild.exe found by vswhere on the agent is used',
        !bothWrong.error
                && (bothWrong.steps as List<String>) == ['bat [NuGet restore] nuget.exe restore Legacy.sln -NonInteractive',
                                                        "bat [MSBuild Build] \"${MSBUILD_DIR}\\MSBuild.exe\" Legacy.sln /t:Build /p:Configuration=Release".toString()]
                && warns(bothWrong) == ["[WARN] build.dotnet.msbuildPath 'D:\\gone\\MSBuild.exe' was not found on this agent. Falling back to tools.dotnet.msbuildPath 'E:\\old'.",
                                        "[WARN] tools.dotnet.msbuildPath 'E:\\old' was not found on this agent. Falling back to MSBuild.exe of the agent."]
                && (bothWrong.log as List<String>).contains("[BUILD] MSBuild.exe is not on PATH of this agent - using ${MSBUILD_DIR}\\MSBuild.exe".toString())
                && (bothWrong.envs as List<String>).any { it.contains("PATH=${MSBUILD_DIR};".toString()) },
        bothWrong)

Map nothing = run(agent(windows: true, files: classicFiles, found: [:]), [buildTool: 'dotnet', build: [dotnet: [solution: 'Legacy.sln']]], ['build'])
check('An agent without nuget.exe: MSBuild restores the packages with /restore /p:RestorePackagesConfig=true; without MSBuild.exe the command keeps its name and a [WARN] line names the two settings',
        !nothing.error
                && (nothing.steps as List<String>) == ['bat [MSBuild Build] MSBuild.exe Legacy.sln /restore /p:RestorePackagesConfig=true /t:Build /p:Configuration=Release']
                && (nothing.log as List<String>).any { it.startsWith('[BUILD] nuget.exe was not found on this agent - MSBuild restores the packages') }
                && warns(nothing) == ["[WARN] MSBuild.exe was not found on this agent, neither on PATH nor in the usual folders: the command runs as 'MSBuild.exe'. " +
                                              'Set build.dotnet.msbuildPath of the service or tools.dotnet.msbuildPath of the library defaults to its folder or to the file.'],
        nothing)

FakeScript oneAgent = agent(windows: true, files: classicFiles + ['coverage.opencover.xml': '<CoverageSession/>'],
        found: [msbuild: "${MSBUILD_DIR}\\MSBuild.exe".toString(), vstest: "${VSTEST_DIR}\\vstest.console.exe".toString(), nuget: 'PATH', dotnet: 'PATH', sonarScanner: 'PATH'])
Map lookedUp = run(oneAgent, [buildTool: 'dotnet', build: [dotnet: [solution: 'Legacy.sln']],
                             tests    : [unitTests: [dotnet: [testAssemblies: ['bin/Legacy.Tests.dll'], coverageTool: 'none']]],
                             tools    : [sonar: [projectKey: 'com.bbh.orders:legacy', authToken: 'sonar-auth']]], ['build', 'tests', 'sonar'])
check('The agent is asked once for its tools in a build with the build, the unit tests and SonarQube, and vstest.console.exe and MSBuild.exe of Visual Studio run with their full paths',
        !lookedUp.error && lookedUp.lookups == 1 && !(lookedUp.steps as List<String>).any { it.contains(PROBE) }
                && oneAgent.env.vars.DSO_DOTNET_TOOLS?.startsWith('agent-1/|')
                && (lookedUp.steps as List<String>).contains("bat [VSTest unit tests] \"${VSTEST_DIR}\\vstest.console.exe\" bin/Legacy.Tests.dll \"/Logger:trx;LogFileName=test-results.trx\" /ResultsDirectory:TestResults".toString())
                && (lookedUp.steps as List<String>).count { it.startsWith("bat [MSBuild ") && it.contains("\"${MSBUILD_DIR}\\MSBuild.exe\" Legacy.sln".toString()) } == 2,
        lookedUp)

FakeScript otherAgent = agent(windows: true, node: 'agent-2', files: classicFiles, found: [msbuild: 'PATH', nuget: 'PATH'])
otherAgent.env.vars.DSO_DOTNET_TOOLS = oneAgent.env.vars.DSO_DOTNET_TOOLS
Map moved = run(otherAgent, [buildTool: 'dotnet', build: [dotnet: [solution: 'Legacy.sln']]], ['build'])
check('The tools found on one agent are not used on another agent: the other agent is asked again',
        !moved.error && moved.lookups == 1 && (moved.steps as List<String>).last() == 'bat [MSBuild Build] MSBuild.exe Legacy.sln /t:Build /p:Configuration=Release',
        moved)

Map sonarFolder = run(agent(windows: true, files: classicFiles, tools: ['C:\\tools\\sonar-scanner-msbuild\\SonarScanner.MSBuild.exe']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'Legacy.sln']],
         tools    : [sonar: [projectKey: 'com.bbh.orders:legacy', authToken: 'sonar-auth', sonarScannerMsbuildPath: 'C:\\tools\\sonar-scanner-msbuild']]], ['sonar'])
check('SonarQube for .NET on Windows: a folder in tools.sonar.sonarScannerMsbuildPath gives SonarScanner.MSBuild.exe of that folder for the begin and the end step, around the MSBuild rebuild',
        !sonarFolder.error && !warns(sonarFolder)
                && (sonarFolder.steps as List<String>).take(4) == ['bat [SonarQube .NET: begin] C:\\tools\\sonar-scanner-msbuild\\SonarScanner.MSBuild.exe begin /k:com.bbh.orders:legacy /d:sonar.host.url=https://tools.bbh.com/sonar /d:sonar.sourceEncoding=UTF-8',
                                                                  'bat [NuGet restore] nuget.exe restore Legacy.sln -NonInteractive',
                                                                  'bat [MSBuild Rebuild] MSBuild.exe Legacy.sln /t:Rebuild /p:Configuration=Release',
                                                                  'bat [SonarQube .NET: end] C:\\tools\\sonar-scanner-msbuild\\SonarScanner.MSBuild.exe end'],
        sonarFolder)

Map sonarCli = run(agent(files: ['App.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>'], tools: ['/opt/dotnet/dotnet']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'App.csproj', dotnetPath: '/opt/dotnet']], tools: [sonar: [projectKey: 'com.bbh.orders:app', authToken: 'sonar-auth']]], ['sonar'])
List<String> sonarCliCalls = ((sonarCli.calls ?: []) as List<String>).collect { it.replaceAll(/\s+/, ' ') }
int toolsAt = sonarCliCalls.findIndexOf { it.startsWith('withEnv [DOTNET_ROOT=/opt/dotnet, PATH=/opt/dotnet:') }
int beginAt = sonarCliCalls.findIndexOf { it.contains("'/opt/dotnet/dotnet' 'sonarscanner' 'begin' '/k:com.bbh.orders:app'") }
int buildAt = sonarCliCalls.findIndexOf { it.contains("'/opt/dotnet/dotnet' 'build' 'App.csproj'") }
int endAt = sonarCliCalls.findIndexOf { it.contains("'/opt/dotnet/dotnet' 'sonarscanner' 'end'") }
check('SonarQube for .NET with the SDK: dotnet sonarscanner runs the dotnet of build.dotnet.dotnetPath, and the begin step, the build and the end step run with DOTNET_ROOT and the folder on PATH',
        !sonarCli.error && toolsAt >= 0 && toolsAt < beginAt && beginAt < buildAt && buildAt < endAt,
        sonarCli)

Map sonarDefault = run(agent(windows: true, files: classicFiles, tools: ['D:\\sonar\\SonarScanner.MSBuild.exe']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'Legacy.sln']], tools: [dotnet: [sonarScannerPath: 'D:\\sonar'], sonar: [projectKey: 'com.bbh.orders:legacy', authToken: 'sonar-auth']]], ['sonar'])
check('SonarQube for .NET: without a path of the service the scanner of tools.dotnet.sonarScannerPath of the library defaults is used',
        !sonarDefault.error && (sonarDefault.steps as List<String>).any { it.startsWith('bat [SonarQube .NET: begin] D:\\sonar\\SonarScanner.MSBuild.exe begin') },
        sonarDefault)

Map linuxFolder = run(agent(files: ['App.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>'], tools: ['/usr/lib64/dotnet/dotnet']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'App.csproj', dotnetPath: '/usr/lib64/dotnet']], tests: [unitTests: [dotnet: [runner: 'auto']]]], ['build', 'tests'])
check('Linux, build.dotnet.dotnetPath is a folder whose name ends with dotnet: the commands run the dotnet file inside it, the folder is DOTNET_ROOT and PATH is joined with a colon',
        !linuxFolder.error && noBoolean(linuxFolder)
                && (linuxFolder.steps as List<String>).take(2) == ["sh [dotnet restore] '/usr/lib64/dotnet/dotnet' 'restore' 'App.csproj'",
                                                                 "sh [dotnet build] '/usr/lib64/dotnet/dotnet' 'build' 'App.csproj' '--configuration' 'Release' '--no-restore'"]
                && (linuxFolder.steps as List<String>).any { it.startsWith("sh [dotnet test] '/usr/lib64/dotnet/dotnet' 'test' 'App.csproj'") }
                && (linuxFolder.envs as List<String>).every { it.contains('DOTNET_ROOT=/usr/lib64/dotnet') && it.contains('PATH=/usr/lib64/dotnet:/usr/bin:/bin') },
        linuxFolder)

Map linuxFile = run(agent(files: ['App.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>'], tools: ['/usr/bin/dotnet']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'App.csproj', dotnetPath: '/usr/bin/dotnet']]], ['build'])
check('Linux, build.dotnet.dotnetPath is the dotnet file: the commands run it, DOTNET_ROOT is not set and a folder already on PATH is not added twice',
        !linuxFile.error && (linuxFile.steps as List<String>).first() == "sh [dotnet restore] '/usr/bin/dotnet' 'restore' 'App.csproj'"
                && !(linuxFile.envs as List<String>).any { it.contains('DOTNET_ROOT=') || it.contains('PATH=/usr/bin:/usr/bin') },
        linuxFile)

Map linuxFound = run(agent(files: ['App.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>'], found: [dotnet: '/usr/share/dotnet/dotnet']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'App.csproj']]], ['build'])
check('Linux, dotnet is not on PATH but in a usual folder: the commands run it from there, with the folder as DOTNET_ROOT and on PATH, and the log says so',
        !linuxFound.error && (linuxFound.steps as List<String>).first() == "sh [dotnet restore] '/usr/share/dotnet/dotnet' 'restore' 'App.csproj'"
                && (linuxFound.log as List<String>).contains('[BUILD] dotnet is not on PATH of this agent - using /usr/share/dotnet/dotnet')
                && (linuxFound.envs as List<String>).any { it.contains('DOTNET_ROOT=/usr/share/dotnet') && it.contains('PATH=/usr/share/dotnet:') },
        linuxFound)

Map sameAsDefault = run(agent(files: ['App.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>'], tools: ['/opt/dotnet/dotnet']),
        [buildTool: 'dotnet', tools: [dotnet: [dotnetPath: '/opt/dotnet']], build: [dotnet: [solution: 'App.csproj', dotnetPath: '/opt/dotnet']]], ['build'])
Map sameAsName = run(agent(files: ['App.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'App.csproj', dotnetPath: 'dotnet']]], ['build'])
check('A tool path of the service that equals the library default, or the name of the tool, is used and an [INFO] line says it can be removed',
        !sameAsDefault.error && !sameAsName.error
                && (sameAsDefault.steps as List<String>).first() == "sh [dotnet restore] '/opt/dotnet/dotnet' 'restore' 'App.csproj'"
                && infos(sameAsDefault) == ["[INFO] build.dotnet.dotnetPath '/opt/dotnet' equals tools.dotnet of the library defaults and can be removed from the service."]
                && (sameAsName.steps as List<String>).first() == "sh [dotnet restore] 'dotnet' 'restore' 'App.csproj'"
                && infos(sameAsName) == ["[INFO] build.dotnet.dotnetPath 'dotnet' equals the default, the dotnet of the agent, and can be removed."]
                && sameAsName.lookups == 1,
        [sameAsDefault, sameAsName])

Map installation = run(agent(windows: true, files: classicFiles, found: [:]),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'Legacy.sln', msbuildInstallationName: 'MSBuild-2022']]], ['build'])
check('A Jenkins tool installation (msbuildInstallationName) puts its folder on PATH, and a tool the agent lookup did not find gives no [WARN] line then',
        !installation.error && !warns(installation)
                && (installation.envs as List<String>).any { it.contains('/opt/tools/MSBuild-2022') }
                && (installation.steps as List<String>).last().startsWith('bat [MSBuild Build] MSBuild.exe Legacy.sln'),
        installation)

Map resolved = [:]
try {
    FakeScript repo = agent(files: ['App.sln': 'sln', 'src/App/App.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>'])
    resolved = harness.run {
        harness.type('com.bbh.utils.RepoStackAutoResolver').newInstance(repo).resolve([appId: 'app', asoc: [keyId: 'key']], 'app')
    } as Map
} catch (Throwable t) {
    resolved = [error: SandboxHarness.rejectionOf(t) ?: t.toString()]
}
Map noTestBlock = run(agent(files: ['App.sln': 'sln', 'App.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'App.sln']], tests: (resolved.tests ?: [:])], ['tests'])
check('A .NET service without a tests.unitTests block runs its unit tests: the settings read from the repository get tests.unitTests.dotnet.runner auto and the stage runs dotnet test with coverage',
        !resolved.error && ((resolved.tests as Map)?.unitTests as Map)?.dotnet == [runner: 'auto']
                && !noTestBlock.error
                && (noTestBlock.steps as List<String>).any { it.startsWith("sh [dotnet test] 'dotnet' 'test' 'App.sln' '--configuration' 'Release'") && it.contains("'--collect' 'XPlat Code Coverage;Format=opencover'") }
                && !(noTestBlock.log as List<String>).contains('[TEST] Skipping the step because it is not configured'),
        [resolved, noTestBlock])

String feed = 'https://tools.bbh.com/nexus/repository/nuget-hosted/'
Map nugetCfg = [delivery: [nuget: [source: feed, credentialsId: 'nuget-key']]]
Closure<List<String>> pushes = { Map r -> (r.steps as List<String>).findAll { it.contains(' push ') } }
Map pushClassic = run(agent(windows: true, files: classicFiles + ['dist\\Orders.1.0.0.nupkg': 'nupkg'], tools: ['C:\\tools\\nuget\\nuget.exe']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'Legacy.sln', nugetPath: 'C:\\tools\\nuget']]] + nugetCfg, ['push'])
Map pushNoNuget = run(agent(windows: true, files: classicFiles + ['dist\\Orders.1.0.0.nupkg': 'nupkg'], found: [dotnet: 'C:\\Program Files\\dotnet\\dotnet.exe', msbuild: 'PATH']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'Legacy.sln']]] + nugetCfg, ['push'])
Map pushSdkWin = run(agent(windows: true, files: ['Orders.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>', 'dist\\Orders.1.0.0.nupkg': 'nupkg']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'Orders.csproj']]] + nugetCfg, ['push'])
Map pushLinux = run(agent(files: ['App.csproj': '<Project Sdk="Microsoft.NET.Sdk"/>', 'dist/Orders.1.0.0.nupkg': 'nupkg'], tools: ['/opt/dotnet/dotnet']),
        [buildTool: 'dotnet', build: [dotnet: [solution: 'App.csproj', dotnetPath: '/opt/dotnet']]] + nugetCfg, ['push'])
check('The NuGet push uses the tools of the build: nuget.exe of build.dotnet.nugetPath for a classic build, dotnet nuget push when the agent has no nuget.exe or the project is SDK style, and the dotnet of build.dotnet.dotnetPath on Linux',
        ![pushClassic, pushNoNuget, pushSdkWin, pushLinux].any { it.error }
                && pushes(pushClassic) == ["powershell & 'C:\\tools\\nuget\\nuget.exe' push 'dist\\Orders.1.0.0.nupkg' -Source '${feed}' -ApiKey \$env:NUGET_API_KEY -NonInteractive".toString()]
                && pushes(pushNoNuget) == ["powershell & 'C:\\Program Files\\dotnet\\dotnet.exe' nuget push 'dist\\Orders.1.0.0.nupkg' --source '${feed}' --api-key \$env:NUGET_API_KEY".toString()]
                && (pushNoNuget.log as List<String>).contains('[NEXUS] nuget.exe was not found on this agent - the package is pushed with dotnet nuget push')
                && pushes(pushSdkWin) == ["powershell dotnet nuget push 'dist\\Orders.1.0.0.nupkg' --source '${feed}' --api-key \$env:NUGET_API_KEY".toString()]
                && pushes(pushLinux) == ["sh '/opt/dotnet/dotnet' nuget push 'dist/Orders.1.0.0.nupkg' --source '${feed}' --api-key \$NUGET_API_KEY".toString()]
                && [pushClassic, pushNoNuget, pushSdkWin, pushLinux].every { (it.calls as List<String>).contains('withCredentials [nuget-key]') },
        [pushes(pushClassic), pushes(pushNoNuget), pushes(pushSdkWin), pushes(pushLinux), pushClassic.error, pushNoNuget.error, pushSdkWin.error, pushLinux.error])

Map statics = [:]
try {
    statics = harness.run {
        def locator = harness.type('com.bbh.build.DotnetToolLocator')
        [probe  : locator.parseProbe('noise\nDSO_TOOL dotnet=PATH\r\nDSO_TOOL msbuild=C:\\VS\\MSBuild.exe\nDSO_TOOL msbuild=C:\\other\\MSBuild.exe\nDSO_TOOL =x\n'),
         kept   : locator.parseProbe(locator.probeLines([dotnet: 'PATH', vstest: 'C:\\VS\\vstest.console.exe']).replace('|', '\n')),
         names  : locator.tools().collectEntries { [(it): [locator.fileName(it, true), locator.fileName(it, false), locator.pathKey(it)]] },
         parents: [locator.parentDir('C:\\tools\\nuget\\nuget.exe'), locator.parentDir('/usr/bin/dotnet'), locator.parentDir('dotnet')]]
    } as Map
} catch (Throwable t) {
    statics = [error: SandboxHarness.rejectionOf(t) ?: t.toString()]
}
check('DotnetToolLocator: the answer of the agent is read line by line, the first answer of a tool counts, and every tool has its file name on Windows and Linux and its setting',
        !statics.error
                && statics.probe == [dotnet: 'PATH', msbuild: 'C:\\VS\\MSBuild.exe']
                && statics.kept == [dotnet: 'PATH', vstest: 'C:\\VS\\vstest.console.exe']
                && (statics.names as Map).dotnet == ['dotnet.exe', 'dotnet', 'dotnetPath']
                && (statics.names as Map).msbuild == ['MSBuild.exe', 'msbuild', 'msbuildPath']
                && (statics.names as Map).sonarScanner == ['SonarScanner.MSBuild.exe', 'sonar-scanner-msbuild', 'sonarScannerPath']
                && (statics.names as Map).keySet() as List == ['dotnet', 'msbuild', 'nuget', 'vstest', 'mstest', 'nunit', 'xunit', 'opencover', 'dotcover', 'sonarScanner']
                && statics.parents == ['C:\\tools\\nuget', '/usr/bin', ''],
        statics)

Map defaults = new org.yaml.snakeyaml.Yaml().load(new File(root, 'resources/com/bbh/devsecops/defaults.yaml').getText('UTF-8')) as Map
Map dotnetDefaults = (((defaults.defaults as Map).tools as Map).dotnet ?: [:]) as Map
check('defaults.yaml has an empty tools.dotnet setting for every .NET tool the library finds',
        dotnetDefaults.keySet() as List == ['dotnetPath', 'msbuildPath', 'nugetPath', 'vstestPath', 'mstestPath', 'nunitPath', 'xunitPath', 'opencoverPath', 'dotcoverPath', 'sonarScannerPath']
                && dotnetDefaults.values().every { it == '' },
        dotnetDefaults)

Map javaPath = [:]
try {
    FakeScript win = agent(windows: true)
    FakeScript lin = agent([:])
    harness.run {
        [win, lin].each { FakeScript sc ->
            def state = harness.type('com.bbh.core.PipelineState').newInstance()
            def os = harness.type('com.bbh.core.OsHelper').newInstance(sc)
            os.detect()
            def policy = harness.type('com.bbh.core.PolicyEngine').newInstance(sc, state, os)
            state.currentProjectName = 'orders-api'
            state.cfg = [buildTool: 'dotnet', javaPath: sc.unix ? '/opt/jdk-17' : 'C:\\jdk-17']
            harness.type('com.bbh.build.BuildService').newInstance(sc, state, os, policy).setupBuildTool()
        }
        null
    }
    javaPath = [windows: win.env.vars.PATH, linux: lin.env.vars.PATH]
} catch (Throwable t) {
    javaPath = [error: SandboxHarness.rejectionOf(t) ?: t.toString()]
}
check('javaPath of a .NET service is put on PATH with the separator of the agent: a semicolon and a backslash on Windows, a colon on Linux',
        !javaPath.error && javaPath.windows == 'C:\\jdk-17\\bin;C:\\Windows\\system32' && javaPath.linux == '/opt/jdk-17/bin:/usr/bin:/bin',
        javaPath)

println "\n${failures == 0 ? 'ALL .NET SCENARIOS PASSED' : failures + ' .NET SCENARIO CHECK(S) FAILED'}"
System.exit(failures == 0 ? 0 : 1)
