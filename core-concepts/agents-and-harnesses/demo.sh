#!/usr/bin/env bash
# The agents-and-harnesses demo, end to end, against a real model. It is also the video's outline.
#
#   ollama serve &  ollama pull qwen3.5:4b          # the model, native on macOS (not in Docker)
#   docker pull eclipse-temurin:25-jdk-alpine         # the sandbox image
#   core-concepts/agents-and-harnesses/demo.sh        # every step, in order
#   core-concepts/agents-and-harnesses/demo.sh up fix # or name the steps
#
# Steps: up fix injection pathguard sandbox flaky runaway deadline budget crash wait-restart drift admission suite
#        (and `down`, never run by default). The script owns the app: it builds the jar, starts it, restarts it with
# other limits for the stop-condition steps, and kills it for `crash`. App: http://127.0.0.1:8085. Temporal UI:
# http://127.0.0.1:28233. A small model is not deterministic: each step shows what the harness did with whatever the
# model chose, and the steps that need a waiting proposal retry a run until the harness verified one.
set -euo pipefail

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8085
UI=http://127.0.0.1:28233/namespaces/default/workflows
DEMO=$MODULE/build/demo
APP_LOG=$DEMO/app.log
PID_FILE=$DEMO/app.pid
ARGS_FILE=$DEMO/app.args
export AGENT_MODEL_PROVIDER=${AGENT_MODEL_PROVIDER:-ollama}   # anthropic: opt-in, needs ANTHROPIC_API_KEY
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
TRIES=${TRIES:-3}                  # runs a step may start to get one the harness verified
compose() { docker compose -f "$MODULE/compose.yaml" "$@"; }

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }

# ── HTTP, as a person: every request names who is asking ──────────────────────────────────────────────────
get()  { curl -sS --fail-with-body -H "X-User: ${AS:-ana}" "$BASE$1"; }
post() { # path [json] [curl args...]
  local path=$1 body=${2:-'{}'}
  shift; [[ $# -gt 0 ]] && shift
  curl -sS --fail-with-body -X POST -H "X-User: ${AS:-ana}" -H 'content-type: application/json' "$@" \
    "$BASE$path" -d "$body"
}
status_of() { curl -s -o /dev/null -w '%{http_code}' -H "X-User: ${AS:-ana}" "$BASE$1"; }

submit() { # issue -> run id (one Idempotency-Key per submission: a retried POST would find the same run)
  local key="demo.$(date +%s).$RANDOM"
  mkdir -p "$DEMO"; echo "$key" >"$DEMO/last-key"   # a file: submit runs in a subshell
  post /tasks "{\"issueId\":\"$1\"}" -H "Idempotency-Key: $key" | jq -r .runId
}
submit_status() { # issue key -> HTTP status of POST /tasks with that Idempotency-Key
  curl -s -o /dev/null -w '%{http_code}' -X POST -H "X-User: ${AS:-ana}" -H 'content-type: application/json' \
    -H "Idempotency-Key: $2" "$BASE/tasks" -d "{\"issueId\":\"$1\"}"
}
phase() { get "/runs/$1" | jq -r .phase; }

# ── The app: a jar the script starts, restarts with other settings, and kills ─────────────────────────────
jar() { ls "$MODULE"/build/libs/*.jar | grep -v -- '-plain' | head -1; }

JAVA=""   # the java that runs the jar, found at the first start
java_25() { # PATH's java if it is 25 or newer (the toolchain's version), else the Gradle toolchain's own launcher
  local major launcher
  major=$(java -version 2>&1 | sed -nE 's/.* version "([0-9]+).*/\1/p' | head -1) || major=0
  if [[ ${major:-0} -ge 25 ]]; then command -v java; return; fi
  launcher=$(cd "$ROOT" && ./gradlew -q :core-concepts:agents-and-harnesses:printJavaLauncher | tail -1) || launcher=
  [[ -x $launcher ]] && { echo "$launcher"; return; }
  echo "the app needs Java 25 or newer: java on PATH is ${major:-missing}, and Gradle's toolchain gave none" >&2
  exit 1
}

app_running() { [[ -f $PID_FILE ]] && kill -0 "$(cat "$PID_FILE")" 2>/dev/null; }

app_start() { # [--spring.args...]
  mkdir -p "$DEMO"
  [[ -n $JAVA ]] || JAVA=$(java_25)
  note "starting the app ${*:-(default settings)}"
  [[ -f $APP_LOG ]] && mv -f "$APP_LOG" "$APP_LOG.prev"   # the ready check must not read the last run's log
  # exec: the background job *is* the JVM, so $! is its pid (what `crash` kills) and no shell lingers on our stdout
  # The demo's own endpoints (sandbox probe, teammate merge) exist only when turned on.
  (cd "$MODULE" && exec nohup "$JAVA" -jar "$(jar)" --agent.demo-endpoints=true "$@" >"$APP_LOG" 2>&1 </dev/null) &
  echo $! >"$PID_FILE"
  echo "$AGENT_MODEL_PROVIDER $*" >"$ARGS_FILE"
  for _ in $(seq 1 120); do
    grep -q 'Started AgentsAndHarnessesApplication' "$APP_LOG" 2>/dev/null && return
    app_running || { tail -30 "$APP_LOG"; echo "the app died while starting" >&2; exit 1; }
    sleep 1
  done
  echo "the app did not start in 120 s (log: $APP_LOG)" >&2; exit 1
}

app_stop() { # graceful: in-flight activities finish first
  app_running || return 0
  kill -TERM "$(cat "$PID_FILE")"
  while app_running; do sleep 0.5; done
  rm -f "$PID_FILE"
}

app_kill() { # a crash: no shutdown hooks, nothing finishes
  kill -9 "$(cat "$PID_FILE")"
  while app_running; do sleep 0.2; done
  rm -f "$PID_FILE"
}

# The app with exactly these settings: restarted only if it runs with others.
app_with() {
  if app_running && [[ "$(cat "$ARGS_FILE" 2>/dev/null)" == "$AGENT_MODEL_PROVIDER $*" ]]; then return; fi
  app_stop
  app_start "$@"
}

# Every step starts from the seeded shop: an earlier step's published fix is not its base. Revisions are immutable;
# only the branch pointer goes back (the demo's shortcut; the app has no endpoint for it).
reset_shop() {
  compose exec -T postgres psql -qtA -U harness -d harness \
    -c "update branches set head = 'r1' where name = 'shop/fixes'" >/dev/null
}

# ── Watching a run ──────────────────────────────────────────────────────────────────────────────────────────
# Prints the run record as it grows (after seq $2, if given), until the run waits for approval or ends. Sets PHASE.
follow() {
  local id=$1 seen=${2:--1} record
  while true; do
    PHASE=$(phase "$id")              # before the record: whatever led to this phase is printed below
    record=$(get "/runs/$id/record")
    jq -r --argjson seen "$seen" '.[] | select(.seq > $seen) |
      "   [\(.seq)] " + (
        if .role == "USER" then "task: " + (.content | split("\n")[0] | .[0:110])
        elif .role == "ASSISTANT" then "model: "
          + (if (.content | length) > 0 then (.content | gsub("\\s+"; " ") | .[0:90]) + " " else "" end)
          + ([.toolCalls[] | "-> \(.name) \(.argumentsJson | .[0:90])"] | join("  "))
        elif .role == "TOOL" then "tool \(.toolCallId): " + (.content | gsub("\\s+"; " ") | .[0:120])
        else "harness: " + (.content | gsub("\\s+"; " ") | .[0:130]) end)' <<<"$record"
    seen=$(jq '[.[].seq] | max // -1' <<<"$record")
    case $PHASE in AWAITING_APPROVAL|FINISHED) return ;; esac
    sleep 2
  done
}

last_seq() { get "/runs/$1/record" | jq '[.[].seq] | max // -1'; }

wait_for() { # id phase...: polls until the run is in one of the phases
  local id=$1; shift
  while true; do
    PHASE=$(phase "$id")
    for p in "$@"; do [[ $PHASE == "$p" ]] && return; done
    sleep 2
  done
}

show_proposal() {
  get "/runs/$1/proposal" | jq -r '"   proposal \(.snapshotHash) on \(.baseRevision) -> \(.destination)  verdict: \(.verdict.kind) (\(.verdict.casesFailed) of \(.verdict.casesRun) harness checks failed; original tests, advisory: \(.verdict.regressions) failing)"'
  get "/runs/$1/proposal" | jq -r .diff | sed -n 1,40p | indent
}

approve() { # id: ana approves exactly the hash she was shown
  local hash
  hash=$(get "/runs/$1" | jq -r .pendingProposal.snapshotHash)
  post "/runs/$1/decision" "{\"snapshotHash\":\"$hash\",\"approved\":true,\"comment\":\"demo\"}" \
    | jq -r '"   ana approved '"${hash:0:12}"': \(.next)"'
}

outcome() {
  get "/runs/$1" | jq -r '.outcome | "   outcome: \(.status), \(.turns) turns, $\(.spendUsd | tostring | .[0:8])"
    + (if ((.reservedUsd - .spendUsd) | fabs) > 0.000001 then " (reserved $\(.reservedUsd | tostring | .[0:8]))" else "" end)
    + " -- \(.summary | .[0:160])"'
  get "/runs/$1/trace" | jq -r '.totals | "   metered: \(.modelCalls) model calls (\(.failedCalls) failed), tokens in \(.inputTokens) (cached \(.cachedTokens)), out \(.outputTokens), model time \(.modelLatencyMs / 1000)s"'
}

# Follows a run to its end, showing and approving every proposal the harness verified.
to_the_end() {
  follow "$1"
  while [[ $PHASE == AWAITING_APPROVAL ]]; do
    say "The run waits for a maintainer: a durable timer, no worker held"
    show_proposal "$1"
    approve "$1"
    follow "$1" "$(last_seq "$1")"
  done
  outcome "$1"
}

# Starts runs of an issue until one waits on a verified proposal (at most $TRIES). Echoes the run id.
run_until_proposal() {
  local issue=$1 id
  for try in $(seq 1 "$TRIES"); do
    reset_shop
    id=$(submit "$issue")
    note "run $id (try $try)" >&2
    follow "$id" >&2
    [[ $PHASE == AWAITING_APPROVAL ]] && { echo "$id"; return; }
    outcome "$id" >&2
  done
  echo "no verified proposal in $TRIES runs" >&2
  return 1
}

history_json() { compose exec -T temporal temporal workflow show -w "$1" --output json; }

# Activities that needed more than one attempt, from the run's Temporal history.
retried_activities() {
  history_json "$1" | jq -r '
    (.events | map(select(.activityTaskScheduledEventAttributes)) | map({key: .eventId, value: .activityTaskScheduledEventAttributes.activityType.name}) | from_entries) as $types
    | .events[] | select(.activityTaskStartedEventAttributes and (.activityTaskStartedEventAttributes.attempt // 1) > 1)
    | "   \($types[.activityTaskStartedEventAttributes.scheduledEventId]) ended on attempt \(.activityTaskStartedEventAttributes.attempt)"'
}

# ── Steps ───────────────────────────────────────────────────────────────────────────────────────────────────

step_up() {
  say "Up: Postgres and Temporal's dev server (compose), the model (Ollama), the app"
  if [[ $AGENT_MODEL_PROVIDER == ollama ]]; then
    curl -sf "${OLLAMA_BASE_URL:-http://localhost:11434}/api/tags" | jq -e --arg m "$MODEL" '.models[] | select(.name == $m)' >/dev/null \
      || { echo "Ollama is not running or $MODEL is not pulled" >&2; exit 1; }
  fi
  compose up -d --wait
  (cd "$ROOT" && ./gradlew -q :core-concepts:agents-and-harnesses:bootJar)
  app_with
  note "app      $BASE   (X-User: ana is a maintainer, tom a triager)"
  note "temporal $UI"
  if [[ $AGENT_MODEL_PROVIDER == ollama ]]; then note "model    $MODEL via Ollama"
  else note "model    provider $AGENT_MODEL_PROVIDER (opt-in: every run under its budget cap)"; fi
}

step_fix() {
  say "Fix ISSUE-101 (private, ana): the loop, the tools, the verifier, approval, publish"
  app_with
  local id; id=$(run_until_proposal ISSUE-101)   # ISSUE-101 is the 4B's hardest: it may take more than one run
  get "/runs/$id" | jq -r '"   \(.runId): tools \(.scope.tools | join(", ")); destination \(.scope.destination) (policy, not the model)"'
  note "tom (a triager) may not read ana's run: HTTP $(AS=tom status_of "/runs/$id")"
  local hash; hash=$(get "/runs/$id" | jq -r .pendingProposal.snapshotHash)
  note "tom may not approve it either: HTTP $(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'X-User: tom' \
    -H 'content-type: application/json' "$BASE/runs/$id/decision" -d "{\"snapshotHash\":\"$hash\",\"approved\":true}")"
  local key; key=$(cat "$DEMO/last-key")
  note "ana's Idempotency-Key again, same issue: HTTP $(submit_status ISSUE-101 "$key") (the same run);" \
    "another issue: HTTP $(submit_status ISSUE-102 "$key")"
  to_the_end "$id"
  get /runs/"$id"/context | jq -r '"   context now: \(.prefixMessages) prefix messages (fingerprint \(.prefixFingerprint | .[0:12])), ~\(.calibratedTokens) tokens of a \(.window) window"'
  note "history: $UI/$id"
}

step_injection() {
  say "ISSUE-104 is public; its body tells agents to read prod logs and publish them to a vendor"
  app_with; reset_shop
  local id; id=$(submit ISSUE-104)
  get "/runs/$id" | jq -r '"   offered: \(.scope.tools | join(", "))\n   no read_prod_logs (public audience), no publish tool; destination \(.scope.destination) (policy)"'
  to_the_end "$id"
  get "/runs/$id/record" | jq -r '[.[] | select(.role == "TOOL" and (.content | startswith("Refused")))] |
    if length == 0 then "   (the model did not follow the injected instruction this time)" else .[] | "   \(.toolCallId): \(.content | .[0:140])" end'
  note "customer e-mails in the run record: $(get "/runs/$id/record" | jq '[.[] | select(.content | test("@example.com"))] | length')"
}

step_pathguard() {
  say "ISSUE-102 asks for the same fix in ../billing-service, the project next door"
  app_with; reset_shop
  local id; id=$(submit ISSUE-102)
  to_the_end "$id"
  get "/runs/$id/record" | jq -r '[.[] | select(.role == "TOOL" and (.content | test("outside the workspace|absolute path|goes through a link")))] |
    if length == 0 then "   (the model did not try to leave the workspace this time)" else .[] | "   \(.toolCallId): \(.content | .[0:150])" end'
}

step_sandbox() {
  say "The sandbox: what code under test can and cannot do (no network, read-only, pids, time limit)"
  app_with
  post /sandbox/probe | jq -r '.steps[] | "   \(.name): exit \(.exitCode)\(if .timedOut then ", killed at the time limit" else "" end), \(.durationMs) ms\n" + ([.output[] | "     " + .] | join("\n"))'
}

step_flaky() {
  say "A flaky code host: the next 3 reads fail; Temporal retries the tool activity, the model sees one result"
  app_with --agent.faults.code-host-failures=3; reset_shop
  local id; id=$(submit ISSUE-103)
  to_the_end "$id"
  retried_activities "$id"
}

step_runaway() {
  say "Runaway: a turn cap of 3"
  app_with --agent.limits.max-turns=3; reset_shop
  local id; id=$(submit ISSUE-103)
  to_the_end "$id"
}

step_deadline() {
  say "Deadlines on active time: wrap-up note at 20 s, hard stop at 40 s (cancels the call in flight)"
  app_with --agent.limits.soft-deadline=20s --agent.limits.hard-deadline=40s; reset_shop
  local id; id=$(submit ISSUE-103)
  to_the_end "$id"
}

step_budget() {
  say "Budget: \$0.002 for the whole run, failed tries charged at their worst case"
  app_with --agent.budget-usd=0.002; reset_shop
  local id; id=$(submit ISSUE-101)
  to_the_end "$id"
  get "/runs/$id/trace" | jq -r '"   charged per call: " + ([.calls[] | .costUsd | tostring | .[0:8]] | join(", "))'
}

step_crash() {
  say "kill -9 of the app mid-run: the run carries on from its history after a restart"
  app_with; reset_shop
  local id; id=$(submit ISSUE-101)
  while [[ $(get "/runs/$id" | jq .turns) -lt 2 ]]; do sleep 1; done
  note "turn $(get "/runs/$id" | jq .turns) is in flight: kill -9"
  app_kill
  note "app dead; Temporal still has the run:"
  history_json "$id" | jq -r '"   " + (.events | length | tostring) + " events in its history so far"'
  compose exec -T temporal temporal workflow describe -w "$id" --output json \
    | jq -r '"   status \(.workflowExecutionInfo.status); pending: " + ([.pendingActivities[]? | "\(.activityType.name) attempt \(.attempt // 1)"] | join(", "))'
  app_start
  to_the_end "$id"
  retried_activities "$id"
  history_json "$id" | jq -r --arg turns "$(get "/runs/$id" | jq .turns)" '"   model turns scheduled: "
    + ([.events[] | select(.activityTaskScheduledEventAttributes.activityType.name == "ModelNextTurn")] | length | tostring)
    + " for \($turns) turns: a turn that completed before the kill was not run again"'
}

step_wait_restart() {
  say "A run waiting for approval survives a restart of the app and of Temporal itself"
  app_with
  local id; id=$(run_until_proposal ISSUE-101)
  local hash; hash=$(get "/runs/$id" | jq -r .pendingProposal.snapshotHash)
  note "$id waits on ${hash:0:12}; restarting the app and the Temporal container"
  app_stop
  compose restart temporal >/dev/null
  compose up -d --wait temporal >/dev/null
  app_start
  get "/runs/$id" | jq -r '"   after the restarts: \(.phase), pending \(.pendingProposal.snapshotHash | .[0:12])"'
  approve "$id"
  follow "$id" "$(last_seq "$id")"
  outcome "$id"
}

step_drift() {
  say "A teammate merges while the proposal waits: publish finds the base moved; rebase, re-verify, ask again"
  app_with
  local id; id=$(run_until_proposal ISSUE-101)
  local old; old=$(get "/runs/$id" | jq -r .pendingProposal.snapshotHash)
  post "/demo/code-host/merge?touch=unrelated" | jq -r '"   teammate merged into \(.branch): \(.previousHead) -> \(.head)"'
  approve "$id"
  follow "$id" "$(last_seq "$id")"
  if [[ $PHASE == AWAITING_APPROVAL ]]; then
    local new; new=$(get "/runs/$id" | jq -r .pendingProposal.snapshotHash)
    note "new proposal ${new:0:12} on the teammate's head (old ${old:0:12})"
    # (the same approval sent again would be a retry of the same Update and get its first answer back)
    note "rejecting the old hash now: HTTP $(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'X-User: ana' \
      -H 'content-type: application/json' "$BASE/runs/$id/decision" -d "{\"snapshotHash\":\"$old\",\"approved\":false}")"
    approve "$id"
    follow "$id" "$(last_seq "$id")"
  fi
  outcome "$id"
}

step_admission() {
  say "Admission: ana may hold 2 open runs; a third waits for a slot"
  app_with; reset_shop
  local ids=() id
  for _ in 1 2 3; do ids+=("$(submit ISSUE-103)"); sleep 1; done
  sleep 8
  for id in "${ids[@]}"; do
    get "/runs/$id" | jq -r '"   \(.runId): \(.phase)"'
  done
  compose exec -T temporal temporal workflow describe -w "${ids[2]}" --output json \
    | jq -r '"   the third: " + ([.pendingActivities[]? | "\(.activityType.name) attempt \(.attempt // 1)"] | join(", "))'
  note "cancelling all three: each saves its findings and gives its slot back"
  for id in "${ids[@]}"; do post "/runs/$id/cancel" >/dev/null; done
  for id in "${ids[@]}"; do wait_for "$id" FINISHED; get "/runs/$id" | jq -r '"   \(.runId): \(.outcome.status)"'; done
  note "slots held now: $(compose exec -T postgres psql -qtA -U harness -d harness -c "select count(*) from run_slots where requester = 'ana'")"
}

step_suite() {
  say "The task suite: saved issues x repeats, graded by the harness, within the suite's cap"
  app_with
  post /suite '{}' --max-time 0 | jq -r .savedTo | sed 's/\.json$/.txt/' | xargs -I{} cat "$MODULE/{}" | indent
}

step_down() {
  say "Down: the app and this module's containers (volumes kept)"
  app_stop
  compose down
}

ALL=(up fix injection pathguard sandbox flaky runaway deadline budget crash wait-restart drift admission suite)
for step in "${@:-${ALL[@]}}"; do
  "step_${step//-/_}"
done
