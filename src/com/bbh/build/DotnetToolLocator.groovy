package com.bbh.build

import com.bbh.core.OsHelper
import com.cloudbees.groovy.cps.NonCPS

class DotnetToolLocator implements Serializable {

    private final def      script
    private final OsHelper os
    private final Map      defaults
    private final Map      located = [:]
    private Map            discovered = null
    private boolean        installations = false

    DotnetToolLocator(def script, OsHelper os, Map stateCfg = [:]) {
        this.script = script
        this.os = os
        Map tools = (stateCfg?.tools instanceof Map ? stateCfg.tools : [:]) as Map
        this.defaults = (tools.dotnet instanceof Map ? tools.dotnet : [:]) as Map
    }

    @NonCPS
    static List<String> tools() {
        return ['dotnet', 'msbuild', 'nuget', 'vstest', 'mstest', 'nunit', 'xunit', 'opencover', 'dotcover', 'sonarScanner']
    }

    @NonCPS
    static String fileName(String tool, boolean windows) {
        Map names = windows
                ? [dotnet: 'dotnet.exe', msbuild: 'MSBuild.exe', nuget: 'nuget.exe', vstest: 'vstest.console.exe', mstest: 'MSTest.exe',
                   nunit: 'nunit3-console.exe', xunit: 'xunit.console.exe', opencover: 'OpenCover.Console.exe', dotcover: 'dotCover.exe',
                   sonarScanner: 'SonarScanner.MSBuild.exe']
                : [dotnet: 'dotnet', msbuild: 'msbuild', nuget: 'nuget', vstest: 'vstest.console', mstest: 'mstest',
                   nunit: 'nunit3-console', xunit: 'xunit.console', opencover: 'OpenCover.Console.exe', dotcover: 'dotCover',
                   sonarScanner: 'sonar-scanner-msbuild']
        return (names[tool] ?: tool) as String
    }

    @NonCPS
    static String pathKey(String tool) {
        return "${tool}Path".toString()
    }

    String executable(String tool, Map cfg, Map baseCfg) {
        return locate(tool, cfg, baseCfg).command as String
    }

    boolean missing(String tool, Map cfg, Map baseCfg) {
        return !installations && locate(tool, cfg, baseCfg, true).source == 'missing'
    }

    void useInstallations() {
        installations = true
    }

    Map locate(String tool, Map cfg, Map baseCfg, boolean quiet = false) {
        String key = DotnetToolLocator.pathKey(tool)
        String name = DotnetToolLocator.fileName(tool, os.isWindows())
        List<Map> configured = configuredValues(key, cfg, baseCfg)
        String cacheKey = "${tool}|${configured.collect { it.value }.join('|')}".toString()
        Map known = located[cacheKey] as Map
        if (known != null && (quiet || known.source != 'missing' || known.warned)) return known

        Map hit = known
        if (hit == null) {
            for (int i = 0; i < configured.size() && hit == null; i++) {
                Map entry = configured[i] as Map
                hit = configuredTool(entry.value as String, name)
                if (hit == null) {
                    String next = i + 1 < configured.size() ? "${configured[i + 1].label} '${configured[i + 1].value}'".toString() : "${name} of the agent".toString()
                    script.echo "[WARN] ${entry.label} '${entry.value}' was not found on this agent. Falling back to ${next}."
                } else {
                    sayRedundant(entry, configured, name)
                }
            }
            if (hit == null) hit = agentTool(tool, name)
        }
        if (hit.source == 'missing' && !quiet && !hit.warned && !installations) {
            script.echo "[WARN] ${name} was not found on this agent, neither on PATH nor in the usual folders: the command runs as '${name}'. " +
                    "Set build.dotnet.${key} of the service or tools.dotnet.${key} of the library defaults to its folder or to the file."
            hit = [:] + hit + [warned: true]
        }
        located[cacheKey] = hit
        return hit
    }

    List<Map> onPath(Map cfg, Map baseCfg) {
        List<Map> hits = []
        for (String tool : DotnetToolLocator.tools()) {
            String key = DotnetToolLocator.pathKey(tool)
            boolean named = !configuredValues(key, cfg, baseCfg).isEmpty()
            if (!named && !(tool in ['dotnet', 'msbuild', 'nuget', 'vstest'])) continue
            Map hit = locate(tool, cfg, baseCfg, true)
            if (hit.dir) hits << ([tool: tool] + hit)
        }
        return hits
    }

    private List<Map> configuredValues(String key, Map cfg, Map baseCfg) {
        List<Map> out = []
        String own = ((cfg?.get(key) ?: '') as String).trim()
        String base = ((baseCfg?.get(key) ?: '') as String).trim()
        if (own != base) add(out, own, "${key} of the stage".toString())
        add(out, base, "build.dotnet.${key}".toString())
        add(out, defaults.get(key), "tools.dotnet.${key}".toString())
        return out
    }

    private void add(List<Map> out, def raw, String label) {
        String value = ((raw ?: '') as String).trim()
        if (!value) return
        Map same = out.find { Map e -> e.value == value } as Map
        if (same != null) {
            if (label.startsWith('tools.dotnet.')) same.shared = true
            return
        }
        out << [value: value, label: label, shared: label.startsWith('tools.dotnet.')]
    }

    private void sayRedundant(Map entry, List<Map> configured, String name) {
        String value = entry.value as String
        if (!(entry.label as String).startsWith('tools.dotnet.') && entry.shared) {
            script.echo "[INFO] ${entry.label} '${value}' equals tools.dotnet of the library defaults and can be removed from the service."
        } else if (value.equalsIgnoreCase(name) || value.equalsIgnoreCase(DotnetToolLocator.withoutExtension(name))) {
            script.echo "[INFO] ${entry.label} '${value}' equals the default, the ${name} of the agent, and can be removed."
        }
    }

    private Map configuredTool(String value, String name) {
        if (!DotnetToolLocator.hasFolder(value)) return [command: value, dir: '', root: '', source: 'configured']
        String folder = DotnetToolLocator.trimSeparator(value)
        String inside = DotnetToolLocator.join(folder, name, os.isWindows())
        boolean withExtension = DotnetToolLocator.hasExtension(folder)
        boolean file = withExtension || (!os.isWindows() && DotnetToolLocator.lastName(folder) == name.toLowerCase())
        Map asFolder = [command: inside, dir: folder, root: folder, source: 'configured']
        Map asFile = [command: value, dir: DotnetToolLocator.parentDir(value), root: '', source: 'configured']
        if (DotnetToolLocator.hasVariable(value)) return file ? asFile : asFolder
        if (!withExtension && script.fileExists(inside)) return asFolder
        if (file && script.fileExists(value)) return asFile
        return null
    }

    private Map agentTool(String tool, String name) {
        String at = (discover()[tool] ?: '') as String
        if (at == 'PATH') return [command: name, dir: '', root: '', source: 'path']
        if (at) {
            script.echo "[BUILD] ${name} is not on PATH of this agent - using ${at}"
            String dir = DotnetToolLocator.parentDir(at)
            return [command: at, dir: dir, root: tool == 'dotnet' ? dir : '', source: 'agent']
        }
        return [command: name, dir: '', root: '', source: 'missing']
    }

    private Map discover() {
        if (discovered != null) return discovered
        String agent = "${script.env.NODE_NAME ?: ''}/${script.env.POD_CONTAINER ?: ''}|".toString()
        String kept = (script.env.DSO_DOTNET_TOOLS ?: '') as String
        if (kept.startsWith(agent)) {
            discovered = DotnetToolLocator.parseProbe(kept.substring(agent.length()).replace('|', '\n'))
            return discovered
        }
        Map found = [:]
        try {
            String label = '.NET: find the build tools on the agent'
            String out = os.isWindows()
                    ? script.powershell(label: label, returnStdout: true, script: DotnetToolLocator.windowsProbe())
                    : script.sh(label: label, returnStdout: true, script: DotnetToolLocator.unixProbe())
            found = DotnetToolLocator.parseProbe(out)
            script.env.DSO_DOTNET_TOOLS = agent + DotnetToolLocator.probeLines(found)
        } catch (Exception e) {
            if (e.getClass().getName().endsWith('FlowInterruptedException')) throw e
            script.echo "[WARN] The .NET build tools could not be looked up on this agent (${e.message ?: e.getClass().getSimpleName()}) - the commands use the names from PATH."
        }
        discovered = found
        return found
    }

    @NonCPS
    static String probeLines(Map found) {
        return found.collect { k, v -> "DSO_TOOL ${k}=${v}".toString() }.join('|')
    }

    @NonCPS
    static Map parseProbe(String out) {
        Map found = [:]
        for (String line : (out ?: '').readLines()) {
            def m = line.trim() =~ /^DSO_TOOL ([A-Za-z]+)=(.+)$/
            if (m.find() && !found.containsKey(m.group(1))) found[m.group(1)] = m.group(2).trim()
        }
        return found
    }

    @NonCPS
    private static boolean hasFolder(String value) {
        return value.contains('/') || value.contains('\\')
    }

    @NonCPS
    private static boolean hasVariable(String value) {
        return value.contains('%') || value.contains('$')
    }

    @NonCPS
    private static String withoutExtension(String name) {
        int dot = name.lastIndexOf('.')
        return dot > 0 && name.toLowerCase().endsWith('.exe') ? name.substring(0, dot) : name
    }

    @NonCPS
    private static String lastName(String value) {
        String norm = value.replace('\\', '/')
        return norm.substring(norm.lastIndexOf('/') + 1).toLowerCase()
    }

    @NonCPS
    private static boolean hasExtension(String value) {
        String last = DotnetToolLocator.lastName(value)
        return last.endsWith('.exe') || last.endsWith('.bat') || last.endsWith('.cmd') || last.endsWith('.sh')
    }

    @NonCPS
    private static String trimSeparator(String value) {
        String out = value
        while (out.length() > 1 && (out.endsWith('/') || out.endsWith('\\')) && !out.endsWith(':\\') && !out.endsWith(':/')) {
            out = out.substring(0, out.length() - 1)
        }
        return out
    }

    @NonCPS
    private static String join(String folder, String name, boolean windows) {
        String separator = folder.contains('\\') || (windows && !folder.contains('/')) ? '\\' : '/'
        return (folder.endsWith('/') || folder.endsWith('\\')) ? "${folder}${name}".toString() : "${folder}${separator}${name}".toString()
    }

    @NonCPS
    static String parentDir(String path) {
        String norm = (path ?: '').replace('\\', '/')
        int idx = norm.lastIndexOf('/')
        return idx > 0 ? path.substring(0, idx) : ''
    }

    @NonCPS
    private static String unixProbe() {
        return '''
dso_tool() {
    dso_hit=""
    if command -v "$2" >/dev/null 2>&1; then
        dso_hit="PATH"
    else
        for dso_dir in $3; do
            if [ -x "$dso_dir/$2" ]; then dso_hit="$dso_dir/$2"; break; fi
        done
    fi
    if [ -n "$dso_hit" ]; then echo "DSO_TOOL $1=$dso_hit"; fi
    return 0
}
dso_tool dotnet dotnet "${DOTNET_ROOT:-/usr/lib64/dotnet} /usr/lib64/dotnet /usr/share/dotnet /usr/lib/dotnet /usr/local/share/dotnet ${HOME:-/root}/.dotnet"
dso_tool msbuild msbuild ""
dso_tool nuget nuget "/usr/local/bin"
dso_tool vstest vstest.console ""
dso_tool sonarScanner sonar-scanner-msbuild ""
'''
    }

    @NonCPS
    private static String windowsProbe() {
        return '''
$ErrorActionPreference = 'SilentlyContinue'
$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\\Installer\\vswhere.exe'
function Find-DsoTool([string]$key, [string]$file, [string[]]$folders, [string]$pattern) {
    $hit = ''
    if (Get-Command $file -CommandType Application) {
        $hit = 'PATH'
    } else {
        foreach ($folder in $folders) {
            if ($folder -and (Test-Path (Join-Path $folder $file))) { $hit = Join-Path $folder $file; break }
        }
        if (-not $hit -and $pattern -and (Test-Path $vswhere)) {
            $hit = & $vswhere -latest -products * -find $pattern | Select-Object -First 1
        }
    }
    if ($hit) { Write-Output "DSO_TOOL $key=$hit" }
}
Find-DsoTool 'dotnet' 'dotnet.exe' @($env:DOTNET_ROOT, (Join-Path $env:ProgramFiles 'dotnet')) ''
Find-DsoTool 'msbuild' 'MSBuild.exe' @() 'MSBuild\\**\\Bin\\MSBuild.exe'
Find-DsoTool 'vstest' 'vstest.console.exe' @() 'Common7\\IDE\\**\\vstest.console.exe'
Find-DsoTool 'nuget' 'nuget.exe' @((Join-Path $env:ProgramData 'chocolatey\\bin'), 'C:\\tools\\nuget') ''
Find-DsoTool 'sonarScanner' 'SonarScanner.MSBuild.exe' @() ''
exit 0
'''
    }
}
