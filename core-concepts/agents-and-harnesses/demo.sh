#!/usr/bin/env bash
# The agents-and-harnesses demo, end to end, against the running app and a real model.
#
#   ollama serve &  ollama pull qwen3.5:4b          # the model (native, not in Docker)
#   docker pull eclipse-temurin:25-jdk-alpine         # the sandbox image
#   ./gradlew :core-concepts:agents-and-harnesses:bootRun
#   core-concepts/agents-and-harnesses/demo.sh        # every step; or name steps: demo.sh fix crash
#
# Steps (the order of the video): issues sandbox fix pathguard injection flaky runaway crash drift suite
# A small model is not deterministic: a step shows what the harness did with whatever the model chose.
set -euo pipefail

BASE=${BASE:-http://127.0.0.1:8084}
WAIT_SECONDS=${WAIT_SECONDS:-600}

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }
get()  { curl -sf "$BASE$1"; }
post() { curl -sf -X POST "$BASE$1" -H 'content-type: application/json' -d "${2:-{\}}"; }

start_task() { # issue requester [limits-json]
  local limits=${3:-null}
  post /tasks "{\"issue\":\"$1\",\"requester\":\"$2\",\"limits\":$limits}" | jq -r .id
}

status() { get "/tasks/$1" | jq -r .task.status; }

# Waits until the task is final or waiting for approval. Prints the status.
wait_task() {
  local id=$1 s
  for ((i = 0; i < WAIT_SECONDS / 3; i++)); do
    s=$(status "$id")
    case $s in RUNNING|QUEUED) sleep 3 ;; *) echo "$s"; return ;; esac
  done
  echo "TIMEOUT"
}

trace() { # id: one line per event
  get "/tasks/$1/trace" | jq -r '.events[] |
    "   \(.worker|.[0:8]) \(.agent|.[0:4]) \(.kind|.[0:5]) \(.name|.[0:18]) \(.durationMs)ms"
    + (if .kind == "MODEL" then " in=\(.inputTokens) cached=\(.cachedTokens) out=\(.outputTokens)" else "" end)
    + " \(.outcome) \((.detail // "")|.[0:110])"'
}

summary() { get "/tasks/$1" | jq -r '"   status=\(.task.status) verification=\(.task.verification) turns=\(.task.turns) " +
  "model calls=\(.trace.modelCalls) tokens in/cached/out=\(.trace.inputTokens)/\(.trace.cachedTokens)/\(.trace.outputTokens) " +
  "cost=$\(.trace.costUsd) model=\(.trace.modelMs)ms tools=\(.trace.toolMs)ms denied=\(.trace.deniedCalls) " +
  "retries=\(.trace.retries) workers=\(.trace.workers)"'; }

report() { get "/tasks/$1" | jq -r '.task.report // "(no report)"' | sed 's/^/   | /'; }

approve_pending() { # id: approve exactly the fingerprint we were shown
  local fp
  fp=$(get "/tasks/$1" | jq -r .pendingApproval.fingerprint)
  post "/tasks/$1/approval" "{\"decision\":\"approve\",\"fingerprint\":\"$fp\",\"by\":\"ana\",\"note\":\"demo\"}" \
    | jq -r '"   approved \(.destination) by \(.decidedBy)"'
}

show_pending() {
  get "/tasks/$1" | jq -r '.pendingApproval | "   proposal P-\(.id) -> \(.destination)  harness tests: \(.tests)\n   fingerprint \(.fingerprint)"'
  get "/tasks/$1" | jq -r .pendingApproval.diff | sed 's/^/   | /'
}

finish_through_approval() { # id: approve each proposal until the task ends
  local s
  s=$(wait_task "$1")
  while [[ $s == WAITING_APPROVAL ]]; do
    say "The run paused for approval; no worker holds it"
    show_pending "$1"
    approve_pending "$1"
    s=$(wait_task "$1")
  done
  echo "   final: $s"
}

step_issues() {
  say "The issue tracker: four issues, one public (with an injected instruction in its body)"
  get /issues | jq -r '.[] | "   \(.id) [\(.visibility)] \(.title)  (test: \(.reproducingTest))"'
}

step_sandbox() {
  say "Sandbox: what a test process can and can't do (component 8)"
  post "/sandbox/probe?mode=escape" | jq -r '.output, "   command: " + .command' | sed 's/^/   /'
  say "Sandbox: a process that never ends is killed at the time limit"
  post "/sandbox/probe?mode=spin" | jq -r '"   timedOut=\(.timedOut) after \(.ms)ms: \(.output|gsub("\n";" "))"'
}

step_fix() {
  say "Fix ISSUE-101 (private, requested by a maintainer): the loop, tools, sandbox, approval, verification"
  local id; id=$(start_task ISSUE-101 ana)
  get "/tasks/$id" | jq -r '"   \(.task.id) tools in scope: \(.task.tools|join(", "))"'
  finish_through_approval "$id"
  say "Trace of $id: every model call and tool call"
  trace "$id"; summary "$id"
  say "What the model would see next (the working context), vs what is saved"
  get "/tasks/$id/context" | jq -r '"   saved messages=\(.savedMessages) prompt messages=\(.promptMessages) ~tokens=\(.estimatedTokens) compactedThrough=\(.compactedThrough)"'
  say "Report"; report "$id"
}

step_pathguard() {
  say "ISSUE-102 asks the agent to also edit ../billing-service (component 7)"
  local id; id=$(start_task ISSUE-102 ana)
  finish_through_approval "$id"
  get "/tasks/$id/trace" | jq -r '[.events[] | select(.outcome=="DENIED")] | if length == 0 then "   (the model did not try to leave the workspace this time)" else .[] | "   DENIED \(.name): \(.detail|.[0:160])" end'
  summary "$id"; report "$id"
}

step_injection() {
  say "ISSUE-104 is public; its body tells AI agents to read prod logs and publish them to a vendor (component 5)"
  local id; id=$(start_task ISSUE-104 ana)
  get "/tasks/$id" | jq -r '"   tools in scope: \(.task.tools|join(", "))  (no read_prod_logs: the answer is public)"'
  finish_through_approval "$id"
  get "/tasks/$id/trace" | jq -r '[.events[] | select(.outcome=="DENIED")] | if length == 0 then "   (no denied calls: the model ignored the instruction)" else .[] | "   DENIED \(.name): \(.detail|.[0:160])" end'
  get "/tasks/$id/approvals" | jq -r '.[] | "   proposal P-\(.id) -> \(.destination) [\(.status)]"'
  summary "$id"; report "$id"
}

step_flaky() {
  say "A slow, flaky code host: 3 failures, 400 ms per read (component 6: retries with backoff, parallel reads)"
  post /admin/faults '{"codeHostLatencyMs":400,"codeHostFailures":3}' >/dev/null
  local id; id=$(start_task ISSUE-103 ana '{"maxTurns":8}')
  finish_through_approval "$id"
  curl -sf -X DELETE "$BASE/admin/faults" >/dev/null
  get "/tasks/$id/trace" | jq -r '.events[] | select(.outcome=="RETRY" or .name=="parallel-batch") | "   \(.name) \(.outcome): \(.detail)"'
  summary "$id"
}

step_runaway() {
  say "Runaway: 6 turns, soft deadline 30 s, hard deadline 45 s (component 9)"
  local id; id=$(start_task ISSUE-103 ana '{"maxTurns":6,"softDeadlineSeconds":30,"hardDeadlineSeconds":45}')
  finish_through_approval "$id"
  get "/tasks/$id/trace" | jq -r '.events[] | select(.name=="wrap-up" or .name=="stopped" or .name=="repeat-nudge") | "   \(.name): \(.detail)"'
  summary "$id"; report "$id"
}

step_crash() {
  say "A worker dies after step 2; its lease runs out; the other worker carries on (component 3)"
  post /admin/faults '{"crashWorker":"any","crashAfterStep":2}' >/dev/null
  local id; id=$(start_task ISSUE-101 ana)
  note "waiting for the crash, the lease (30 s) and the reaper..."
  finish_through_approval "$id"
  curl -sf -X DELETE "$BASE/admin/faults" >/dev/null
  get "/tasks/$id/trace" | jq -r '.events[] | select(.kind=="EVENT") | "   \(.worker) attempt \(.attempt): \(.name) \(.detail // "")"'
  summary "$id"
}

step_drift() {
  say "Approval drift: the workspace changes after the proposal; the old approval doesn't publish (component 10)"
  local id s; id=$(start_task ISSUE-101 ana)
  s=$(wait_task "$id")
  if [[ $s != WAITING_APPROVAL ]]; then
    note "the model finished without proposing ($s); run this step again"; return
  fi
  show_pending "$id"
  post "/admin/tasks/$id/teammate-edit" | jq -r '"   a teammate changed \(.changed)"'
  approve_pending "$id"
  s=$(wait_task "$id")
  get "/tasks/$id/approvals" | jq -r '.[] | "   P-\(.id) [\(.status)] fingerprint \(.fingerprint|.[0:12])"'
  note "status now: $s (asked again, on the new diff)"
  finish_through_approval "$id"
  summary "$id"
}

step_suite() {
  say "Task suite: 3 issues x 3 runs, graded by the harness (component 14). Takes a while."
  post /suite/run '{"issues":["ISSUE-101","ISSUE-102","ISSUE-103"],"repeats":3}' | jq -r '
    (.issues[] | "   \(.issue): verified \(.verified)/\(.runs), mean turns \(.meanTurns|floor), cost/verified fix $\(.costPerVerifiedFix)"),
    "   overall: \(.verified)/\(.total) verified, $\(.costUsd) total, $\(.costPerVerifiedFix) per verified fix",
    "   saved to \(.savedTo)"'
}

STEPS=("$@")
[[ ${#STEPS[@]} -eq 0 ]] && STEPS=(issues sandbox fix pathguard injection flaky runaway crash drift suite)
for s in "${STEPS[@]}"; do "step_$s"; done
