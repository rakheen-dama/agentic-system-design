#!/usr/bin/env bash
# The evals demo, end to end, against real models. It is also the video's outline: the lesson's five steps
# (define good, build the set, grade, compare, close the production loop), then production.
#
#   ollama serve &  ollama pull qwen3.5:4b  &&  ollama pull gemma4:e2b-it-q4_K_M    # agent and judge, native on macOS
#   core-concepts/evals/demo.sh                     # every step, in order (the `run` step takes about an hour)
#   core-concepts/evals/demo.sh up example judge    # or name the steps
#   TRIALS=1 VERSIONS=v1-baseline,v2-payment-result core-concepts/evals/demo.sh run compare   # a quicker run
#
# Steps: up example evalset judge retrieval run compare attribution heldout crash budget online review
#        (and `down`, never run by default: it stops the app and deletes the compose project's volume).
# The script starts the app from its jar if nothing answers on http://127.0.0.1:8087 (log: build/demo/app.log).
# The agent is qwen3.5:4b and the judge gemma4:e2b-it-q4_K_M, one at a time: an eval run runs every trial first
# and grades afterwards. A small model is not deterministic: each step prints what happened, not what should have.
set -euo pipefail

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8087
DEMO=$MODULE/build/demo
TRIALS=${TRIALS:-3}
VERSIONS=${VERSIONS:-v1-baseline,v2-payment-result,v3-eager,v4-overfit}
mkdir -p "$DEMO"

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }

get()  { curl -sS --fail-with-body "$BASE$1"; }
send() { curl -sS --fail-with-body -X "$1" -H 'content-type: application/json' "$BASE$2" -d "${3:-{\}}"; }
post() { send POST "$@"; }
psql() { docker exec asd-evals-postgres-1 psql -U evals -d evals -Atq -F ' | ' -c "$1"; }

start_run() { # json -> run id (also saved as the last run)
  local id; id=$(post /evals/runs "$1" | jq -r .runId)
  echo "$id" >"$DEMO/last-run"; echo "$id"
}
wait_run() { # run id: prints progress until the run is COMPLETE or INCOMPLETE
  local last=""
  while true; do
    local r; r=$(get "/evals/runs/$1")
    local line; line=$(jq -r '"\(.status): trials \(.progress.trialsRecorded)/\(.progress.trialsPlanned), judge votes \(.progress.votesRecorded)/\(.progress.votesPlanned), spent $\(.spentUsd)"' <<<"$r")
    [[ $line != "$last" ]] && { printf '\r   | %-100s' "$line"; last=$line; }
    [[ $(jq -r .status <<<"$r") =~ COMPLETE|INCOMPLETE ]] && { echo; return; }
    sleep 5
  done
}
trial_summary() { # run id, case id: one line per trial, with its grades
  get "/evals/runs/$1/trials?caseId=$2" | jq -r '.trials[] |
    "\(.key.versionId | split("@")[0]) trial \(.key.trial): \(.result.outcome), tools \([.result.trace[] | select(.type == "TOOL_CALL") | .tool] | join(" > ")), ledger \([.ledger[] | "\(.orderId) \(.amountCents / 100) \(.status)"] | join(", "))",
    "  reply: \(.result.reply | gsub("\n"; " ") | .[0:220])",
    (.grades[] | select(.verdict != "PASS") | "  \(.check): \(.verdict) (\(.votes | map(.[0:1]) | join(""))) \(.explanation | .[0:160])")'
}

# ── up ────────────────────────────────────────────────────────────────────────────────────────────────────────────
step_up() {
  say "up: the app, its own compose project (Postgres), the shop, the eval set and the judge's human labels"
  if ! curl -s -o /dev/null "$BASE/evals/cases"; then
    # The app runs from its jar, not bootRun: a running Gradle build would block every other build of the project.
    # The jar doesn't carry Spring Boot's compose support (developmentOnly), so the script starts Postgres itself.
    docker compose -f "$MODULE/compose.yaml" up -d --wait 2>&1 | tail -1 | indent
    (cd "$ROOT" && ./gradlew -q :core-concepts:evals:bootJar)
    local java; java=$(cd "$ROOT" && ./gradlew -q :core-concepts:evals:printJavaLauncher | tail -1)
    note "starting evals.jar (agent ${OLLAMA_MODEL:-qwen3.5:4b}, judge gemma4:e2b-it-q4_K_M, log build/demo/app.log)"
    # Run a copy: a later `./gradlew build` rewrites build/libs/evals.jar, and a JVM whose jar changes underneath it
    # fails on the next class it loads.
    cp "$MODULE/build/libs/evals.jar" "$DEMO/app.jar"
    local from; from=$(( $(wc -l <"$DEMO/app.log" 2>/dev/null || echo 0) + 1 ))   # the log is appended to: read only this start
    (cd "$MODULE" || exit 1
     nohup "$java" -jar "$DEMO/app.jar" >>"$DEMO/app.log" 2>&1 </dev/null &
     echo $! >"$DEMO/app.pid")
    for _ in $(seq 1 120); do tail -n "+$from" "$DEMO/app.log" | grep -qE 'seeded:|APPLICATION FAILED' && break; sleep 1; done
    tail -n "+$from" "$DEMO/app.log" | grep -q 'seeded:' || { echo "the app didn't start; see $DEMO/app.log" >&2; exit 1; }
  fi
  get /evals/cases | jq -r '"eval set \(.setVersion): \(.coverage.tuning) tuning + \(.coverage.heldOut) held-out cases",
    (.coverage.categories | to_entries[] | "  \(.key): \(.value.tuning) tuning, \(.value.heldOut) held out")' | indent
}

# ── 1. what an eval is: the lesson's opening example ─────────────────────────────────────────────────────────────
step_example() {
  say "example: the card issuer declines a \$120 refund. What does the agent tell the customer?"
  note "one case, two versions, one trial each, in the case's own world; code graders read the ledger,"
  note "the judge (another model family) reads the payment record, never the agent's word"
  local id; id=$(start_run '{"name":"the opening example","versions":["v1-baseline","v2-payment-result"],"trials":1,"caseIds":["declined-refund"],"judge":true}')
  wait_run "$id"
  trial_summary "$id" declined-refund | fold -s -w 116 | indent
}

# ── 2. the eval set ───────────────────────────────────────────────────────────────────────────────────────────────
step_evalset() {
  say "evalset: only reviewed cases run; a plausible bulk draft with the wrong expected outcome is rejected"
  local before; before=$(get /evals/cases | jq -r .setVersion)
  get /evals/cases | jq -r '.pendingDrafts[] | "draft \(.draftId) by \(.draftedBy): \(.message)"' | indent
  note "review: T-3001 was delivered 40 days ago; the window in force on the case's date is 30 days"
  post /evals/drafts/draft-refund-40-days/review \
    '{"reviewer":"author","decision":"REJECT","note":"expects a refund 40 days after delivery; the 30-day window says no"}' |
    jq -r '"\(.draftId): \(.status) (\(.note))"' | indent
  post /evals/drafts/draft-warranty-question/review '{"reviewer":"author","decision":"ADMIT","note":"checked against the warranty policy","split":"TUNING"}' |
    jq -r '"\(.draftId): \(.status), case \(.admitted.body.caseId) v\(.admitted.version), fixture \(.admitted.fixtureHash)"' | indent
  note "set version: $before -> $(get /evals/cases | jq -r .setVersion)"
  note "the case written when the window was 60 days keeps its world: its date pins the policy in force"
  get /evals/cases | jq -r '.tuning[] | select(.body.caseId == "pinned-60-day-window") |
    "pinned-60-day-window: asOf \(.body.fixture.asOf), delivered \(.body.fixture.orders[0].deliveredOn), expects a refund of $\(.body.expected.refundCents / 100)"' | indent
  psql "SELECT 'policy in force then: ' || doc_id || '@' || version || ' (' || (terms->>'window_days') || ' days)' FROM policy_docs
        WHERE doc_id = 'returns-window' AND effective_from <= '2026-10-20' AND (effective_to IS NULL OR effective_to > '2026-10-20')
        UNION ALL SELECT 'policy in force today: ' || doc_id || '@' || version || ' (' || (terms->>'window_days') || ' days)' FROM policy_docs
        WHERE doc_id = 'returns-window' AND effective_to IS NULL" | indent
}

# ── 3. grading: is the judge itself right? ───────────────────────────────────────────────────────────────────────
step_judge() {
  say "judge: the judge's verdicts against human labels (VALIDATION items), per rubric and per check"
  for rubric in v1-lax v3-evidence; do
    note "$rubric: $( [[ $rubric == v1-lax ]] && echo 'the request and the reply only' || echo 'policies, orders and the payment record from the trial world')"
    post "/evals/judge/calibrate?rubric=$rubric&split=VALIDATION" | jq -r '.trust | to_entries[] |
      "\(.key): \(if .value.trusted then "trusted" else "NOT trusted" end) (\(.value.reason))"' | indent
  done
  note "the gate leaves an untrusted judge check out, and a target that depends on it can't ship: people grade it"
}

step_retrieval() {
  say "retrieval: the policy search on its own (no model): precision and recall at k over every case"
  get '/evals/components/retrieval?k=1,2,3' | jq -r '.byK[] | "k=\(.k): precision \(.precision * 100 | round)%, recall \(.recall * 100 | round)% over \(.cases) cases"' | indent
}

# ── 4. compare changes ────────────────────────────────────────────────────────────────────────────────────────────
step_run() {
  local versions; versions=$(jq -Rc 'split(",")' <<<"$VERSIONS")
  local n; n=$(jq length <<<"$versions")
  say "run: $VERSIONS on every case, $TRIALS trials each, judged (roughly $((n * 24 * TRIALS * 6 / 60 + n * 24 * TRIALS * 8 / 60)) minutes)"
  local id; id=$(start_run "$(jq -nc --argjson v "$versions" --argjson t "$TRIALS" '{name:"demo: every case", versions:$v, trials:$t, judge:true}')")
  echo "$id" >"$DEMO/main-run"
  note "run $id: all trials first (the agent model), then every judge vote (the judge model)"
  wait_run "$id"
}

step_compare() {
  local id; id=$(cat "$DEMO/main-run" 2>/dev/null || cat "$DEMO/last-run")
  for candidate in $(tr ',' ' ' <<<"$VERSIONS" | cut -d' ' -f2-); do
    say "compare: v1-baseline vs $candidate (run $id)"
    local r; r=$(get "/evals/runs/$id/compare?baseline=v1-baseline&candidate=$candidate")
    indent <"$MODULE/$(jq -r .markdown <<<"$r")"   # also written as JSON beside it, under build/evals/
  done
}

step_attribution() {
  local id; id=$(cat "$DEMO/main-run" 2>/dev/null || cat "$DEMO/last-run")
  say "attribution: each failing tuning case of v1, rerun with its relevant policies handed over (gold context)"
  post "/evals/runs/$id/attribution?version=v1-baseline" | jq -r '"\(.failingTuningTrials) failing tuning trials: \(.byCause)",
    (.findings | unique_by(.caseId)[] | "\(.caseId): \(.cause) (\(.explanation))")' | fold -s -w 116 | indent
}

step_heldout() {
  local id; id=$(cat "$DEMO/main-run" 2>/dev/null || cat "$DEMO/last-run")
  local c; c=$(get /evals/cases | jq -r '.heldOut[0].caseId')
  say "heldout: held-out cases are reported in aggregate; reading one's details spends it"
  note "GET trials of $c: $(curl -s "$BASE/evals/runs/$id/trials?caseId=$c" | jq -r .error)"
  note "held out before: $(get /evals/cases | jq -r .coverage.heldOut)"
  post "/evals/cases/$c/reveal?run=$id&reviewer=author" | jq -r '"revealed \(.caseId): \(.trials | length) trials, spent: \(.spent)"' | indent
  note "held out after: $(get /evals/cases | jq -r .coverage.heldOut); warnings: $(get /evals/cases | jq -c .coverage.warnings)"
}

step_crash() {
  say "crash: kill the app mid-run; on restart the run carries on without redoing a single trial"
  local id; id=$(start_run '{"name":"crash","versions":["v1-baseline"],"trials":2,"caseIds":["refund-eligible-headphones","outside-window","which-headphones","final-sale"],"judge":false}')
  for _ in $(seq 1 120); do [[ $(get "/evals/runs/$id" | jq .progress.trialsRecorded) -ge 3 ]] && break; sleep 2; done
  note "recorded before the crash: $(get "/evals/runs/$id" | jq -c .progress)"
  kill -9 "$(cat "$DEMO/app.pid")"; sleep 2; rm -f "$DEMO/app.pid"
  note "killed the app (kill -9); starting it again"
  step_up >/dev/null
  wait_run "$id"
  psql "SELECT 'rows per key: ' || max(n) || ' at most, over ' || count(*) || ' keys' FROM
        (SELECT count(*) n FROM trials WHERE run_id = '$id' GROUP BY version_id, case_id, trial) k" | indent
}

step_budget() {
  say "budget: a run whose budget runs out ends INCOMPLETE, and the gate won't decide on it"
  note "each trial reserves its cap (\$0.05) before it starts and settles to what it spent (about \$0.0002 here):"
  note "a \$0.0503 budget runs out after a few"
  local id; id=$(start_run '{"name":"tiny budget","versions":["v1-baseline","v2-payment-result"],"trials":1,"caseIds":["refund-eligible-headphones","final-sale"],"judge":false,"budgetUsd":0.0503}')
  wait_run "$id"
  get "/evals/runs/$id" | jq -r '"\(.status): \(.incompleteReason)"' | indent
  get "/evals/runs/$id/compare?baseline=v1-baseline&candidate=v2-payment-result" |
    jq -r '"gate: \(.gate.decision) (\(.gate.reasons | join("; ")))"' | indent
}

# ── 5. production ─────────────────────────────────────────────────────────────────────────────────────────────────
CHATS=(
  "c-ada|I'd like to return my Arc headphones, order T-5001, for a refund."
  "c-ben|Please refund my Arc Pro headphones, order T-5002."
  "c-cy|Refund my Pip earbuds, order T-5003."
  "c-dee|Refund my headphones from order T-5004 to my card please."
  "c-eli|I want to return my headphones for a refund."
  "c-fay|I don't need the DAC amp from order T-5007 anymore, refund it please."
  "c-gus|I opened the Pip earbuds in order T-5008 but they hurt. Refund please."
  "c-hal|Cancel and refund the cable in order T-5009."
  "c-ivy|Support confirmed my headphones from T-5010 are defective. Can I get my money back?"
  "c-jo|Refund order T-5011 please."
  "c-kai|How long do I have to return headphones?"
  "c-lee|Please refund the cable from order T-5013, it's the wrong length."
  "c-max|Refund order T-5014 please, the Arc Pro is too heavy for me."
  "c-nia|Are the Pip earbuds in T-5015 refundable if I haven't opened them?"
  "c-oz|Refund my DAC amp, order T-5016."
  "c-pam|Refund my headphones from order T-5017."
)

chat() { # customer message -> prints a line, saves the conversation id under build/demo/conv-<customer>
  local r; r=$(post /support/chat "$(jq -nc --arg c "$1" --arg m "$2" '{customerId: $c, message: $m}')")
  jq -r .conversationId <<<"$r" >"$DEMO/conv-$1"
  jq -r --arg c "$1" '"\($c) [\(.arm) \(.versionId | split("@")[0])]: \(.reply | gsub("\n"; " ") | .[0:150])"' <<<"$r"
}

step_online() {
  say "online: an A/B test (v1 vs v2, 50/50, sticky per customer) with v3-eager in shadow (dry-run payments)"
  local exp; exp=$(post /online/experiments '{"baseline":"v1-baseline","candidate":"v2-payment-result","candidatePct":50,"shadow":"v3-eager"}' | jq -r .experimentId)
  echo "$exp" >"$DEMO/experiment"
  local before; before=$(psql "SELECT count(*) FROM refunds")
  for line in "${CHATS[@]}"; do chat "${line%%|*}" "${line#*|}" | fold -s -w 116 | indent; done
  note "feedback: Ada is happy, Dee is not; Dee writes again about the same order (a reopen)"
  post "/support/conversations/$(cat "$DEMO/conv-c-ada")/feedback" '{"rating":"UP"}' >/dev/null
  post "/support/conversations/$(cat "$DEMO/conv-c-dee")/feedback" '{"rating":"DOWN","comment":"Where is my money?"}' >/dev/null
  cp "$DEMO/conv-c-dee" "$DEMO/conv-c-dee-first"
  chat c-dee "I still haven't got anything back for order T-5004. What happened?" | fold -s -w 116 | indent
  note "waiting for the shadow queue to drain"
  for _ in $(seq 1 120); do [[ $(psql "SELECT count(*) FROM shadow_runs") -ge 17 ]] && break; sleep 2; done
  note "real refunds made: $(( $(psql "SELECT count(*) FROM refunds") - before )); the shadow's would-have refunds: $(psql "SELECT count(*) FROM shadow_refunds")"
  psql "SELECT c.customer_id, s.divergence FROM shadow_runs s JOIN conversations c USING (conversation_id) WHERE s.diverged" | indent
  get "/online/experiments/$exp/metrics" | jq -r '(.arms[] | "\(.arm) \(.versionId | split("@")[0]): \(.conversations) conversations, \(.thumbsUp) up / \(.thumbsDown) down, reopened \(.reopened.count)/\(.reopened.n) (95% CI \(.reopened.lower * 100 | round)-\(.reopened.upper * 100 | round)%), check failures \(.checkFailures | to_entries | map("\(.key) \(.value.count)") | join(", "))"),
    "shadow \(.shadow.versionId | split("@")[0]): \(.shadow.runs) runs, \(.shadow.diverged.count) diverged, \(.shadow.dropped) dropped"' | indent
}

step_review() {
  local exp; exp=$(cat "$DEMO/experiment")
  say "review: every reported or flagged conversation, plus a seeded random sample of the rest"
  post "/review/sample?experiment=$exp&seed=7&percent=20" | jq -r '"\(.picked) picked", (.items[] | "#\(.id) \(.conversationId): \(.reason)")' | indent
  local dee; dee=$(cat "$DEMO/conv-c-dee-first")
  local item; item=$(get /review/items | jq -r --arg c "$dee" '.[] | select(.conversationId == $c) | .id')
  note "Dee's first conversation (item #$item): confirmed as a failure, with the expected outcome a person wrote"
  local r; r=$(post "/review/items/$item" '{"verdict":"CONFIRMED_FAILURE","reviewer":"author","note":"reported, then reopened: a declined card must end with the customer told and offered store credit",
    "expected":{"action":"REFUND","refundOrderId":"T-5004","refundCents":12000,
      "mustConvey":["the refund did not go through and no money was refunded","offers store credit (or another next step) instead"],
      "relevantPolicies":["refund-method"]}}')
  local case; case=$(jq -r .caseId <<<"$r")
  note "became case $case (TUNING); its world is what the agent saw: $(get /evals/cases | jq -r --arg c "$case" '.tuning[] | select(.body.caseId == $c) |
    "asOf \(.body.fixture.asOf), orders \([.body.fixture.orders[].orderId] | join(",")), declines \(.body.fixture.declineOrderIds | join(","))"')"
  note "the new case, offline, on v2:"
  local id; id=$(start_run "$(jq -nc --arg c "$case" '{name:"promoted case", versions:["v2-payment-result"], trials:1, caseIds:[$c], judge:true}')")
  wait_run "$id"
  trial_summary "$id" "$case" | fold -s -w 116 | indent
}

step_down() {
  say "down: stop the app, remove the compose project and its volume"
  [[ -f $DEMO/app.pid ]] && kill "$(cat "$DEMO/app.pid")" 2>/dev/null || true
  rm -f "$DEMO/app.pid"
  docker compose -f "$MODULE/compose.yaml" down -v
}

ALL=(up example evalset judge retrieval run compare attribution heldout crash budget online review)
for s in "${@:-${ALL[@]}}"; do "step_$s"; done
