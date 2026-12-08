#!/usr/bin/env bash
cd "$(dirname "$0")/.." || exit 1
mkdir -p build/ci/junit
[ -f build/ci/env.sh ] && . build/ci/env.sh
bash tools/check-shared-files.sh --junit build/ci/junit/shared-files.xml "$@"
