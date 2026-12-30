#!/bin/bash
# The probes behind workflows-langchain4j-plan.md: throwaway code, kept so that its numbers can be checked. No key is needed or read.
#
#   run.sh Failures          what an error, a retry and a log line show (made-up keys, a stub server)
#   run.sh Parallel          a failing and a hanging branch, a budget, a loop that never passes, votes, building a graph per run
#   run.sh RoutesAndTools    several conditions at once, tools, a pool that is shut down, an interrupted caller, a hang-up
#   run.sh Gates             a gate that returns our own type, hidden pitfalls of schemas, listeners, skipped agents
#   run.sh ToolErrors | ClaudeRequest | SharedModelField
#
# Against qwen3.5:4b on Ollama, beside the hand-written modules' own classes (wrap these in machine-lock.py probe):
#   run.sh prompt-chaining LiveChain museum compass,barograph,telescope      run.sh prompt-chaining LiveChain heldout
#   run.sh prompt-chaining PrintedGate       (no model: the plan's gate with MockChatModel)
#   run.sh routing LiveRoute                 run.sh routing LivePlainRoute
#   run.sh parallelization LiveParallel
#   run.sh reflection LiveReflect cards-good-plain,tolm-good,...    run.sh reflection LiveTutorialLoop cards-good-plain,... 2
#
# Needs a JDK 25 on the PATH.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../../.." && pwd)
[[ -f $HERE/classpath/build/classpath.txt ]] || "$ROOT/gradlew" -q -p "$HERE/classpath" classpath
CP=$(cat "$HERE/classpath/build/classpath.txt")
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
if [[ -d $ROOT/agentic-patterns/$1 ]]; then
  MODULE=$ROOT/agentic-patterns/$1; shift
  PACKAGE=com.agenticsystemdesign.$(basename "$MODULE" | tr -d -)
  javac -parameters -nowarn -proc:none -d "$OUT" -cp "$CP" $(find "$MODULE/src/main/java" -name '*.java') $(grep -l "^package $PACKAGE\." "$HERE"/live/*.java)
  cp -R "$MODULE/src/main/resources/." "$OUT"; cp "$MODULE"/src/test/resources/*.yaml "$OUT" 2>/dev/null || true
  CLASS=$(sed -n 's/^package \(.*\);/\1/p' "$HERE/live/$1.java").$1
else
  javac -parameters -nowarn -proc:none -d "$OUT" -cp "$CP" "$HERE"/stub/*.java
  CLASS=$1
fi
shift
env -u ANTHROPIC_API_KEY -u ANT_API_KEY java -cp "$OUT:$CP" "$CLASS" "$@"
