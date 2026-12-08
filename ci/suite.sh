#!/usr/bin/env bash
cd "$(dirname "$0")/.." || exit 1
mkdir -p build/ci/junit
[ -f build/ci/env.sh ] && . build/ci/env.sh
env -u RECORD_GOLDEN bash test/run-all.sh 2>&1 | tee build/ci/run-all.log
status=${PIPESTATUS[0]}
python3 -I ci/junit.py build/ci/run-all.log build/ci/junit/run-all.xml || status=1
bash ci/generated-files.sh || status=1
exit $status
