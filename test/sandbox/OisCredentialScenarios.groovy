import devsecops.test.FakeAbort
import devsecops.test.FakeScript
import devsecops.test.SandboxHarness

File root = new File(args.length > 0 ? args[0] : '.').canonicalFile
File srcDir = new File(root, 'src')
File stubDir = new File(root, 'test/sandbox/stub')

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

SandboxHarness harness = new SandboxHarness(srcDir, stubDir)
Closure binderType = { -> harness.type('com.bbh.core.CredentialBinder') }
Closure utils = { -> harness.type('com.bbh.utils.BuildUtils') }
Closure settingsOf = { Map platform -> harness.run { binderType().settings(platform) } as Map }

Map builtIn = settingsOf([:])
Map none = settingsOf(null)
check('settings: without platform.ois every credential is looked up on qcoisapi.bbh.com with the certificate PROXY_ASOCJenk, first by an A2A key and then by the name of the account, and nothing is logged',
        builtIn == [enabled: true, host: 'qcoisapi.bbh.com', certificate: 'PROXY_ASOCJenk', lookupByAccountName: true, insecure: false, caBundle: '', credentials: [:], warnings: [], notes: []]
                && none == builtIn, builtIn)

Map shared = settingsOf([oisHost: 'ois.bbh.example'])
Map own = settingsOf([oisHost: 'ois.bbh.example', ois: [certificate: 'SVC_DevSecOps', enabled: false, lookupByAccountName: 'false', insecure: true,
                                                           caBundle: '/etc/pki/bbh-ca.pem']])
check('settings: platform.oisHost is the host of the lookup, a platform.oisHost that is not a host name leaves the built-in host, and the values of platform.ois replace the defaults',
        shared.host == 'ois.bbh.example' && shared.warnings == [] && shared.notes == []
                && settingsOf([oisHost: 'ois; curl evil.example']).host == 'qcoisapi.bbh.com'
                && own.host == 'ois.bbh.example' && own.certificate == 'SVC_DevSecOps' && own.enabled == false && own.lookupByAccountName == false && own.insecure == true
                && own.caBundle == '/etc/pki/bbh-ca.pem' && own.warnings == [] && own.notes == [],
        [shared, own])

Map same = settingsOf([ois: [enabled: true, lookupByAccountName: 'TRUE', insecure: false, certificate: 'PROXY_ASOCJenk']])
check('settings: a value that equals the default is named in an [INFO] line that says the key can be removed',
        same.warnings == [] && same.notes == ['platform.ois.enabled: true equals the default - the key can be removed',
                                              'platform.ois.lookupByAccountName: true equals the default - the key can be removed',
                                              'platform.ois.insecure: false equals the default - the key can be removed',
                                              'platform.ois.certificate: PROXY_ASOCJenk equals the default - the key can be removed'],
        same.notes)

Map wrong = settingsOf([oisHost: 'ois.bbh.example', ois: [enabled: 'sometimes', lookupByAccountName: 3, insecure: 'no', certificate: '../key',
                                                             caBundle: "/tmp/ca'.pem", credentials: 'sonar-token']])
check('settings: a wrong value is named in a [WARN] line with the default that is used instead, and the lookup stays on',
        wrong.enabled == true && wrong.lookupByAccountName == true && wrong.insecure == false && wrong.host == 'ois.bbh.example' && wrong.certificate == 'PROXY_ASOCJenk'
                && wrong.caBundle == '' && wrong.credentials == [:]
                && wrong.warnings == ["platform.ois.enabled: 'sometimes' is neither true nor false - the default true is used",
                                      "platform.ois.lookupByAccountName: '3' is neither true nor false - the default true is used",
                                      "platform.ois.insecure: 'no' is neither true nor false - the default false is used",
                                      "platform.ois.certificate '../key' is not the base name of the certificate files of letters, digits, \".\", \"_\" and \"-\" - the default PROXY_ASOCJenk is used",
                                      "platform.ois.caBundle '/tmp/ca'.pem' is not a path of a file - the trust store of the agent is used",
                                      "platform.ois.credentials must be a map of Jenkins credentials IDs, not 'sonar-token' - it is ignored and the accounts are looked up by their name"],
        wrong.warnings)
Map scalar = settingsOf([ois: true])
check('settings: platform.ois that is not a map is named in a [WARN] line and the defaults are used',
        scalar.enabled == true && scalar.warnings == ["platform.ois must be a map, not 'true' - the defaults are used: every credential is looked up on qcoisapi.bbh.com with the certificate PROXY_ASOCJenk"],
        scalar.warnings)

Map listed = settingsOf([ois: [credentials: ['sonar-token': 'KEY-SONAR', 'nexusiqP': [apiKey: 'KEY-NIQ', username: 'svc-nexusiq'], 'bitbucket-user': [account: 'SVC_Bitbucket'],
                                             'influx': [username: 'metrics'], 'jenkins-only': false, 'jenkins-text': 'FALSE',
                                             'broken': [apiKey: ['a', 'b']], 'blank': 'two words', 'empty': [:], 'yes': true]]])
check('settings: platform.ois.credentials maps a Jenkins credentials ID to an A2A key, to a map with apiKey, account and username, or to false, which leaves that credential to Jenkins; ' +
        'a wrong entry is named and the account is then looked up by the name of the ID',
        listed.credentials == ['sonar-token'   : [apiKey: 'KEY-SONAR', account: '', username: ''], 'nexusiqP': [apiKey: 'KEY-NIQ', account: '', username: 'svc-nexusiq'],
                               'bitbucket-user': [apiKey: '', account: 'SVC_Bitbucket', username: ''], 'influx': [apiKey: '', account: '', username: 'metrics'],
                               'jenkins-only'  : [apiKey: '', account: '', username: '', skip: true], 'jenkins-text': [apiKey: '', account: '', username: '', skip: true]]
                && listed.warnings == ['broken', 'blank', 'empty', 'yes'].collect {
            "platform.ois.credentials.${it} must be an A2A key, false or a map with apiKey, account or username - it is ignored and the account is looked up by the name ${it}".toString()
        },
        [listed.credentials, listed.warnings])

Closure planOf = { List bindings, Map settings -> harness.run { binderType().plan(bindings, settings) } as List<Map> }
List<Map> planned = planOf([[id: 'sonar-token', variable: 'SONAR_TOKEN'], [id: 'nexusiqP', usernameVariable: 'NIQ_USER', passwordVariable: 'NIQ_PASS'],
                            [id: 'bitbucket-user', usernameVariable: 'BB_USER', passwordVariable: 'BB_PASS'], [id: 'unlisted', variable: 'TOKEN']], listed)
check('plan: a credential with an A2A key is read with that key, another one by the name of its account, which is the account of the map or the credentials ID and also the user unless the map names one',
        planned.collect { [it.id, it.source, it.ref, it.passwordVariable, it.usernameVariable, it.username, it.problem] }
                == [['sonar-token', 'key', 'KEY-SONAR', 'SONAR_TOKEN', '', '', ''], ['nexusiqP', 'key', 'KEY-NIQ', 'NIQ_PASS', 'NIQ_USER', 'svc-nexusiq', ''],
                    ['bitbucket-user', 'account', 'SVC_Bitbucket', 'BB_PASS', 'BB_USER', 'SVC_Bitbucket', ''], ['unlisted', 'account', 'unlisted', 'TOKEN', '', 'unlisted', '']],
        planned)
List<Map> noUser = planOf([[id: 'sonar-token', usernameVariable: 'U', passwordVariable: 'P']], listed)
List<Map> noLookup = planOf([[id: 'unlisted', variable: 'TOKEN']], listed + [lookupByAccountName: false])
List<Map> leftOut = planOf([[id: 'jenkins-only', variable: 'TOKEN']], listed)
check('plan: a user and password credential with an A2A key and no username, a credential without a key when the lookup by name is off and a credential set to false name the reason; ' +
        'a binding without a credentials ID is left to Jenkins',
        noUser[0].problem == 'platform.ois.credentials.sonar-token has an A2A key and no username, which a credential of a user and a password needs, as OIS returns the password only'
                && noLookup[0].problem == 'no A2A key in platform.ois.credentials, and platform.ois.lookupByAccountName is false'
                && leftOut[0].problem == 'platform.ois.credentials.jenkins-only is false' && leftOut[0].source == ''
                && planOf([[id: 'sonar-token', variable: 'A'], [id: '', variable: 'B']], listed) == [] && planOf([[id: null, variable: 'B']], listed) == [],
        [noUser, noLookup, leftOut])

Map answers = harness.run {
    [ok     : binderType().failures('OK sonar-token\nOK nexusiqP\n', ['sonar-token', 'nexusiqP']),
     one    : binderType().failures('OK sonar-token\nFAIL nexusiqP OIS did not return a password\n', ['sonar-token', 'nexusiqP']),
     silent : binderType().failures('', ['sonar-token']),
     thrown : binderType().failures('FAIL * script returned exit code 127', ['sonar-token', 'nexusiqP']),
     listed : binderType().lookupAnswer('OK\nSVC_Bitbucket\nsonar-token\nsvc_bitbucket\n'),
     nothing: binderType().lookupAnswer('OK\n'),
     refused: binderType().lookupAnswer('FAIL curl: (22) The requested URL returned error: 403\n'),
     blank  : binderType().lookupAnswer('  \n'),
     other  : binderType().lookupAnswer('<html>proxy</html>')]
} as Map
check('answers: every credential of a step must be read, a missing line counts as a failure, and the list of accounts is read without regard to case',
        answers.ok == [:] && answers.one == ['nexusiqP': 'OIS did not return a password', 'sonar-token': 'another credential of the same step was not read from OIS']
                && answers.silent == ['sonar-token': 'the step that reads OIS gave no answer for it']
                && answers.thrown == ['sonar-token': 'script returned exit code 127', 'nexusiqP': 'script returned exit code 127']
                && answers.listed == [names: ['svc_bitbucket', 'sonar-token']] && answers.nothing == [names: []]
                && answers.refused == [failed: 'curl: (22) The requested URL returned error: 403'] && answers.blank == [failed: 'the step gave no answer']
                && answers.other == [failed: "unexpected answer '<html>proxy</html>'"],
        answers)

String loader = harness.run { utils().secretsLoader() } as String
FakeScript plain = new FakeScript()
FakeScript bound = new FakeScript()
bound.env.vars.DSO_SECRET_DIR = '/ws@tmp/dso-ois/step-1'
Map shells = harness.run {
    [off     : utils().secretsShell(plain, '#!/bin/bash\nset -euo pipefail\ncurl -u "$U:$P" x\n'),
     shebang : utils().secretsShell(bound, '#!/bin/bash\nset -euo pipefail\ncurl -u "$U:$P" x\n'),
     bare    : utils().secretsShell(bound, 'dotnet nuget push --api-key $KEY'),
     oneLine : utils().secretsShell(bound, '#!/bin/bash')]
} as Map
check('secretsShell: a script is unchanged without passwords read from OIS; with them the loader is its first line, or its second after a shebang',
        shells.off == '#!/bin/bash\nset -euo pipefail\ncurl -u "$U:$P" x\n'
                && shells.shebang == "#!/bin/bash\n${loader}\nset -euo pipefail\ncurl -u \"\$U:\$P\" x\n".toString()
                && shells.bare == "${loader}\ndotnet nuget push --api-key \$KEY".toString() && shells.oneLine == "#!/bin/bash\n${loader}\n".toString(),
        shells)

File work = File.createTempDir('dso-ois-', '')
Closure bash = { String text, Map env = [:] ->
    File file = new File(work, "script-${System.nanoTime()}.sh")
    file.text = text
    ProcessBuilder builder = new ProcessBuilder(text.startsWith('#!') ? ['bash', file.absolutePath] : ['bash', '-xe', file.absolutePath])
    builder.environment().putAll(env.collectEntries { k, v -> [(k as String): v as String] } as Map<String, String>)
    Process process = builder.start()
    StringBuffer out = new StringBuffer()
    StringBuffer err = new StringBuffer()
    process.waitForProcessOutput(out, err)
    [status: process.exitValue(), out: out.toString(), err: err.toString()]
}
try {
    File secrets = new File(work, 'step-1')
    secrets.mkdirs()
    new File(secrets, 'NIQ_USER').text = 'svc-nexusiq'
    new File(secrets, 'NIQ_PASS').text = 'p@ss "w0rd" $HOME \'x\' \\n'
    new File(secrets, '.err').text = 'hidden'
    Map traced = bash("${loader}\necho \"user=\$NIQ_USER\"\nprintf '%s' \"\$NIQ_PASS\" > '${work}/seen'\nenv | grep -c '^NIQ_' \n", [DSO_SECRET_DIR: secrets.absolutePath])
    Map strict = bash("#!/bin/bash\n${loader}\nset -euo pipefail\necho \"user=\$NIQ_USER\"\n", [DSO_SECRET_DIR: new File(work, 'empty-folder').with { it.mkdirs(); it.absolutePath }])
    Map unset = bash("#!/bin/bash\nset -euo pipefail\n${loader}\necho done\n")
    check('loader in bash: every file of the folder becomes an exported variable with its exact content, the trace of the shell is switched off before the first password is read, ' +
            'and an empty folder or no folder at all leaves the script running',
            traced.status == 0 && traced.out == 'user=svc-nexusiq\n2\n' && new File(work, 'seen').text == 'p@ss "w0rd" $HOME \'x\' \\n'
                    && !traced.err.contains('w0rd') && !traced.err.contains('svc-nexusiq')
                    && strict.status != 0 && strict.err.contains('NIQ_USER') && unset.status == 0 && unset.out == 'done\n',
            [traced, strict, unset])

    File base = new File(work, 'agent tmp/dso-ois')
    File certs = new File(base, 'certs')
    certs.mkdirs()
    ['PROXY_ASOCJenk.cert.pem', 'PROXY_ASOCJenk.key.pem'].each { new File(certs, it).text = 'pem' }
    new File(certs, 'PROXY_ASOCJenk.keypsw').text = 'key-password'
    File tool = new File(certs, 'get-a2a-password.sh')
    tool.text = '''#!/bin/bash
read -r KEYPASS
while getopts "a:c:k:A:p" opt; do
  case "$opt" in a) HOST="$OPTARG";; c) CERT="$OPTARG";; k) KEY="$OPTARG";; A) API="$OPTARG";; p) ;; esac
done
echo "$HOST|$(basename "$CERT")|$(basename "$KEY")|$KEYPASS|$API" >> "$(dirname "$0")/../calls.log"
case "$API" in
  KEY-SONAR) printf '%s' 'squ_token "quoted" $x' ;;
  KEY-BB) printf '%s' 'bb-password' ;;
  KEY-DENIED) echo '{"Code":60108,"Message":"Authorization error"}' ;;
  KEY-EMPTY) ;;
  *) echo "curl: (35) handshake failure" >&2; exit 35 ;;
esac
'''
    tool.setExecutable(true)
    new File(base, 'accounts.tsv').text = 'SVC_Bitbucket\tKEY-BB\nsonar-other\tKEY-OTHER\n'
    Map ois = settingsOf([oisHost: 'ois.bbh.example'])
    Closure fetch = { String folder, List steps -> bash(harness.run { binderType().fetchScript(base.absolutePath, folder, ois, steps) } as String) }
    String good = new File(base, 'step-7').absolutePath
    Map read = fetch(good, [[id: 'sonar-token', source: 'key', ref: 'KEY-SONAR', passwordVariable: 'SONAR_TOKEN', usernameVariable: '', username: ''],
                            [id: 'bitbucket-user', source: 'account', ref: 'svc_bitbucket', passwordVariable: 'BB_PASS', usernameVariable: 'BB_USER', username: 'svc_bitbucket']])
    List<String> toolCalls = new File(base, 'calls.log').readLines()
    String modes = bash("#!/bin/bash\nstat -c '%a' '${good}' '${good}/SONAR_TOKEN'\n").out
    check('fetch script in bash: a password is read with the A2A key of the map or with the key of the account found by its name, whatever its case, through get-a2a-password.sh with the host, ' +
            'the certificate, its key and the key password on standard input; each value is a file only its owner can read, and no password is printed',
            read.status == 0 && read.out == 'OK sonar-token\nOK bitbucket-user\n' && read.err == ''
                    && new File(good, 'SONAR_TOKEN').text == 'squ_token "quoted" $x' && new File(good, 'BB_PASS').text == 'bb-password' && new File(good, 'BB_USER').text == 'svc_bitbucket'
                    && new File(good).list().sort() == ['BB_PASS', 'BB_USER', 'SONAR_TOKEN'] && modes == '700\n600\n'
                    && toolCalls == ['ois.bbh.example|PROXY_ASOCJenk.cert.pem|PROXY_ASOCJenk.key.pem|key-password|KEY-SONAR',
                                     'ois.bbh.example|PROXY_ASOCJenk.cert.pem|PROXY_ASOCJenk.key.pem|key-password|KEY-BB'],
            [read, toolCalls, modes])
    String bad = new File(base, 'step-8').absolutePath
    Map refused = fetch(bad, [[id: 'sonar-token', source: 'key', ref: 'KEY-SONAR', passwordVariable: 'SONAR_TOKEN', usernameVariable: '', username: ''],
                              [id: 'denied', source: 'key', ref: 'KEY-DENIED', passwordVariable: 'A', usernameVariable: '', username: ''],
                              [id: 'empty', source: 'key', ref: 'KEY-EMPTY', passwordVariable: 'B', usernameVariable: '', username: ''],
                              [id: 'down', source: 'key', ref: 'KEY-DOWN', passwordVariable: 'C', usernameVariable: '', username: ''],
                              [id: 'unknown', source: 'account', ref: 'nobody', passwordVariable: 'D', usernameVariable: '', username: 'nobody']])
    check('fetch script in bash: an answer of OIS that is an error, an empty answer, a failed call and an account that is not listed are each named without the text OIS sent, ' +
            'and the folder is removed with the passwords that were read, so the step falls back as a whole',
            refused.status == 0 && refused.out == 'OK sonar-token\nFAIL denied OIS did not return a password\nFAIL empty OIS did not return a password\n' +
                    'FAIL down OIS did not return the password (curl: (35) handshake failure )\nFAIL unknown the account nobody is not among the accounts the certificate may retrieve\n'
                    && !new File(bad).exists() && !refused.out.contains('60108'),
            refused)

    File bin = new File(work, 'bin')
    bin.mkdirs()
    File curl = new File(bin, 'curl')
    curl.text = '''#!/bin/bash
echo "$*" >> "$FAKE_CURL_LOG"
URL="${@: -1}"
case "$FAKE_CURL_MODE:$URL" in
  ok:*/A2ARegistrations) echo '[{"Id": 4, "AppName": "DevSecOps"}, {"Id": 9, "AppName": "Other"}]' ;;
  ok:*/A2ARegistrations/4/RetrievableAccounts) echo '[{"AccountName": "SVC_Bitbucket", "ApiKey": "KEY-BB", "AssetName": "bitbucket"}, {"AccountName": "sonar-token", "ApiKey": "KEY-SONAR"}, {"AccountName": "off", "ApiKey": "KEY-OFF", "AccountDisabled": true}]' ;;
  ok:*/A2ARegistrations/9/RetrievableAccounts) echo '[{"AccountName": "sonar-token", "ApiKey": "KEY-SONAR-2"}, {"AccountName": "nokey"}]' ;;
  denied:*) echo "curl: (22) The requested URL returned error: 403" >&2; exit 22 ;;
  html:*) echo '<html>login</html>' ;;
  half:*/A2ARegistrations) echo '[{"Id": 4}]' ;;
  half:*) echo "curl: (28) Operation timed out" >&2; exit 28 ;;
esac
'''
    curl.setExecutable(true)
    File curlLog = new File(work, 'curl.log')
    Closure lookup = { String mode, Map settings ->
        curlLog.text = ''
        new File(base, 'accounts.tsv').delete()
        bash(harness.run { binderType().lookupScript(base.absolutePath, settings) } as String,
                [PATH: "${bin.absolutePath}:${System.getenv('PATH')}".toString(), FAKE_CURL_MODE: mode, FAKE_CURL_LOG: curlLog.absolutePath])
    }
    Map found = lookup('ok', ois)
    String table = new File(base, 'accounts.tsv').text
    List<String> curlCalls = curlLog.readLines()
    check('lookup script in bash: the A2A registrations and their retrievable accounts are read from the core service of OIS with the certificate, a disabled account and one without a key are left out, ' +
            'the names are printed without their keys and the keys stay in a file on the agent',
            found.status == 0 && found.out == 'OK\nSVC_Bitbucket\nsonar-token\n' && found.err == ''
                    && table == 'SVC_Bitbucket\tKEY-BB\nsonar-token\tKEY-SONAR\nsonar-token\tKEY-SONAR-2\n'
                    && curlCalls.size() == 3 && curlCalls[0].endsWith('https://ois.bbh.example/service/core/v4/A2ARegistrations')
                    && curlCalls[0].contains("--cert ${certs.absolutePath}/PROXY_ASOCJenk.cert.pem --key ${certs.absolutePath}/PROXY_ASOCJenk.key.pem --pass key-password".toString())
                    && curlCalls[0].startsWith('-sS --fail --max-time 30 --cert ')
                    && curlCalls[1].endsWith('/service/core/v4/A2ARegistrations/4/RetrievableAccounts') && curlCalls[2].endsWith('/A2ARegistrations/9/RetrievableAccounts'),
            [found, table, curlCalls])
    Map trusted = lookup('ok', ois + [caBundle: '/etc/pki/bbh ca.pem'])
    String withBundle = curlLog.readLines()[0]
    Map insecure = lookup('ok', ois + [insecure: true])
    String withoutCheck = curlLog.readLines()[0]
    check('lookup script in bash: platform.ois.caBundle is given to curl as the CA file, and only platform.ois.insecure: true switches the check of the OIS certificate off',
            trusted.status == 0 && withBundle.startsWith('-sS --fail --max-time 30 --cacert /etc/pki/bbh ca.pem --cert ')
                    && insecure.status == 0 && withoutCheck.startsWith('-sS --fail --max-time 30 -k --cert ') && !curlCalls[0].contains(' -k '),
            [withBundle, withoutCheck])
    Map denied = lookup('denied', ois)
    Map html = lookup('html', ois)
    Map half = lookup('half', ois)
    check('lookup script in bash: a refused request, an answer that is not a list of registrations and accounts that cannot be read end with FAIL and the reason, and leave no list of accounts behind',
            denied.status == 0 && denied.out == 'FAIL curl: (22) The requested URL returned error: 403 \n'
                    && html.out == 'FAIL OIS did not answer with a list of A2A registrations\n'
                    && half.out == 'FAIL the accounts of the A2A registration 4 could not be read: curl: (28) Operation timed out \n' && !new File(base, 'accounts.tsv').exists(),
            [denied, html, half])
} finally {
    work.deleteDir()
}

List<String> certificateFiles = ['PROXY_ASOCJenk.cert.pem', 'PROXY_ASOCJenk.key.pem', 'PROXY_ASOCJenk.keypsw', 'get-a2a-password.sh']
Closure agent = { Map spec ->
    FakeScript j = new FakeScript()
    j.env.vars.putAll([WORKSPACE: '/ws', BUILD_NUMBER: '31'])
    if (spec.windows) j.unix = false
    if (spec.certificate != false) certificateFiles.each { j.resources["a2a-certs/${it}".toString()] = "fake ${it}".toString() }
    j.missingCredentials.addAll((spec.missing ?: []) as List)
    j.shHandler = { Map a ->
        String label = String.valueOf(a.label ?: '')
        String text = String.valueOf(a.script ?: '')
        if (label == 'OIS: list the accounts the certificate may retrieve') {
            if (spec.lookupThrows) throw new FakeAbort('script returned exit code 127')
            return spec.accounts == null ? 'FAIL curl: (22) The requested URL returned error: 403' : 'OK\n' + (spec.accounts as List).join('\n') + '\n'
        }
        if (label.startsWith('OIS: read ')) {
            String folder = (text =~ /(?m)^DIR='([^']+)'$/)[0][1]
            StringBuilder out = new StringBuilder()
            (text =~ /(?m)^bind '([^']*)' (key|account) '([^']*)' '([^']*)' '([^']*)' '([^']*)'$/).each { List m ->
                if (((spec.refused ?: []) as List).contains(m[1])) {
                    out.append("FAIL ${m[1]} OIS did not return a password\n")
                    return
                }
                j.files["${folder}/${m[4]}".toString()] = "ois-${m[4]}".toString()
                if (m[5]) j.files["${folder}/${m[5]}".toString()] = m[6] as String
                out.append("OK ${m[1]}\n")
            }
            return out.toString()
        }
        if (label == 'OIS: remove the passwords of this step') {
            String folder = (text =~ /rm -rf -- '([^']+)'/)[0][1]
            j.files.keySet().removeAll { it.startsWith(folder + '/') }
        }
        return a.returnStdout ? '' : null
    }
    Object state = harness.run { harness.type('com.bbh.core.PipelineState').newInstance() }
    harness.run { state.platform = (spec.platform ?: [:]) as Map }
    Object binder = harness.run { binderType().newInstance(j, state) }
    [j: j, state: state, binder: binder]
}
Closure bindWith = { Map a, List bindings ->
    FakeScript j = a.j as FakeScript
    Map seen = [:]
    String error = ''
    try {
        harness.run {
            a.binder.bind(bindings) {
                seen.folder = j.env.DSO_SECRET_DIR
                seen.fromOis = a.binder.fromOis()
                bindings.each { Map b ->
                    [b.variable, b.usernameVariable, b.passwordVariable].findAll { it }.each { seen[it as String] = a.binder.read(it as String, j.env."${it}") }
                }
                j.sh(label: 'use', script: harness.type('com.bbh.utils.BuildUtils').secretsShell(j, '#!/bin/bash\ncurl x\n'))
            }
        }
    } catch (Throwable t) {
        error = t.message
    }
    seen.error = error
    seen
}
Closure oisLog = { Map a -> (a.j as FakeScript).log.findAll { it.contains('[OIS]') } }
Closure labels = { Map a -> (a.j as FakeScript).calls.findAll { it.startsWith('sh [OIS: ') }.collect { (it =~ /^sh \[(OIS: [^\]]*)\]/)[0][1] as String } }
Closure jenkinsCalls = { Map a -> (a.j as FakeScript).calls.findAll { it.startsWith('withCredentials ') } }
List token = [[id: 'sonar-token', variable: 'SONAR_TOKEN']]
List login = [[id: 'nexusiqP', usernameVariable: 'NIQ_USER', passwordVariable: 'NIQ_PASS']]
String missingCertificate = '[OIS] The A2A certificate PROXY_ASOCJenk is not among the resources of this library release (resources/a2a-certs: PROXY_ASOCJenk.cert.pem, ' +
        'PROXY_ASOCJenk.key.pem, PROXY_ASOCJenk.keypsw, get-a2a-password.sh) - every credential is read from the Jenkins credentials'

Map bare = agent([certificate: false])
Map bareFirst = bindWith(bare, token)
Map bareSecond = bindWith(bare, login)
check('binder, a library release without the A2A certificate: the lookup is tried by default, the missing certificate is named once, and every credential comes from the Jenkins credentials as before',
        bareFirst.error == '' && bareFirst.fromOis == false && bareFirst.SONAR_TOKEN == 'fake-SONAR_TOKEN' && bareSecond.NIQ_USER == 'fake-NIQ_USER' && bareSecond.NIQ_PASS == 'fake-NIQ_PASS'
                && oisLog(bare) == [missingCertificate] && labels(bare) == [] && jenkinsCalls(bare) == ['withCredentials [sonar-token]', 'withCredentials [nexusiqP]']
                && (bare.j as FakeScript).calls.last() == 'sh [use] #!/bin/bash\ncurl x\n',
        [bareFirst, bareSecond, oisLog(bare), (bare.j as FakeScript).calls])

Map off = agent([platform: [ois: [enabled: false]]])
bindWith(off, token)
bindWith(off, login)
Map windows = agent([windows: true])
bindWith(windows, token)
bindWith(windows, login)
check('binder, platform.ois.enabled: false or a Windows agent: one line says that the credentials are read from Jenkins, and nothing of OIS runs',
        oisLog(off) == ['[OIS] platform.ois.enabled: false - every credential is read from the Jenkins credentials'] && labels(off) == [] && jenkinsCalls(off).size() == 2
                && oisLog(windows) == ['[OIS] Windows agent: the credentials are read from the Jenkins credentials, as the lookup in OIS runs on Linux agents']
                && labels(windows) == [] && jenkinsCalls(windows).size() == 2,
        [oisLog(off), oisLog(windows)])

Map keyed = agent([platform: [oisHost: 'ois.bbh.example', ois: [credentials: ['sonar-token': 'KEY-SONAR', 'nexusiqP': [apiKey: 'KEY-NIQ', username: 'svc-nexusiq']]]]])
Map keyedToken = bindWith(keyed, token)
Map keyedLogin = bindWith(keyed, login)
FakeScript keyedJenkins = keyed.j as FakeScript
String readScript = keyedJenkins.calls.find { it.startsWith('sh [OIS: read sonar-token] ') }
String loaderLine = harness.run { utils().secretsLoader() } as String
check('binder, an A2A key in platform.ois.credentials: the certificate is written once to a folder outside the workspace, the password is read on the agent into a folder of its own, ' +
        'the step sees only the path of that folder, its script loads the values, the folder is removed after the step, no Jenkins credential is asked for, and no value read from OIS is in a step or a log line',
        keyedToken.error == '' && keyedToken.fromOis == true && keyedToken.SONAR_TOKEN == 'ois-SONAR_TOKEN' && (keyedToken.folder as String) ==~ /\/ws@tmp\/dso-ois\/step-31-1-\d+/
                && keyedLogin.NIQ_USER == 'svc-nexusiq' && keyedLogin.NIQ_PASS == 'ois-NIQ_PASS' && (keyedLogin.folder as String) ==~ /\/ws@tmp\/dso-ois\/step-31-2-\d+/
                && jenkinsCalls(keyed) == [] && keyedJenkins.env.DSO_SECRET_DIR == null
                && !(keyedJenkins.calls + keyedJenkins.log).any { it.contains('ois-SONAR_TOKEN') || it.contains('ois-NIQ_PASS') }
                && labels(keyed) == ['OIS: prepare the folder of the A2A certificate', 'OIS: protect the A2A certificate', 'OIS: read sonar-token', 'OIS: remove the passwords of this step',
                                     'OIS: read nexusiqP', 'OIS: remove the passwords of this step']
                && certificateFiles.every { keyedJenkins.files["/ws@tmp/dso-ois/certs/${it}".toString()] == "fake ${it}".toString() }
                && !keyedJenkins.files.keySet().any { it.contains('/step-31-') }
                && readScript.contains("bind 'sonar-token' key 'KEY-SONAR' 'SONAR_TOKEN' '' ''\n") && readScript.contains("-a 'ois.bbh.example' ")
                && keyedJenkins.calls.count { it == "sh [use] #!/bin/bash\n${loaderLine}\ncurl x\n".toString() } == 2
                && keyedJenkins.calls.count { it.startsWith('withEnv [DSO_SECRET_DIR=/ws@tmp/dso-ois/step-31-') } == 2
                && oisLog(keyed) == ['[OIS] sonar-token: read from OIS on ois.bbh.example (the A2A key of platform.ois.credentials)',
                                     '[OIS] nexusiqP: read from OIS on ois.bbh.example (the A2A key of platform.ois.credentials)'],
        [keyedToken, keyedLogin, labels(keyed), oisLog(keyed)])

Map named = agent([accounts: ['SVC_Bitbucket', 'Sonar-Token'], platform: [ois: [credentials: ['bitbucket-user': [account: 'svc_bitbucket']]]]])
Map namedToken = bindWith(named, token)
Map namedLogin = bindWith(named, [[id: 'bitbucket-user', usernameVariable: 'BB_USER', passwordVariable: 'BB_PASS']])
Map namedMissing = bindWith(named, login)
Map namedAgain = bindWith(named, login)
check('binder, no A2A key: the accounts the certificate may retrieve are listed once in the build, a credential is read from the account named like its ID or like account: of the map, ' +
        'the name of the account is the user, and a credential without such an account is named once and comes from Jenkins',
        namedToken.SONAR_TOKEN == 'ois-SONAR_TOKEN' && namedLogin.BB_USER == 'svc_bitbucket' && namedLogin.BB_PASS == 'ois-BB_PASS'
                && !((named.j as FakeScript).calls + (named.j as FakeScript).log).any { it.contains('ois-SONAR_TOKEN') || it.contains('ois-BB_PASS') }
                && namedMissing.fromOis == false && namedMissing.NIQ_PASS == 'fake-NIQ_PASS' && namedAgain.NIQ_PASS == 'fake-NIQ_PASS'
                && labels(named).count { it == 'OIS: list the accounts the certificate may retrieve' } == 1
                && jenkinsCalls(named) == ['withCredentials [nexusiqP]', 'withCredentials [nexusiqP]']
                && oisLog(named) == ['[OIS] 2 account(s) may be retrieved on qcoisapi.bbh.com with the certificate PROXY_ASOCJenk: svc_bitbucket, sonar-token',
                                     '[OIS] sonar-token: read from OIS on qcoisapi.bbh.com (the account sonar-token, found by its name)',
                                     '[OIS] bitbucket-user: read from OIS on qcoisapi.bbh.com (the account svc_bitbucket, found by its name)',
                                     '[OIS] nexusiqP: no A2A key in platform.ois.credentials and no account named nexusiqP among the 2 that the certificate PROXY_ASOCJenk may retrieve - the Jenkins credentials are used'],
        [namedToken, namedLogin, namedMissing, oisLog(named), labels(named)])

Map unlisted = agent([:])
Map unlistedToken = bindWith(unlisted, token)
bindWith(unlisted, token)
bindWith(unlisted, login)
Map thrown = agent([lookupThrows: true])
bindWith(thrown, token)
check('binder, the accounts cannot be listed: the [WARN] names the host, the certificate and the reason once, every credential without an A2A key is named once and comes from Jenkins',
        unlistedToken.error == '' && unlistedToken.SONAR_TOKEN == 'fake-SONAR_TOKEN' && jenkinsCalls(unlisted).size() == 3
                && labels(unlisted).count { it == 'OIS: list the accounts the certificate may retrieve' } == 1
                && oisLog(unlisted) == ['[WARN] [OIS] The accounts that the certificate PROXY_ASOCJenk may retrieve could not be listed on qcoisapi.bbh.com (curl: (22) The requested URL returned error: 403) - ' +
                                                'falling back: a credential without an A2A key in platform.ois.credentials is read from the Jenkins credentials',
                                        '[OIS] sonar-token: no A2A key in platform.ois.credentials and the accounts of the certificate could not be listed - the Jenkins credentials are used',
                                        '[OIS] nexusiqP: no A2A key in platform.ois.credentials and the accounts of the certificate could not be listed - the Jenkins credentials are used']
                && oisLog(thrown)[0].contains('could not be listed on qcoisapi.bbh.com (script returned exit code 127)') && jenkinsCalls(thrown) == ['withCredentials [sonar-token]'],
        [oisLog(unlisted), oisLog(thrown)])

Map refusing = agent([refused: ['nexusiqP'], missing: ['bitbucket-user'],
                      platform: [ois: [lookupByAccountName: false, insecure: 'maybe',
                                       credentials: ['sonar-token': 'KEY-SONAR', 'nexusiqP': [apiKey: 'KEY-NIQ', username: 'svc-nexusiq'], 'influx-user': 'KEY-INFLUX']]]])
Map refusedPair = bindWith(refusing, token + login)
Map noUsername = bindWith(refusing, [[id: 'influx-user', usernameVariable: 'U', passwordVariable: 'P']])
Map nowhere = bindWith(refusing, [[id: 'bitbucket-user', variable: 'BB_TOKEN']])
check('binder, the fallbacks: a step with a credential OIS does not return falls back as a whole with a [WARN] for each credential, a user and password credential without a username in the map ' +
        'and a credential without a key when the lookup by name is off name the reason, a wrong setting is named once, and a credential that Jenkins does not have either fails as before',
        refusedPair.fromOis == false && refusedPair.SONAR_TOKEN == 'fake-SONAR_TOKEN' && refusedPair.NIQ_PASS == 'fake-NIQ_PASS'
                && noUsername.U == 'fake-U' && nowhere.error == "Could not find credentials entry with ID 'bitbucket-user'"
                && jenkinsCalls(refusing) == ['withCredentials [sonar-token, nexusiqP]', 'withCredentials [influx-user]', 'withCredentials [bitbucket-user]']
                && !labels(refusing).contains('OIS: list the accounts the certificate may retrieve')
                && oisLog(refusing) == ["[WARN] [OIS] platform.ois.insecure: 'maybe' is neither true nor false - the default false is used",
                                        '[WARN] [OIS] sonar-token: another credential of the same step was not read from OIS - falling back to the Jenkins credentials',
                                        '[WARN] [OIS] nexusiqP: OIS did not return a password - falling back to the Jenkins credentials',
                                        '[OIS] influx-user: platform.ois.credentials.influx-user has an A2A key and no username, which a credential of a user and a password needs, as OIS returns the password only - the Jenkins credentials are used',
                                        '[OIS] bitbucket-user: no A2A key in platform.ois.credentials, and platform.ois.lookupByAccountName is false - the Jenkins credentials are used'],
        [refusedPair, noUsername, nowhere, oisLog(refusing), jenkinsCalls(refusing)])

Map switchedOff = agent([accounts: ['sonar-token', 'nexusiqP'], platform: [ois: [credentials: ['sonar-token': false]]]])
Map offToken = bindWith(switchedOff, token)
Map offAgain = bindWith(switchedOff, token)
Map stillRead = bindWith(switchedOff, login)
check('binder, platform.ois.credentials.<ID>: false: that credential is read from Jenkins without a request to OIS and the console says so once, while the other credentials are still looked up in OIS',
        offToken.fromOis == false && offToken.SONAR_TOKEN == 'fake-SONAR_TOKEN' && offAgain.SONAR_TOKEN == 'fake-SONAR_TOKEN'
                && stillRead.fromOis == true && stillRead.NIQ_PASS == 'ois-NIQ_PASS' && stillRead.NIQ_USER == 'nexusiqP'
                && jenkinsCalls(switchedOff) == ['withCredentials [sonar-token]', 'withCredentials [sonar-token]']
                && oisLog(switchedOff).take(1) == ['[OIS] sonar-token: platform.ois.credentials.sonar-token is false - the Jenkins credentials are used']
                && oisLog(switchedOff).count { it.contains('sonar-token: platform.ois.credentials.sonar-token is false') } == 1
                && labels(switchedOff).take(1) == ['OIS: prepare the folder of the A2A certificate'],
        [offToken, stillRead, oisLog(switchedOff), labels(switchedOff), jenkinsCalls(switchedOff)])

println "\n${failures == 0 ? 'ALL OIS CREDENTIAL SCENARIOS PASSED' : failures + ' OIS CREDENTIAL SCENARIO CHECK(S) FAILED'}"
System.exit(failures == 0 ? 0 : 1)
