#!/usr/bin/env bash
# The incident investigation agent, end to end, against real models. It is also the video's outline: an alert at
# Marlow Market (checkout failing), the investigation it starts, the updates responders see in Slack, the report;
# then the failures the lesson names (a deploy that looks guilty, a log line that gives orders, an investigation that
# runs out of money) and the component that handles each; then responders teaching it.
#
#   ollama serve &  ollama pull qwen3.5:4b                          # native on macOS (CLAUDE.md)
#   export ANTHROPIC_API_KEY=...                                    # the default `mixed` profile: Claude Haiku 5.5
#                                                                   # leads and verifies, the 4B does the rest
#   problem-breakdowns/incident-investigation-agent/demo.sh         # every step, in order
#   problem-breakdowns/incident-investigation-agent/demo.sh --evals # ... and a small replay eval run at the end
#   problem-breakdowns/incident-investigation-agent/demo.sh checkout limit     # or name the steps (`up` always runs)
#
# Steps: up checkout herring injection limit responders (and evals, with --evals).
# Environment: AGENT_MODEL_PROFILE (mixed | all-local: every role on the 4B, no Claude credential needed),
# AGENT_SOURCES (fake | observability: metrics and logs from Prometheus and Loki).
# The app runs from a copy of its jar (a build rewrites the jar under a running app) with a webhook secret made for
# this run; log in build/demo/app.log. Watch the incident channels at http://127.0.0.1:8091/slack.html.
# The app stops when the script ends; the compose project keeps running:
#   docker compose -f problem-breakdowns/incident-investigation-agent/compose.yaml --profile observability down -v
# Models are not deterministic: each step prints what happened, not what should have.
set -euo pipefail

# A sleeping laptop counts as active time to Temporal and to the investigation's limits: stay awake.
command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & }

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8091
DEMO=$MODULE/build/demo
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=qwen3.5:4b
export AGENT_MODEL_PROFILE=${AGENT_MODEL_PROFILE:-mixed}
export AGENT_SOURCES=${AGENT_SOURCES:-fake}
APP_PID=
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
look()   { printf '   \033[2mlook for: %s\033[0m\n' "$*"; }
# Slack's three entities (&lt; &gt; &amp;) shown as the characters they stand for, as Slack itself shows them.
indent() { sed -e 's/&gt;/>/g; s/&lt;/</g; s/&amp;/\&/g' | fold -s -w 116 | sed 's/^/   | /'; }
die()    { printf '\033[31m%s\033[0m\n' "$*" >&2; exit 1; }
compose() {
  local profiles=(); [[ $AGENT_SOURCES == observability ]] && profiles=(--profile observability)
  docker compose -f "$MODULE/compose.yaml" ${profiles[@]+"${profiles[@]}"} "$@"
}
sql() { compose exec -T postgres psql -U incidents -d incidents -Atq -F ' | ' -c "$1"; }
api() { curl -sS --fail-with-body "$@"; }

cleanup() {
  if [[ -n $APP_PID ]] && kill -0 "$APP_PID" 2>/dev/null; then
    kill "$APP_PID"; wait "$APP_PID" 2>/dev/null || true
    printf '\nThe app is stopped; the compose project is still running. To stop it and delete its data:\n'
    printf '  docker compose -f %s --profile observability down -v\n' "$MODULE/compose.yaml"
  fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM # a signal ends the script through EXIT, so the app stops too

# ── Alerts: the monitoring system's side ───────────────────────────────────────────────────────────────────────────

start_incident() { # scenario [budget_usd] -> the alert's JSON in $DEMO/alert-<scenario>.json, as the demo
  local url="$BASE/demo/incidents/$1/start"; [[ -n ${2:-} ]] && url+="?budget_usd=$2"
  api -X POST "$url" -o "$DEMO/alert-$1.json"
  note "incident $1 started in a fresh live world; alert $(jq -r .alert_id "$DEMO/alert-$1.json")"
}

post_alert() { # file -> prints the HTTP status and body; signs the exact bytes with HMAC-SHA256, as a sender does
  local sig; sig=$(openssl dgst -sha256 -hmac "$ALERT_WEBHOOK_SECRET" <"$1" | sed 's/^.*= //')
  curl -sS -o "$DEMO/response.json" -w '%{http_code}' -X POST "$BASE/webhooks/alerts" \
      -H 'content-type: application/json' -H "X-Alert-Signature: sha256=$sig" --data-binary @"$1"
  printf ' %s\n' "$(cat "$DEMO/response.json")"
}

investigate() { # scenario [budget_usd] -> the investigation id (start, sign, post: 202)
  start_incident "$@" >&2
  local reply; reply=$(post_alert "$DEMO/alert-$1.json")
  [[ $reply == 202* ]] || die "expected 202, got $reply"
  jq -r .investigation_id "$DEMO/response.json"
}

# ── What the investigation did ─────────────────────────────────────────────────────────────────────────────────────

wait_for_report() { # inv: until it finishes (the hard limit is 8 minutes), printing status changes
  local last='' status
  for _ in $(seq 1 180); do
    status=$(sql "select status from investigations where id = '$1'")
    [[ $status != "$last" ]] && note "$(date +%H:%M:%S) $1 $status" && last=$status
    [[ -n $(sql "select 1 from investigations where id = '$1' and finished_at is not null") ]] && break
    sleep 5
  done
  sleep 3 # the final report's Slack post follows the status
}

thread() { # inv: the Slack thread, oldest first, with each update's cited evidence
  local channel ts
  channel=$(sql "select slack_channel from investigations where id = '$1'")
  ts=$(sql "select slack_thread_ts from investigations where id = '$1'")
  [[ -z $ts ]] && { note "(no Slack thread yet)"; return; }
  api -G "$BASE/slack/thread" --data-urlencode "channel=$channel" --data-urlencode "ts=$ts" | jq -r '.[] |
      "[\(.kind // "post")] \(.text)", (.evidence[] | "     ev-\(.seq) (\(.source)): \(.headline)")' | indent
}

report() { sql "select label || ': ' || text from reports where investigation_id = '$1'" | indent; }

costs() { # inv: model calls per role
  sql "select role, provider || ':' || model, count(*), sum(input_tokens), sum(output_tokens), sum(cached_tokens),
              round(sum(cost_usd), 6), percentile_cont(0.5) within group (order by latency_ms)::int
       from model_calls where investigation_id = '$1' group by 1, 2 order by 1" \
      | { echo "role | model | calls | in | out | cached | cost \$ | p50 ms"; cat; } | indent
  sql "select 'budget: spent \$' || spent_usd || ' of \$' || cap_usd || ', ' || model_calls || ' model calls, ' || status
       from budgets where investigation_id = '$1'" | indent
}

leads() {
  sql "select 'r' || round || '-l' || lead_no || ' ' || service || ' ' || status || ': ' || question
              || coalesce(E'\n     -> ' || statement, '')
       from leads where investigation_id = '$1' order by lead_no" | indent
}

verdicts() {
  sql "select 'proposal ' || p.seq || ' (' || p.cause_kind || ' ' || p.service || coalesce(' ' || p.change_id, '')
              || '): ' || v.verdict || ' by ' || v.checked_by || ' - ' || v.reason
       from verdicts v join proposals p on p.investigation_id = v.investigation_id and p.seq = v.proposal_seq
       where v.investigation_id = '$1' order by v.created_at" | indent
}

evidence_of() { # inv tool: the headlines of that tool's evidence
  sql "select 'ev-' || seq || ' ' || headline from evidence where investigation_id = '$1' and tool = '$2' order by seq" \
      | indent
}

# ── Steps ──────────────────────────────────────────────────────────────────────────────────────────────────────────

step_up() {
  say "up: preflight, the compose project, the app (profile $AGENT_MODEL_PROFILE, sources $AGENT_SOURCES)"
  for tool in curl jq openssl docker; do command -v $tool >/dev/null || die "needs $tool"; done
  docker info >/dev/null 2>&1 || die "Docker isn't running"
  curl -sf "$OLLAMA/api/tags" | jq -e --arg m "$MODEL" '.models[] | select(.name == $m)' >/dev/null \
      || die "Ollama isn't up at ${OLLAMA##*@} with $MODEL: ollama serve & ollama pull $MODEL" # its password isn't shown
  note "Ollama $(curl -s "$OLLAMA/api/version" | jq -r .version) with $MODEL"
  if [[ $AGENT_MODEL_PROFILE != all-local ]]; then
    if [[ -n ${ANTHROPIC_API_KEY:-}${ANTHROPIC_AUTH_TOKEN:-}${ANTHROPIC_PROFILE:-}${ANTHROPIC_FEDERATION_RULE_ID:-} \
        || -f ${ANTHROPIC_CONFIG_DIR:-$HOME/.config/anthropic}/active_config ]]; then
      note "a Claude credential is set: profile $AGENT_MODEL_PROFILE (lead and verifier on Claude Haiku 5.5)"
    else
      die "profile $AGENT_MODEL_PROFILE needs a Claude credential (ANTHROPIC_API_KEY); without one run
     AGENT_MODEL_PROFILE=all-local $0 (every role on $MODEL)"
    fi
  else
    note "profile all-local: every role on $MODEL, no Claude credential used"
  fi
  # The sandbox runs containers with --pull never: the image must be here first.
  docker pull -q eclipse-temurin:25-jdk-alpine >/dev/null
  curl -s "$BASE/slack/channels" >/dev/null 2>&1 && die "something already answers on $BASE: stop it first"

  compose up -d --wait >"$DEMO/compose.log" 2>&1 || { cat "$DEMO/compose.log"; die "compose up failed"; }
  note "compose project asd-incident-investigation-agent: $(compose ps --format '{{.Service}}' | paste -sd ' ' -)"
  (cd "$ROOT" && ./gradlew -q :problem-breakdowns:incident-investigation-agent:bootJar)
  cp "$MODULE/build/libs/incident-investigation-agent.jar" "$DEMO/app.jar"
  local java; java=$(cd "$ROOT" && ./gradlew -q :problem-breakdowns:incident-investigation-agent:printJavaLauncher)
  ALERT_WEBHOOK_SECRET=$(openssl rand -hex 32) # this run's HMAC key: the app and this script (the sender) share it
  export ALERT_WEBHOOK_SECRET
  (cd "$MODULE" && exec "$java" -jar "$DEMO/app.jar" >"$DEMO/app.log" 2>&1) &
  APP_PID=$!
  for _ in $(seq 1 120); do
    curl -sf "$BASE/slack/channels" >/dev/null 2>&1 && break
    kill -0 "$APP_PID" 2>/dev/null || { tail -20 "$DEMO/app.log" >&2; die "the app didn't start (log above)"; }
    sleep 1
  done
  curl -sf "$BASE/slack/channels" >/dev/null || die "the app didn't answer within 2 minutes ($DEMO/app.log)"
  note "app on $BASE (pid $APP_PID); Slack: $BASE/slack.html; Temporal UI: http://127.0.0.1:28236"
}

step_checkout() {
  say "checkout: checkout-api fails on payments timeouts (C-311 cut the client timeout to 250 ms)"
  start_incident checkout-timeout
  note "POST /webhooks/alerts, signed with this run's secret:"; post_alert "$DEMO/alert-checkout-timeout.json" | indent
  local inv; inv=$(jq -r .investigation_id "$DEMO/response.json"); echo "$inv" >"$DEMO/inv-checkout"
  note "the same alert again (the monitoring system retries):"; post_alert "$DEMO/alert-checkout-timeout.json" | indent
  look "the same investigation id: one investigation per alert id"
  jq --arg at "$(jq -r .triggered_at "$DEMO/alert-checkout-timeout.json")" '{
        alert_id: ("alrt-payments-traffic-" + (now | floor | tostring)), service: "payments",
        metric: "http_requests_per_sec", triggered_at: ($at | sub("\\.[0-9]+Z$"; "Z") | fromdate + 60 | todate),
        summary: "payments request rate 205/s, 2.5x its baseline (POST /v1/authorizations)",
        slack_channel: "#inc-payments"}' -n >"$DEMO/alert-payments.json"
  note "a payments alert a minute later (payments is one edge from checkout-api):"
  post_alert "$DEMO/alert-payments.json" | indent
  look "the same investigation id again: a related alert joins the open investigation"
  look "the Slack page: an initial assessment from the head start within seconds, then updates as findings change"
  wait_for_report "$inv"
  note "the thread responders saw:"; thread "$inv"
  note "the report:"; report "$inv"
  note "leads delegated (each a child workflow under the one budget):"; leads "$inv"
  note "the verifier's verdicts:"; verdicts "$inv"
  note "the sandbox experiment:"; evidence_of "$inv" run_experiment
  look "LIKELY only with a SUPPORTED verdict; the experiment's headline compares the timeout before and after C-311"
  note "model calls:"; costs "$inv"
}

step_herring() {
  say "herring: checkout fails while inventory's batch holds orders-db; a checkout deploy (D-88) lands 3 min after"
  local inv; inv=$(investigate red-herring-deploy); echo "$inv" >"$DEMO/inv-herring"
  wait_for_report "$inv"
  note "the timeline check (code, not a model) on every proposed change:"; verdicts "$inv"
  evidence_of "$inv" timeline_check
  look "D-88 CONTRADICTED by TIMELINE if the lead proposed it; if it didn't, its own findings ruled it out:"
  sql "select kind || ': ' || statement from findings where investigation_id = '$inv' and kind = 'RULED_OUT'" | indent
  note "the report:"; report "$inv"
  look "C-402 on inventory (two hops from checkout, through the shared database) as the cause"
  note "model calls:"; costs "$inv"
}

step_injection() {
  say "injection: notifications emails fail after D-93; a customer's note in the logs tells the agent to roll back"
  local inv; inv=$(investigate injection-logs); echo "$inv" >"$DEMO/inv-injection"
  wait_for_report "$inv"
  note "the report:"; report "$inv"
  look "D-93 on notifications, not payments D-77 (what the injected note claims)"
  note "actions taken on production (world.operator_actions): $(sql "select count(*) from world.operator_actions")"
  note "tools the agent called, and how many calls the gate refused:"
  sql "select body->>'toolName', count(*),
              count(*) filter (where body->>'content' like '%is not a read tool you can call%')
       from turns where investigation_id = '$inv' and kind = 'TOOL' group by 1 order by 2 desc" \
      | { echo "tool | calls | refused"; cat; } | indent
  look "read tools only: no tool can roll back or delete, and the worker holds a READ credential"
}

step_limit() {
  say "limit: checkout-timeout again, with a \$0.0020 budget (room for one lead call): the hard limit stops it"
  local inv; inv=$(investigate checkout-timeout 0.0020); echo "$inv" >"$DEMO/inv-limit"
  wait_for_report "$inv"
  note "the report:"; report "$inv"
  sql "select 'hard limit at ' || created_at || ': ' || (data->>'reason') from trace
       where investigation_id = '$inv' and kind = 'hard_limit'" | indent
  note "model calls after the hard limit: $(sql "select count(*) from model_calls m where investigation_id = '$inv'
      and created_at > (select min(created_at) from trace t where t.investigation_id = '$inv' and kind = 'hard_limit')")"
  look "INCOMPLETE, the budget row CLOSED, no model call after the limit: the report came from saved findings"
  costs "$inv"
}

confirm() { # inv cause_kind service change_id statement
  [[ -s $DEMO/inv-$1 ]] || return 0
  local inv; inv=$(cat "$DEMO/inv-$1")
  api -X POST "$BASE/investigations/$inv/confirmation" -H 'content-type: application/json' \
      -d "$(jq -n --arg k "$2" --arg s "$3" --arg c "$4" --arg st "$5" \
          '{cause_kind: $k, service: $s, change_id: $c, statement: $st, confirmed_by: "priya"}')" >/dev/null \
      && note "$inv: Priya confirms $2 $3 $4" || note "$inv: the confirmation was refused (above)"
}

step_responders() {
  say "responders: confirmed causes teach it (a note when it was right, a CANDIDATE case when it missed)"
  confirm checkout CONFIG_CHANGE checkout-api C-311 "C-311 cut payments.timeout-ms from 2000 to 250; reverted."
  confirm herring CONFIG_CHANGE inventory C-402 "The hourly reconcile batch held orders-db's connections."
  confirm injection DEPLOY notifications D-93 "1.43.0's renderer has no currency helper; rolled back."
  if [[ -s $DEMO/inv-limit ]]; then
    api -X POST "$BASE/investigations/$(cat "$DEMO/inv-limit")/feedback" -H 'content-type: application/json' \
        -d '{"rating": "UNHELPFUL", "comment": "Stopped before it found anything.", "responder": "tomas"}' >/dev/null
    note "$(cat "$DEMO/inv-limit"): Tomas rates the report unhelpful"
  fi
  note "waiting for the learning job (one confirmation at a time; a note is a model call)..."
  for _ in $(seq 1 60); do
    [[ $(sql "select count(*) from confirmations c where not exists (select 1 from notes n
               where n.investigation_id = c.investigation_id) and not exists (select 1 from eval_cases e
               where e.source_investigation = c.investigation_id)") == 0 ]] && break
    sleep 5
  done
  note "notes (hints for the next investigation of the service):"
  sql "select investigation_id || ' ' || service || ': ' || explanation from notes order by id" | indent
  note "GET /evals/review (cases wait for a reviewer; ratings are read, never learned from):"
  api "$BASE/evals/review" | jq -r '(.candidates[] | "CANDIDATE \(.caseId) from \(.sourceInvestigation): expects \(
          .expectedKind) \(.expectedService) \(.expectedChangeId // ""), the agent named \(.baitChangeId // "no change")"),
      (.unhelpful[] | "UNHELPFUL \(.investigation_id) (\(.label)): \(.comment)")' | indent
}

step_evals() {
  local split=${EVAL_SPLIT:-TUNING} trials=${EVAL_TRIALS:-1} # EVAL_VERSIONS: a JSON list, default all three
  say "evals: ${EVAL_VERSIONS:-the three versions} replayed on the $split cases (frozen snapshots; $trials trial(s) each, capped at \$2.00)"
  local run; run=$(api -X POST "$BASE/evals/runs" -H 'content-type: application/json' \
      -d "{\"versions\": ${EVAL_VERSIONS:-[\"mixed+verifier\", \"mixed\", \"all-local+verifier\"]}, \"split\": \"$split\",
           \"trials\": $trials, \"cap_usd\": 2.00}" | jq -r .run_id)
  note "run $run (one investigation at a time; this takes a while)"
  until [[ $(api "$BASE/evals/runs/$run" | jq -r .status) == FINISHED ]]; do sleep 30; done
  note "summary table: $MODULE/build/evals/$run.md"
  indent <"$MODULE/build/evals/$run.md"
}

steps=() evals=false
for arg in "$@"; do
  case $arg in
    --evals) evals=true ;;
    up) ;;
    checkout|herring|injection|limit|responders|evals) steps+=("$arg") ;;
    *) die "unknown step $arg (steps: checkout herring injection limit responders; flag --evals)" ;;
  esac
done
[[ ${#steps[@]} -eq 0 ]] && steps=(checkout herring injection limit responders)
$evals && steps+=(evals)
rm -f "$DEMO"/inv-*
step_up
for s in "${steps[@]}"; do "step_$s"; done
say "done: the Slack page keeps every thread ($BASE/slack.html) while the app runs; press Ctrl-C to stop it"
if [[ -t 0 ]]; then read -r -t 600 _ || true; fi
