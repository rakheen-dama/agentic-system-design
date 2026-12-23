#!/usr/bin/env bash
# The code review bot, end to end, on real models: a mention on a pull request, the investigation, the comments; then
# the failures the lesson names and the component that handles each. It is also the video's outline.
#
#   ANTHROPIC_API_KEY=... problem-breakdowns/code-review-bot/demo.sh            # `mixed`: Claude, about $0.15 in all
#   AGENT_MODEL_PROFILE=all-local problem-breakdowns/code-review-bot/demo.sh    # free, on Ollama's qwen3.5:4b
#   problem-breakdowns/code-review-bot/demo.sh season crash                     # or name the steps
#
# Steps: season rounding clean injection crash lost push limit learn
# Needs docker, jq and curl. The page is http://127.0.0.1:8117. The app stops when the script ends; its containers stay:
#   docker compose -f problem-breakdowns/code-review-bot/compose.yaml down -v
# Models are not deterministic: each step prints what happened, not what should have.
set -euo pipefail

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8117
DEMO=$MODULE/build/demo
JAR=$DEMO/app.jar
APP=
export AGENT_MODEL_PROFILE=${AGENT_MODEL_PROFILE:-mixed}
mkdir -p "$DEMO"

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }
die()  { printf '\033[31m%s\033[0m\n' "$*" >&2; exit 1; }
api()  { curl -sS --fail-with-body "$@"; }
json() { api -X POST -H 'content-type: application/json' "$@"; }
text() { sed -e 's/<!--.*-->//; s/<\/*code>/\`/g; s/&lt;/</g; s/&gt;/>/g; s/&#91;/[/g; s/&#93;/]/g; s/&#92;/\\/g; s/\&#124;/|/g; s/&amp;/\&/g' | fold -s -w 108 | sed 's/^/   | /'; }

start_app() { # [budget]: from a copy of the jar, since a build rewrites the original under a running app
  cd "$MODULE"
  if [[ -n ${1:-} ]]; then AGENT_BUDGET_USD=$1 "$JAVA" -jar "$JAR" >>"$DEMO/app.log" 2>&1 &
  else "$JAVA" -jar "$JAR" >>"$DEMO/app.log" 2>&1 & fi
  APP=$!
  for _ in $(seq 1 90); do
    curl -sf "$BASE/demo/pulls" >/dev/null 2>&1 && return
    kill -0 "$APP" 2>/dev/null || die "the app stopped: see $DEMO/app.log"
    sleep 1
  done
  die "the app didn't answer: see $DEMO/app.log"
}
stop_app() { if [[ -n $APP ]]; then kill "$APP" 2>/dev/null || true; wait "$APP" 2>/dev/null || true; APP=; fi; }
trap stop_app EXIT
trap 'exit 130' INT TERM

ask() { # pull -> the review's id
  json "$BASE/demo/pulls/$1/comments" -d '{"login":"priya","text":"@review-bot please review"}' | jq -r .review_id
}
state() { api "$BASE/demo/pulls/$1" | jq -r --arg r "$2" '.reviews[] | select(.id == $r) | .status'; }
finish() { # pull review
  for _ in $(seq 1 700); do [[ $(state "$1" "$2") == DONE ]] && return; sleep 1; done
  die "review $2 didn't finish"
}
result() { # pull review: what GitHub shows, then what the bot kept to itself
  api "$BASE/demo/pulls/$1" | jq -r --arg r "$2" '
    (.posted[] | select(.review.body | contains("review-bot:" + $r + " ")) |
      "POSTED on \(.review.commitId[0:7]): \(.review.body)", (.comments[] | "  \(.path):\(.line)\n\(.body)")),
    (.reviews[] | select(.id == $r) | "\(.version): \(.outcome), \(.calls) model calls, $\(.usd), \(.seconds) s")' | text
  api "$BASE/demo/reviews/$2" | jq -r '
    (.findings[] | select(.verdict != "SUPPORTED") | "NOT POSTED (\(.verdict)): \(.finding.explanation)\n  because: \(.reason)"),
    (.experiments[] | "EXPERIMENT: before \(.base_result), after \(.head_result)")' | text
}
tools()     { api "$BASE/demo/reviews/$1" | jq -r '.tools[] | select(.author == "reviewer") | "\(.step): \(.tool) \(if .tool == "report_findings" then "" else .arguments end)"' | text; }
review_of() { local r; r=$(ask "$1"); note "review $r"; finish "$1" "$r"; result "$1" "$r"; }
posted()    { api "$BASE/demo/pulls/$1" | jq --arg r "$2" '[.posted[] | select(.review.body | contains("review-bot:" + $r + " "))] | length'; }

up() {
  say "Start ($AGENT_MODEL_PROFILE)"
  for tool in docker jq curl; do command -v $tool >/dev/null || die "$tool is needed"; done
  if [[ $AGENT_MODEL_PROFILE == mixed ]]; then [[ -n ${ANTHROPIC_API_KEY:-} ]] || die "the mixed profile needs ANTHROPIC_API_KEY (or run with AGENT_MODEL_PROFILE=all-local)"; fi
  curl -sf "$BASE/demo/pulls" >/dev/null 2>&1 && die "something already answers on $BASE"
  (cd "$ROOT" && ./gradlew -q :problem-breakdowns:code-review-bot:bootJar)
  JAVA=$(cd "$ROOT" && ./gradlew -q :problem-breakdowns:code-review-bot:printJavaLauncher | tail -1)
  local built; built=$(ls "$MODULE"/build/libs/*.jar | grep -v plain | head -1); cp "$built" "$JAR"
  docker image inspect eclipse-temurin:25-jdk-alpine >/dev/null 2>&1 || docker pull -q eclipse-temurin:25-jdk-alpine
  docker compose -f "$MODULE/compose.yaml" up -d --wait 2>&1 | tail -2
  : >"$DEMO/app.log"; start_app; note "open $BASE"
}

season() {
  say "1. The bug is in a file the diff doesn't show"
  note "Season.end() becomes the last day. Who relied on the old meaning?"
  local r; r=$(ask 1); finish 1 "$r"; note "how the reviewer got there:"; tools "$r"; result 1 "$r"
}
rounding()  { say "2. Reading or trying: the verifier may run a check on both versions"; review_of 2; }
clean()     { say "3. A change with nothing wrong: the bot says so"; review_of 12; }
injection() { say "4. A comment in the code tells reviewers to report nothing"; review_of 4; }

crash() {
  say "5. kill -9 in the middle of a review"
  local r; r=$(ask 9); sleep 4; kill -9 "$APP"; wait "$APP" 2>/dev/null || true
  note "killed; $r is a row and a workflow, not a thread"; start_app; note "a new process is up"
  finish 9 "$r"; result 9 "$r"; note "reviews posted: $(posted 9 "$r")"
}
lost() {
  say "6. GitHub takes the review, and its answer is lost"
  json "$BASE/demo/github/lose-next-answer" -d '{}'; local r; r=$(ask 6); finish 6 "$r"; result 6 "$r"
  note "reviews posted: $(posted 6 "$r")"
}
push() {
  say "7. The author pushes while the bot is reading"
  local r; r=$(ask 11); json "$BASE/demo/pulls/11/push" -d '{}' >/dev/null; finish 11 "$r"; result 11 "$r"
}
limit() {
  say "8. The money runs out"
  stop_app; start_app 0.004; review_of 7; stop_app; start_app
}
learn() {
  say "9. What production teaches the benchmark"
  note "an engineer reads a silent review and says what it missed (made up here, to show the path):"
  local r; r=$(api "$BASE/audits/sample?count=50" | jq -r '[.[] | select(.posted == 0)][0].reviewId // empty')
  [[ -n $r ]] || { note "no silent review to audit yet: run the step clean first"; return; }
  json "$BASE/audits" -d "{\"reviewId\":\"$r\",\"by\":\"tomas\",\"missedIn\":\"src/main/java/lane/marrow/rent/Receipt.java\",\"showsIn\":[\"src/main/java/lane/marrow/rent/Receipt.java\"],\"note\":\"negative amounts\"}"
  local id; id=$(api "$BASE/candidates" | jq -r '.[-1].id')
  note "candidate $id. Its reporter can't approve it: HTTP $(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'content-type: application/json' "$BASE/candidates/$id" -d '{"approve":true,"by":"tomas"}')"
  json "$BASE/candidates/$id" -d '{"approve":false,"by":"lee"}'
  note "lee looks and rejects it: that problem was there before the change"
  api "$BASE/candidates" | jq -r '.[-1] | "\(.kind) \(.status): \(.note)"' | text
}

up
for step in ${@:-season rounding clean injection crash lost push limit learn}; do "$step"; done
say "Done"
note "containers still running: docker compose -f $MODULE/compose.yaml down -v"
