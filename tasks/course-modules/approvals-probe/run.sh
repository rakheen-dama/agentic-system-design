#!/bin/bash
# The probes behind approvals-plan.md: throwaway code, kept so that its numbers can be checked. No key is needed or read.
#   run.sh LcTools | LcSteps | SpringAi              the documented forms (documented/), without a model
#   run.sh sketch <class> [arguments]                the plan's design (sketch/); wrap Live* in machine-lock.py probe
# Saved output is in raw/, the marks set before the runs in marks.md. Needs a JDK 25 on the PATH.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../../.." && pwd)
LIB=langchain4j; [[ $1 == SpringAi ]] && LIB=springai
[[ -f $HERE/classpath/build/$LIB.txt ]] || "$ROOT/gradlew" -q -p "$HERE/classpath" "$LIB-classpath"
CP=${CLASSPATH_FILE:+$(cat "$CLASSPATH_FILE")}; CP=${CP:-$(cat "$HERE/classpath/build/$LIB.txt")}
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
if [[ $1 == sketch ]]; then
  shift
  javac -parameters -nowarn -proc:none -d "$OUT" -cp "$CP" $(find "$HERE/sketch" -name '*.java')
  find "$HERE/sketch" -maxdepth 1 -type f ! -name '*.java' -exec cp {} "$OUT" \;
  CLASS=$(sed -n 's/^package \(.*\);/\1./p' "$(find "$HERE/sketch" -name "$1.java")")$1
else
  javac -parameters -nowarn -proc:none -d "$OUT" -cp "$CP" "$HERE/documented/$1.java"
  CLASS=$1
fi
shift
cp "$HERE/logback.xml" "$OUT"
env -u ANTHROPIC_API_KEY -u ANT_API_KEY java -cp "$OUT:$CP" "$CLASS" "$@"
