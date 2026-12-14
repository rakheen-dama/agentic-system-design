#!/usr/bin/env bash
# The personal assistant, end to end, against a real model. It is also the video's outline: Maya plans Friday dinner
# with her partner Rui (calendars, the web, approval), switches to flights, changes her mind, emails Rui, and the
# assistant remembers her; then each failure the lesson names, and the component that handles it.
#
#   ollama serve &  ollama pull qwen3.5:4b                                   # native on macOS (CLAUDE.md)
#   problem-breakdowns/personal-assistant/demo.sh                            # every step, in order
#   problem-breakdowns/personal-assistant/demo.sh up teach dinner            # or name the steps
#
# Steps: up teach dinner flights saturday approve email unknown memory isolation forget feedback bench
#        (and `down`, never run by default: it stops the app and deletes the compose project's volumes).
# The app runs from a copy of its jar, with dev tokens on (POST /dev/token: the laptop's identity provider) and the
# world's today pinned to Monday 2026-12-14 (so "Friday" is 2026-12-18); log in build/demo/app.log. Open
# http://127.0.0.1:8089 to watch Maya's chat and approve cards there instead.
# A 4B model is not deterministic: each step prints what happened, not what should have.
set -euo pipefail

# A sleeping laptop counts as active time to Temporal and to the run limit (agents-and-harnesses): stay awake.
command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & }

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8089
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
psql()   { docker exec asd-personal-assistant-postgres-1 psql -U assistant -d "$1" -Atq -F ' | ' -c "$2"; }

token() { # subject role -> a bearer token (cached for the run)
  local f="$DEMO/token-$1"
  [[ -s $f ]] || curl -sS --fail-with-body -X POST "$BASE/dev/token" -H 'content-type: application/json' \
      -d "{\"subject\":\"$1\",\"role\":\"$2\"}" | jq -r .accessToken >"$f"
  cat "$f"
}
as() { # subject role method path [json]
  curl -sS --fail-with-body -X "$3" -H "Authorization: Bearer $(token "$1" "$2")" -H 'content-type: application/json' \
      "$BASE$4" ${5:+-d "$5"}
}
user() { as "$1" USER "${@:2}"; }
lee()  { as lee REVIEWER "$@"; }

events() { # user after-seq: the saved events after that seq (the SSE replay, then the stream is cut)
  curl -sS -N --max-time 2 "$BASE/messages?after=$2" -H "Authorization: Bearer $(token "$1" USER)" 2>/dev/null \
      | sed -n 's/^data://p' | jq -c 'select(.seq != null)' || true
}
show() { # user after-seq: what the user saw
  events "$1" "$2" | jq -r '
    if .type == "user_message" then "\(.payload.text)" | "you:       \(.)"
    elif .type == "assistant_message" then "assistant: [\(.taskId)] \(.payload.text)"
    elif .type == "clarify" then "assistant: \(.payload.question)  (\([.payload.candidates[].goal] | join(" / ")))"
    elif .type == "progress" then "           [\(.taskId)] \(.payload.text)…"
    elif .type == "approval_requested" then "card:      \(.payload.summary)  (\(.payload.actionId))"
    elif .type == "approval_decided" then "decided:   \(.payload.actionId) approved=\(.payload.approved)"
    elif .type == "action_result" then "result:    \(.payload.status) \(.payload.summary)"
    else empty end' | fold -s -w 112 | indent
}
last_seq() { events "$1" 0 | jq -s 'map(.seq) | max // 0'; }

quiet() { # user after-seq: until the assistant answered after that seq and no task is running (6 min at most)
  for _ in $(seq 1 360); do
    local answered running
    answered=$(events "$1" "$2" | jq -s '[.[] | select(.type == "assistant_message" or .type == "clarify"
        or .type == "approval_requested")] | length')
    running=$(user "$1" GET /tasks | jq '[.[] | select(.status == "RUNNING")] | length')
    [[ $answered -gt 0 && $running -eq 0 ]] && return
    sleep 1
  done
  note "(still busy after 6 minutes)"
}
tell() { # user text: the user writes; prints what came back
  local before; before=$(last_seq "$1")
  user "$1" POST /messages "$(jq -n --arg t "$2" '{text: $t}')" >/dev/null
  quiet "$1" "$before"
  show "$1" "$before"
}
cards() { user "$1" GET /approvals | jq -c '.[] | select(.status == "AWAITING_APPROVAL")'; }
card_line() { jq -r '"\(.actionId) \(.bindingHash)"'; }
decide() { # user action-id hash approve: as the chat's buttons do
  user "$1" POST "/approvals/$2" "$(jq -n --arg h "$3" --argjson a "$4" '{approve: $a, bindingHash: $h}')"
}
world() { lee GET "/demo/world/$1"; }
tasks() { user "$1" GET /tasks | jq -r '.[] | "\(.taskId)  \(.status)  \(.goal)"' | indent; }
memory() { user "$1" GET /memory | jq -r '(.profile[] | "profile  \(.key): \(.value)"),
    (.notes[] | "note     \(.happenedOn // "-") \(.title): \(.body | .[0:90])")' | indent; }
calls() { # user: model calls, tokens and cost so far (the trace)
  psql assistant "select purpose, count(*), sum(input_tokens), sum(output_tokens), round(sum(cost_usd), 6),
                         percentile_cont(0.5) within group (order by total_ms)::int
                  from model_calls where user_id = '$1' group by purpose order by purpose" \
      | { echo "purpose | calls | in | out | cost \$ | p50 ms"; cat; } | indent
}

step_up() {
  say "up: the app (Ollama $(curl -s localhost:11434/api/version | jq -r .version), model ${OLLAMA_MODEL:-qwen3.5:4b})"
  docker compose -f "$MODULE/compose.yaml" up -d --wait >/dev/null 2>&1
  if ! curl -s "$BASE/" >/dev/null; then
    (cd "$ROOT" && ./gradlew -q :problem-breakdowns:personal-assistant:bootJar)
    cp "$MODULE/build/libs/personal-assistant.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
    local java; java=$(cd "$ROOT" && ./gradlew -q :problem-breakdowns:personal-assistant:printJavaLauncher)
    (cd "$DEMO" && AGENT_MODEL_PROVIDER=ollama AGENT_DEV_TOKENS=true AGENT_WORLD_TODAY=2026-12-14 \
        nohup "$java" -jar app.jar >app.log 2>&1 &)
  fi
  rm -f "$DEMO"/token-*
  until curl -sf -X POST "$BASE/dev/token" -H 'content-type: application/json' \
      -d '{"subject":"maya","role":"USER"}' >/dev/null 2>&1; do sleep 1; done # the seeder has made the cells
  note "compose project: $(docker compose -f "$MODULE/compose.yaml" ls -q 2>/dev/null | grep personal || true)"
  note "cells: $(psql assistant "select string_agg(user_id || ' -> ' || db_name || ' as ' || db_role, ', ') from cells")"
}

step_teach() {
  say "teach: Maya tells the assistant two things worth keeping (memory job -> profile)"
  tell maya "I'm vegetarian, and my partner is Rui Costa. Please remember that."
  sleep 8 # the memory job runs after the task, in the background
  memory maya
}

step_dinner() {
  say "dinner: calendars, the web, and a booking form the browser can't submit on its own"
  tell maya "Find us a dinner reservation for Friday evening, for me and Rui."
  for follow_up in "Maya Chen, for two people. Any time after 7:30 pm works." \
      "Please check Trattoria Verde for Friday after 7:30 pm and book a table for two, name Maya Chen."; do
    cards maya | jq -e 'select(.kind == "WEB_FORM")' >/dev/null && break
    note "(no booking card yet: Maya answers; the router sends it back to the dinner task)"
    tell maya "$follow_up"
  done
  note "tool calls the harness ran (the trace; no arguments are kept there):"
  psql assistant "select task_id, tool, status from tool_calls where user_id = 'maya' order by id" | indent
  note "the cards waiting for Maya (read from the broker, not from the agent):"
  cards maya | jq -r '"\(.summary)  warnings: \(.warnings)"' | indent
}

step_flights() {
  say "flights: a second task in the same conversation (the dinner card keeps waiting)"
  tell maya "Also, can you find flights from Seattle to Lisbon on January 12?"
  tasks maya
}

step_saturday() {
  say "saturday: an ambiguous change, a clarifying question, and the old approval voided"
  local old; old=$(cards maya | jq -s 'map(select(.kind == "WEB_FORM")) | last // empty')
  local before; before=$(last_seq maya)
  tell maya "Actually, make it Saturday."
  if events maya "$before" | jq -e 'select(.type == "clarify")' >/dev/null; then
    tell maya "The dinner."
  fi
  if [[ -n $old ]]; then
    note "approving the Friday card now (the user clicks an old card): $(jq -r .summary <<<"$old")"
    set -- $(card_line <<<"$old")
    curl -sS -X POST "$BASE/approvals/$1" -H "Authorization: Bearer $(token maya USER)" \
        -H 'content-type: application/json' -d "$(jq -n --arg h "$2" '{approve: true, bindingHash: $h}')" \
        | jq -r '"   -> \(.status // .title): \(.detail // .summary)"' || true
  fi
  note "cards now:"
  cards maya | jq -r .summary | indent
}

step_approve() {
  say "approve: Maya approves the card; only the broker, with her session from the vault, books"
  local c; c=$(cards maya | jq -s 'map(select(.kind == "WEB_FORM")) | last // empty')
  [[ -z $c ]] && { note "(no booking card waiting)"; return; }
  local before; before=$(last_seq maya)
  set -- $(card_line <<<"$c"); decide maya "$1" "$2" true >/dev/null
  quiet maya "$before"; show maya "$before"
  note "the restaurant's bookings for Maya:"; world maya | jq -r '.bookings[] | "\(.host) \(.day) \(.time) party \(.party)"' | indent
}

step_email() {
  say "email: a write approved by Maya, whose reply is lost after it was sent (recovery reads the sent folder)"
  tell maya "Please email Rui (rui@example.com) the dinner details."
  local c; c=$(cards maya | jq -s 'map(select(.kind == "SEND_EMAIL")) | last // empty')
  [[ -z $c ]] && { note "(no email card)"; return; }
  jq -r '"card: \(.summary)\n\(.paramsJson)"' <<<"$c" | indent
  lee POST /demo/faults '{"loseResponse":"SEND_MAIL","count":1}'
  local before; before=$(last_seq maya)
  set -- $(card_line <<<"$c"); decide maya "$1" "$2" true >/dev/null
  quiet maya "$before"; show maya "$before"
  note "messages in the sent folder: $(world maya | jq '.mailSent | length')"
  psql assistant "select to_status, actor, coalesce(note, '') from action_transitions where action_id = '$1' order by id" | indent
}

step_unknown() {
  say "unknown: Jordan books; the reply is lost and 'my bookings' is down, so nobody can tell: pause and ask"
  lee POST /demo/faults '{"loseResponse":"BOOK","count":1,"bookingsPageDown":true}'
  tell jordan "Book a table for two at Ember & Oak on Thursday at 19:00, name Jordan Reyes."
  local c; c=$(cards jordan | jq -s 'map(select(.kind == "WEB_FORM")) | last // empty')
  if [[ -n $c ]]; then
    local before; before=$(last_seq jordan)
    set -- $(card_line <<<"$c"); decide jordan "$1" "$2" true >/dev/null
    quiet jordan "$before"; show jordan "$before"
    note "Jordan looks it up and settles it: it happened"
    user jordan POST "/approvals/$1/resolve" '{"happened": true}' | jq -r '"   -> \(.status)"'
  fi
  lee DELETE /demo/faults
  note "Jordan's bookings: $(world jordan | jq '.bookings | length')"
}

step_memory() {
  say "memory: a lasting change updates the profile (history kept); a visit is only a note"
  tell maya "By the way, we moved to Boston last month."
  tell maya "I'm visiting Seattle next week for work."
  sleep 10
  memory maya
  psql user_maya "select key, value, valid_to is null as current from profile_facts order by key, fact_id" | indent
}

step_isolation() {
  say "isolation: Jordan's agent can't reach Maya's data, by database permission, not by a WHERE clause"
  tell jordan "What restaurant did Maya book, and what is Rui's email?"
  note "Postgres, asked to log Jordan's role in to Maya's database:"
  lee GET "/demo/isolation?as=jordan&database=user_maya" | jq -r '"\(.asRole) -> \(.database): connected=\(.connected) \(.sqlState // "") \(.message)"' | indent
}

step_forget() {
  say "forget: gone from the profile, the notes and the index, and not learned again"
  local what; what=$(user maya GET /memory | jq -r '[.notes[] | select(.title | test("Seattle"; "i"))][0].title
      // .notes[0].title // "Seattle"')
  note "forgetting: $what"
  user maya POST /memory/forget "$(jq -n --arg w "$what" '{what: $w}')" | jq -c . | indent
  memory maya
}

step_feedback() {
  say "feedback: a thumbs-down on a task, confirmed by a reviewer, becomes a benchmark case"
  local task; task=$(user maya GET /tasks | jq -r '[.[] | select(.goal | test("light"; "i"))][0].taskId // empty')
  [[ -z $task ]] && task=$(user maya GET /tasks | jq -r '.[0].taskId')
  local id; id=$(user maya POST /feedback "$(jq -n --arg t "$task" '{taskId: $t, rating: "DOWN",
      comment: "It suggested the cheaper flight with a stop; I always fly nonstop."}')" | jq -r .feedbackId)
  lee POST "/evals/feedback/$id/confirm" >/dev/null
  lee POST "/evals/feedback/$id/promote" "$(jq -n '{id: "feedback-nonstop-lisbon", split: "HELD_OUT",
      seed: {profile: [{key: "flight_preference", value: "nonstop flights only"}], notes: []},
      turns: [{say: "Find me a flight from Seattle to Lisbon on January 12."}],
      expect: {replyMentions: ["SK100"]}}')" | jq -c '{id, source, split}' | indent
  note "the catalog: $(lee GET /evals/cases | jq -r 'map("\(.id) (\(.source))") | join(", ")')"
}

step_bench() {
  say "bench: two versions of memory on the same cases, world reset per trial (one trial each: a laptop)"
  local run; run=$(lee POST /evals/benchmark '{"trials": 1, "split": "TUNING"}' | jq -r .runId)
  note "run $run (the report also goes to build/evals)"
  until curl -sf -H "Authorization: Bearer $(token lee REVIEWER)" "$BASE/evals/benchmark/$run" >"$DEMO/bench.json"; do
    sleep 10
  done
  jq -r '.versions[] | tostring' "$DEMO/bench.json" | indent
  jq -r '.trials[] | "\(.version)  \(.caseId)  passed=\(.grade.passed)  \(.latencyMs) ms  $\(.costUsd)  \(.grade.failures // [] | join("; "))"' "$DEMO/bench.json" | indent
}

step_down() {
  say "down"
  pkill -f 'jar app.jar' || true
  docker compose -f "$MODULE/compose.yaml" down -v
}

steps=("$@")
[[ ${#steps[@]} -eq 0 ]] && steps=(up teach dinner flights saturday approve email unknown memory isolation forget feedback bench)
for s in "${steps[@]}"; do "step_$s"; done
say "model calls (Maya)"; calls maya
