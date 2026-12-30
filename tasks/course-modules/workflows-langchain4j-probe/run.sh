#!/bin/bash
# The probes behind workflows-langchain4j-plan.md: throwaway code, kept so that its numbers can be checked. No key is needed or read.
# Their saved output is in raw/, the marks set before the runs in marks.md.
#
# The plan's design as it ran (sketch/), without a model:
#   run.sh sketch ChainChecks | RouteChecks | ReviewChecks | LoopChecks | MeterChecks | PromptChecks | DraftChecks
#   run.sh sketch Defaults                  what LangChain4j does by itself
#   breaks.py                               takes out one guarantee after the other; a check has to go red
#
# The same against qwen3.5:4b on Ollama (wrap these in machine-lock.py probe). "documented" is the tutorial's form, "ours" the plan's:
#   run.sh sketch LiveRoute tutorial|fair|strongest|ours wordings|heldout 8 default|0
#   run.sh sketch LiveChain documented|ours museum|heldout 8 default|0 [compass]
#   run.sh sketch LiveReview documented|ours 8 [default]
#   run.sh sketch LiveLoop documented|ours cards-good-plain,tolm-good 8
#
# LangChain4j beside the hand-written modules' own classes: run.sh prompt-chaining LiveChain heldout | routing LiveRoute | parallelization LiveParallel
# More about the framework, against a stub server: run.sh Failures | Parallel | RoutesAndTools | Gates | ToolErrors | SharedModelField
#
# Needs a JDK 25 on the PATH.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../../.." && pwd)
[[ -f $HERE/classpath/build/classpath.txt ]] || "$ROOT/gradlew" -q -p "$HERE/classpath" classpath
CP=$(cat "$HERE/classpath/build/classpath.txt")
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
compile() { javac -parameters -nowarn -proc:none -d "$OUT" -cp "$CP" "$@"; }
if [[ $1 == sketch ]]; then
  shift; PATTERNS=$ROOT/agentic-patterns
  compile $(find "$HERE/sketch" -name '*.java')
  cp "$PATTERNS"/prompt-chaining/src/{main/resources/museum,test/resources/held-out}.yaml "$PATTERNS"/reflection/src/main/resources/{briefs,drafts}.yaml "$OUT"
  cp "$PATTERNS/parallelization/src/main/resources/contract/fulfilment-agreement.md" "$OUT/contract.md"
  cp "$HERE/sketch/logback.xml" "$OUT"; cd "$OUT"
  CLASS=$(sed -n 's/^package \(.*\);/\1/p' "$HERE/sketch/probe/$1.java").$1
elif [[ -d $ROOT/agentic-patterns/$1 ]]; then
  MODULE=$ROOT/agentic-patterns/$1; shift
  PACKAGE=com.agenticsystemdesign.$(basename "$MODULE" | tr -d -)
  compile $(find "$MODULE/src/main/java" -name '*.java') $(grep -l "^package $PACKAGE\." "$HERE"/live/*.java)
  cp -R "$MODULE/src/main/resources/." "$OUT"; cp "$MODULE"/src/test/resources/*.yaml "$OUT" 2>/dev/null || true
  CLASS=$(sed -n 's/^package \(.*\);/\1/p' "$HERE/live/$1.java").$1
else
  compile "$HERE"/stub/*.java
  CLASS=$1
fi
shift
env -u ANTHROPIC_API_KEY -u ANT_API_KEY java -cp "$OUT:$CP" "$CLASS" "$@"
