package com.bbh.core

import com.bbh.utils.BuildUtils
import com.bbh.utils.RestClient
import com.cloudbees.groovy.cps.NonCPS

class CredentialBinder implements Serializable {

    private final def script
    private final def state

    CredentialBinder(def script, def state) {
        this.script = script
        this.state = state
    }

    def bind(List bindings, Closure body) {
        String folder = readFromOis(bindings)
        if (!folder) {
            return script.withCredentials(jenkinsBindings(bindings)) {
                body()
            }
        }
        try {
            return script.withEnv(["${BuildUtils.secretsFolderVariable()}=${folder}".toString()]) {
                body()
            }
        } finally {
            script.sh(label: 'OIS: remove the passwords of this step', script: "rm -rf -- '${BuildUtils.escapeForSingleQuotes(folder)}'")
        }
    }

    boolean fromOis() {
        return BuildUtils.secretsFolder(script) as boolean
    }

    String read(String variable, def bound) {
        String folder = BuildUtils.secretsFolder(script)
        if (!folder) return (bound ?: '') as String
        return (script.readFile(file: "${folder}/${variable}") ?: '') as String
    }

    String shell(String text) {
        return BuildUtils.secretsShell(script, text)
    }

    private List jenkinsBindings(List bindings) {
        List out = []
        for (int i = 0; i < bindings.size(); i++) {
            Map binding = bindings[i] as Map
            if (binding.usernameVariable) {
                out << script.usernamePassword(credentialsId: binding.id as String, usernameVariable: binding.usernameVariable as String,
                        passwordVariable: binding.passwordVariable as String)
            } else {
                out << script.string(credentialsId: binding.id as String, variable: binding.variable as String)
            }
        }
        return out
    }

    private String readFromOis(List bindings) {
        if (state == null) return ''
        Map run = state.secretLookup
        Map settings = CredentialBinder.settings(state.platform)
        if (!run.announced) {
            run.announced = true
            List warnings = settings.warnings as List
            List notes = settings.notes as List
            for (int i = 0; i < warnings.size(); i++) script.echo "[WARN] [OIS] ${warnings[i]}"
            for (int i = 0; i < notes.size(); i++) script.echo "[INFO] [OIS] ${notes[i]}"
            if (!settings.enabled) script.echo '[OIS] platform.ois.enabled: false - every credential is read from the Jenkins credentials'
        }
        if (!settings.enabled || run.unavailable) return ''
        List steps = CredentialBinder.plan(bindings, settings)
        if (!steps) return ''
        if (!script.isUnix()) {
            tellOnce('windows', '[OIS] Windows agent: the credentials are read from the Jenkins credentials, as the lookup in OIS runs on Linux agents')
            return ''
        }
        for (int i = 0; i < steps.size(); i++) {
            Map step = steps[i] as Map
            if (step.problem) {
                tellOnce("credential ${step.id}".toString(), "[OIS] ${step.id}: ${step.problem} - the Jenkins credentials are used".toString())
                return ''
            }
        }
        String base = "${script.env.WORKSPACE_TMP ?: "${script.env.WORKSPACE}@tmp"}/dso-ois".toString()
        if (!prepare(base, settings)) return ''
        if (!knownAccounts(base, settings, steps)) return ''
        run.sequence = ((run.sequence ?: 0) as int) + 1
        String folder = "${base}/step-${script.env.BUILD_NUMBER ?: '0'}-${run.sequence}-${System.currentTimeMillis()}".toString()
        List ids = CredentialBinder.idsOf(steps)
        String out = ''
        try {
            out = script.sh(label: "OIS: read ${ids.join(', ')}".toString(), returnStdout: true, script: CredentialBinder.fetchScript(base, folder, settings, steps)) as String
        } catch (Exception e) {
            if (e.getClass().getName().endsWith('FlowInterruptedException')) throw e
            out = "FAIL * ${e.message}".toString()
        }
        Map failed = CredentialBinder.failures(out, ids)
        if (failed) {
            for (int i = 0; i < ids.size(); i++) {
                String id = ids[i] as String
                if (failed[id]) script.echo "[WARN] [OIS] ${id}: ${failed[id]} - falling back to the Jenkins credentials"
            }
            return ''
        }
        for (int i = 0; i < steps.size(); i++) {
            Map step = steps[i] as Map
            script.echo "[OIS] ${step.id}: read from OIS on ${settings.host} (${step.source == 'key' ? 'the A2A key of platform.ois.credentials' : 'the account ' + step.ref + ', found by its name'})"
        }
        return folder
    }

    private void tellOnce(String key, String line) {
        Map run = state.secretLookup
        List told = (run.told ?: []) as List
        if (told.contains(key)) return
        told << key
        run.told = told
        script.echo line
    }

    private boolean prepare(String base, Map settings) {
        Map run = state.secretLookup
        List prepared = (run.prepared ?: []) as List
        if (prepared.contains(base)) return true
        String name = settings.certificate as String
        List files = CredentialBinder.certificateFiles(name)
        List texts = []
        try {
            for (int i = 0; i < files.size(); i++) texts << script.libraryResource("a2a-certs/${files[i]}".toString())
        } catch (Exception e) {
            if (e.getClass().getName().endsWith('FlowInterruptedException')) throw e
            run.unavailable = true
            script.echo "[OIS] The A2A certificate ${name} is not among the resources of this library release (resources/a2a-certs: ${files.join(', ')}) - " +
                    'every credential is read from the Jenkins credentials'
            return false
        }
        String folder = BuildUtils.escapeForSingleQuotes("${base}/certs".toString())
        script.sh(label: 'OIS: prepare the folder of the A2A certificate',
                script: "#!/bin/bash\nset +x\numask 077\nmkdir -p '${folder}'\nchmod 700 '${BuildUtils.escapeForSingleQuotes(base)}' '${folder}'\n")
        for (int i = 0; i < files.size(); i++) script.writeFile(file: "${base}/certs/${files[i]}".toString(), text: texts[i] as String)
        script.sh(label: 'OIS: protect the A2A certificate', script: "#!/bin/bash\nset +x\nchmod 600 '${folder}'/*\nchmod 700 '${folder}/get-a2a-password.sh'\n")
        prepared << base
        run.prepared = prepared
        return true
    }

    private boolean knownAccounts(String base, Map settings, List steps) {
        List byName = []
        for (int i = 0; i < steps.size(); i++) {
            if ((steps[i] as Map).source == 'account') byName << steps[i]
        }
        if (!byName) return true
        Map found = accounts(base, settings)
        for (int i = 0; i < byName.size(); i++) {
            Map step = byName[i] as Map
            String key = "credential ${step.id}".toString()
            if (found.failed) {
                tellOnce(key, "[OIS] ${step.id}: no A2A key in platform.ois.credentials and the accounts of the certificate could not be listed - the Jenkins credentials are used".toString())
                return false
            }
            List names = found.names as List
            if (!names.contains((step.ref as String).toLowerCase())) {
                tellOnce(key, ("[OIS] ${step.id}: no A2A key in platform.ois.credentials and no account named ${step.ref} among the ${names.size()} " +
                        "that the certificate ${settings.certificate} may retrieve - the Jenkins credentials are used").toString())
                return false
            }
        }
        return true
    }

    private Map accounts(String base, Map settings) {
        Map run = state.secretLookup
        Map known = (run.accounts ?: [:]) as Map
        if (known.containsKey(base)) return known[base] as Map
        Map found
        try {
            String out = script.sh(label: 'OIS: list the accounts the certificate may retrieve', returnStdout: true,
                    script: CredentialBinder.lookupScript(base, settings)) as String
            found = CredentialBinder.lookupAnswer(out)
        } catch (Exception e) {
            if (e.getClass().getName().endsWith('FlowInterruptedException')) throw e
            found = [failed: (e.message ?: 'the step failed') as String]
        }
        known[base] = found
        run.accounts = known
        if (found.failed) {
            script.echo "[WARN] [OIS] The accounts that the certificate ${settings.certificate} may retrieve could not be listed on ${settings.host} (${found.failed}) - " +
                    'falling back: a credential without an A2A key in platform.ois.credentials is read from the Jenkins credentials'
        } else {
            List names = found.names as List
            script.echo "[OIS] ${names.size()} account(s) may be retrieved on ${settings.host} with the certificate ${settings.certificate}${names ? ': ' + CredentialBinder.shortList(names) : ''}"
        }
        return found
    }

    @NonCPS
    static String shortList(List names) {
        List shown = names.size() > 20 ? names.subList(0, 20) : names
        return shown.join(', ') + (names.size() > 20 ? ", and ${names.size() - 20} more" : '')
    }

    @NonCPS
    static List certificateFiles(String name) {
        return ["${name}.cert.pem".toString(), "${name}.key.pem".toString(), "${name}.keypsw".toString(), 'get-a2a-password.sh']
    }

    @NonCPS
    static List idsOf(List steps) {
        List ids = []
        for (def s : steps) ids << ((s as Map).id as String)
        return ids
    }

    @NonCPS
    static Map settings(Map platform) {
        Map out = [enabled: true, host: 'qcoisapi.bbh.com', certificate: 'PROXY_ASOCJenk', lookupByAccountName: true, insecure: false, caBundle: '',
                   credentials: [:], warnings: [], notes: []]
        Map all = (platform ?: [:]) as Map
        String shared = ((all.oisHost ?: '') as String).trim()
        if (shared ==~ /[A-Za-z0-9.-]+/) out.host = shared
        def raw = all.get('ois')
        if (raw == null) return out
        if (!(raw instanceof Map)) {
            (out.warnings as List) << "platform.ois must be a map, not '${raw}' - the defaults are used: every credential is looked up on ${out.host} with the certificate ${out.certificate}".toString()
            return out
        }
        Map ois = raw as Map
        CredentialBinder.flag(out, ois, 'enabled')
        CredentialBinder.flag(out, ois, 'lookupByAccountName')
        CredentialBinder.flag(out, ois, 'insecure')
        CredentialBinder.name(out, ois, 'certificate', /[A-Za-z0-9._-]+/, 'the base name of the certificate files of letters, digits, ".", "_" and "-"')
        String bundle = ((ois.caBundle ?: '') as String).trim()
        if (bundle && !(bundle ==~ /[^'\r\n]+/)) {
            (out.warnings as List) << "platform.ois.caBundle '${bundle}' is not a path of a file - the trust store of the agent is used".toString()
        } else {
            out.caBundle = bundle
        }
        def listed = ois.get('credentials')
        if (listed != null && !(listed instanceof Map)) {
            (out.warnings as List) << "platform.ois.credentials must be a map of Jenkins credentials IDs, not '${listed}' - it is ignored and the accounts are looked up by their name".toString()
            return out
        }
        for (def entry : ((listed ?: [:]) as Map).entrySet()) {
            String id = (entry.key as String).trim()
            Map read = CredentialBinder.credential(entry.value)
            if (read == null) {
                (out.warnings as List) << ("platform.ois.credentials.${id} must be an A2A key, false or a map with apiKey, account or username - it is ignored and " +
                        "the account is looked up by the name ${id}").toString()
                continue
            }
            (out.credentials as Map)[id] = read
        }
        return out
    }

    @NonCPS
    private static void flag(Map out, Map ois, String key) {
        def raw = ois.get(key)
        if (raw == null) return
        Boolean value = BuildUtils.strictBoolean(raw)
        if (value == null) {
            (out.warnings as List) << "platform.ois.${key}: '${raw}' is neither true nor false - the default ${out[key]} is used".toString()
        } else if (value == out[key]) {
            (out.notes as List) << "platform.ois.${key}: ${value} equals the default - the key can be removed".toString()
        } else {
            out[key] = value
        }
    }

    @NonCPS
    private static void name(Map out, Map ois, String key, String pattern, String kind) {
        String value = ((ois.get(key) ?: '') as String).trim()
        if (!value) return
        if (!(value ==~ pattern)) {
            (out.warnings as List) << "platform.ois.${key} '${value}' is not ${kind} - the default ${out[key]} is used".toString()
        } else if (value == out[key]) {
            (out.notes as List) << "platform.ois.${key}: ${value} equals the default - the key can be removed".toString()
        } else {
            out[key] = value
        }
    }

    @NonCPS
    private static Map credential(def raw) {
        Boolean flag = (raw instanceof Map || raw instanceof List) ? null : BuildUtils.strictBoolean(raw)
        if (flag == false) return [apiKey: '', account: '', username: '', skip: true]
        if (flag == true) return null
        if (raw instanceof Map) {
            Map given = raw as Map
            Map read = [apiKey: CredentialBinder.word(given.apiKey), account: CredentialBinder.word(given.account), username: ((given.username ?: '') as String).trim()]
            if (read.apiKey == null || read.account == null || read.username.contains('\n')) return null
            return (read.apiKey || read.account || read.username) ? read : null
        }
        String key = CredentialBinder.word(raw)
        return key ? [apiKey: key, account: '', username: ''] : null
    }

    @NonCPS
    private static String word(def raw) {
        if (raw == null) return ''
        if (raw instanceof Map || raw instanceof List) return null
        String text = (raw as String).trim()
        return text ==~ /\S*/ ? text : null
    }

    @NonCPS
    static List plan(List bindings, Map settings) {
        List steps = []
        for (def b : (bindings ?: [])) {
            Map binding = b as Map
            String id = ((binding.id ?: '') as String).trim()
            if (!id) return []
            Map entry = (((settings.credentials ?: [:]) as Map).get(id) ?: [:]) as Map
            Map step = [id: id, passwordVariable: (binding.passwordVariable ?: binding.variable) as String, usernameVariable: (binding.usernameVariable ?: '') as String,
                        username: (entry.username ?: '') as String, source: '', ref: '', problem: '']
            if (entry.skip) {
                step.problem = "platform.ois.credentials.${id} is false".toString()
            } else if (entry.apiKey) {
                step.source = 'key'
                step.ref = entry.apiKey as String
                if (step.usernameVariable && !step.username) {
                    step.problem = "platform.ois.credentials.${id} has an A2A key and no username, which a credential of a user and a password needs, as OIS returns the password only".toString()
                }
            } else if (settings.lookupByAccountName) {
                step.source = 'account'
                step.ref = (entry.account ?: id) as String
                if (!step.username) step.username = step.ref
            } else {
                step.problem = 'no A2A key in platform.ois.credentials, and platform.ois.lookupByAccountName is false'
            }
            steps << step
        }
        return steps
    }

    @NonCPS
    static Map failures(String out, List ids) {
        Map failed = [:]
        List done = []
        for (String line : ((out ?: '') as String).readLines()) {
            String text = line.trim()
            if (text.startsWith('OK ')) {
                done << text.substring(3).trim()
            } else if (text.startsWith('FAIL ')) {
                String rest = text.substring(5).trim()
                int at = rest.indexOf(' ')
                String id = at < 0 ? rest : rest.substring(0, at)
                String reason = at < 0 ? 'OIS did not return the password' : rest.substring(at + 1).trim()
                if (id == '*') {
                    for (def known : ids) failed[known as String] = reason
                } else {
                    failed[id] = reason
                }
            }
        }
        for (def id : ids) {
            if (!failed.containsKey(id as String) && !done.contains(id as String)) failed[id as String] = 'the step that reads OIS gave no answer for it'
        }
        if (!failed) return failed
        for (def id : ids) {
            if (!failed.containsKey(id as String)) failed[id as String] = 'another credential of the same step was not read from OIS'
        }
        return failed
    }

    @NonCPS
    static Map lookupAnswer(String out) {
        List lines = []
        for (String line : ((out ?: '') as String).readLines()) {
            if (line.trim()) lines << line.trim()
        }
        if (!lines) return [failed: 'the step gave no answer']
        String first = lines[0] as String
        if (first.startsWith('FAIL')) return [failed: first.substring(4).trim() ?: 'OIS refused the request']
        if (first != 'OK') return [failed: "unexpected answer '${RestClient.abbreviate(first, 120)}'".toString()]
        List names = []
        for (int i = 1; i < lines.size(); i++) {
            String name = (lines[i] as String).toLowerCase()
            if (!names.contains(name)) names << name
        }
        return [names: names]
    }

    @NonCPS
    private static String quoted(def value) {
        return "'" + BuildUtils.escapeForSingleQuotes((value ?: '') as String) + "'"
    }

    @NonCPS
    static String lookupScript(String base, Map settings) {
        String tls = (settings.insecure ? '-k ' : '') + (settings.caBundle ? "--cacert ${CredentialBinder.quoted(settings.caBundle)} " : '')
        return '''#!/bin/bash
set +x
set -uo pipefail
umask 077
BASE=@BASE@
CERT="$BASE/certs/"@NAME@
ERR="$BASE/lookup.err"
OUT="$BASE/accounts.tsv"
call() {
  curl -sS --fail --max-time 30 @TLS@--cert "$CERT.cert.pem" --key "$CERT.key.pem" --pass "$(cat "$CERT.keypsw")" -H 'Accept: application/json' "https://"@HOST@"/service/core/v4/$1"
}
reason() {
  head -c 300 "$ERR" 2>/dev/null | tr '\\n' ' '
}
REGISTRATIONS="$(call A2ARegistrations 2>"$ERR")" || { echo "FAIL $(reason)"; rm -f "$ERR"; exit 0; }
IDS="$(printf '%s' "$REGISTRATIONS" | python3 -I -c 'import json, sys
print(" ".join(str(int(r["Id"])) for r in json.load(sys.stdin)))' 2>/dev/null)" || { echo "FAIL OIS did not answer with a list of A2A registrations"; rm -f "$ERR"; exit 0; }
: > "$OUT"
for ID in $IDS; do
  call "A2ARegistrations/$ID/RetrievableAccounts" 2>"$ERR" | python3 -I -c 'import json, sys
for a in json.load(sys.stdin):
    name, key = str(a.get("AccountName") or ""), str(a.get("ApiKey") or "")
    if name and key and not a.get("AccountDisabled"):
        print(name + "\\t" + key)' >> "$OUT" 2>/dev/null || { echo "FAIL the accounts of the A2A registration $ID could not be read: $(reason)"; rm -f "$ERR" "$OUT"; exit 0; }
done
rm -f "$ERR"
echo OK
cut -f1 "$OUT" | sort -u
'''.replace('@BASE@', CredentialBinder.quoted(base)).replace('@NAME@', CredentialBinder.quoted(settings.certificate))
                .replace('@HOST@', CredentialBinder.quoted(settings.host)).replace('@TLS@', tls)
    }

    @NonCPS
    static String fetchScript(String base, String folder, Map settings, List steps) {
        StringBuilder calls = new StringBuilder()
        for (def s : steps) {
            Map step = s as Map
            calls.append('bind ').append(CredentialBinder.quoted(step.id)).append(' ').append(step.source).append(' ').append(CredentialBinder.quoted(step.ref)).append(' ')
                    .append(CredentialBinder.quoted(step.passwordVariable)).append(' ').append(CredentialBinder.quoted(step.usernameVariable)).append(' ')
                    .append(CredentialBinder.quoted(step.username)).append('\n')
        }
        return '''#!/bin/bash
set +x
set -uo pipefail
umask 077
BASE=@BASE@
CERT="$BASE/certs/"@NAME@
DIR=@DIR@
FAILED=0
mkdir -p "$DIR"
key_of() {
  awk -F '\\t' -v n="$1" 'tolower($1) == tolower(n) { print $2; exit }' "$BASE/accounts.tsv" 2>/dev/null
}
bind() {
  local id="$1" source="$2" ref="$3" pvar="$4" uvar="$5" user="$6" key pass
  if [ "$source" = key ]; then key="$ref"; else key="$(key_of "$ref")"; fi
  if [ -z "$key" ]; then echo "FAIL $id the account $ref is not among the accounts the certificate may retrieve"; FAILED=1; return; fi
  if ! pass="$(cat "$CERT.keypsw" | "$BASE/certs/get-a2a-password.sh" -a @HOST@ -c "$CERT.cert.pem" -k "$CERT.key.pem" -A "$key" -p 2>"$DIR/.err")"; then
    echo "FAIL $id OIS did not return the password ($(head -c 300 "$DIR/.err" | tr '\\n' ' '))"; FAILED=1; return
  fi
  if [ -z "$pass" ] || [[ "$pass" == *error* ]]; then echo "FAIL $id OIS did not return a password"; FAILED=1; return; fi
  printf '%s' "$pass" > "$DIR/$pvar"
  if [ -n "$uvar" ]; then printf '%s' "$user" > "$DIR/$uvar"; fi
  echo "OK $id"
}
@CALLS@rm -f "$DIR/.err"
if [ "$FAILED" != 0 ]; then rm -rf "$DIR"; fi
exit 0
'''.replace('@BASE@', CredentialBinder.quoted(base)).replace('@NAME@', CredentialBinder.quoted(settings.certificate)).replace('@DIR@', CredentialBinder.quoted(folder))
                .replace('@HOST@', CredentialBinder.quoted(settings.host)).replace('@CALLS@', calls.toString())
    }
}
