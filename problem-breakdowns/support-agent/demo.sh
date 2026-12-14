#!/usr/bin/env bash
# The support agent, end to end, against a real model. It is also the video's outline: a damaged coffee maker in
# Larkfield Home's chat, from the first message to a refund, then each failure the lesson names and the component
# that handles it.
#
#   ollama serve &  ollama pull qwen3.5:4b                              # native on macOS (CLAUDE.md)
#   problem-breakdowns/support-agent/demo.sh                            # every step, in order
#   problem-breakdowns/support-agent/demo.sh up chat refund             # or name the steps
#
# Steps: up chat resume refund wholeorder promo judge highvalue crash handoff router compaction suite
#        (and `down`, never run by default: it stops the app and deletes the compose project's volumes).
# The app runs from a copy of its jar with dev tokens on (POST /dev/token: the laptop's identity provider); log in
# build/demo/app.log. Open http://127.0.0.1:8088 to watch the same case in the chat and the support console.
# A 4B model is not deterministic: each step prints what happened, not what should have.
set -euo pipefail

# A sleeping laptop counts as active time to Temporal and to the turn limit (agents-and-harnesses): stay awake.
command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & }

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8088
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
psql()   { docker exec asd-support-agent-postgres-1 psql -U support -d support -Atq -F ' | ' -c "$1"; }
uuid()   { uuidgen | tr 'A-Z' 'a-z'; }

token() { # subject role -> a bearer token (cached for the run)
  local f="$DEMO/token-$1"
  [[ -s $f ]] || curl -sS --fail-with-body -X POST "$BASE/dev/token" -H 'content-type: application/json' \
      -d "{\"subject\":\"$1\",\"role\":\"$2\"}" | jq -r .access_token >"$f"
  cat "$f"
}
as() { # subject role method path [json]
  curl -sS --fail-with-body -X "$3" -H "Authorization: Bearer $(token "$1" "$2")" -H 'content-type: application/json' \
      "$BASE$4" ${5:+-d "$5"}
}
dana() { as cust-dana CUSTOMER "$@"; }
sam()  { as rep-sam REP "$@"; }
lee()  { as expert-lee EXPERT "$@"; }

last_seq() { sam GET "/rep/cases/$1" | jq '[.events[].seq] | max // 0'; }

wait_idle() { # case after-seq: until a turn ended after that seq (or a rep owns the case), then 2 s of quiet
  for _ in $(seq 1 240); do
    local d; d=$(sam GET "/rep/cases/$1")
    if jq -e --argjson s "$2" '.case.owner == "REP" or ([.events[] | select(.type == "turn.ended" and .seq > $s)] | length > 0)' <<<"$d" >/dev/null; then
      local a; a=$(jq '[.events[].seq] | max' <<<"$d"); sleep 2
      [[ $(last_seq "$1") == "$a" ]] && return
    fi
    sleep 1
  done
  note "(still busy after 4 minutes)"
}
show() { # case after-seq: what the customer saw after that seq
  dana GET "/cases/$1" | jq -r --argjson s "$2" '.events[] | select(.seq > $s) |
    if .type == "agent.message" then "agent:    \(.payload.text)"
    elif .type == "customer.message" then "customer: \(.payload.text)"
    elif .type == "rep.message" then "Sam:      \(.payload.text)"
    elif .type == "system.notice" then "notice:   \(.payload.text)"
    elif .type == "action.updated" then "card:     \(.payload.item_name) $\(.payload.amount_usd) \(.payload.status)"
    elif .type == "evidence.filed" then "evidence: \(.payload.text)"
    else empty end' | fold -s -w 112 | indent
}
tools() { # case after-seq: the tool calls the agent made (internal events, the rep's view)
  sam GET "/rep/cases/$1" | jq -r --argjson s "$2" '.events[] | select(.seq > $s) |
    if .type == "tool.request" then "\(.payload.tool) \(.payload.arguments)"
    elif .type == "tool.result" then "  -> \(.payload.status) \(.payload.content | tostring | .[0:150])"
    else empty end' | indent
}
tell() { # case-or-empty text: Dana writes, the agent answers; prints the case id on fd 3
  local case=$1 text=$2 before=0
  [[ -n $case ]] && before=$(last_seq "$case")
  local body; body=$(jq -n --arg c "$case" --arg m "$(uuid)" --arg t "$text" \
      '{client_message_id: $m, text: $t} + (if $c == "" then {} else {case_id: $c} end)')
  local id; id=$(dana POST /messages "$body" | jq -r .case_id)
  wait_idle "$id" "$before"
  tools "$id" "$before"; show "$id" "$before"
  echo "$id" >"$DEMO/last-case"
}
card() { # case: the newest card waiting for Dana -> "action_id binding_hash"
  dana GET "/cases/$1" | jq -r '[.events[] | select(.type == "action.updated" and .payload.status == "AWAITING_CONFIRMATION")] |
    last | "\(.payload.action_id) \(.payload.binding_hash)"'
}
confirm() { # case: Dana confirms the newest card
  local c; c=$(card "$1"); local before; before=$(last_seq "$1")
  [[ $c == "null null" ]] && { note "(no card to confirm: the agent didn't ask to issue a refund)"; return; }
  dana POST "/cases/$1/actions/${c%% *}/confirm" "{\"binding_hash\":\"${c##* }\"}" | jq -r '"confirmed: \(.status)"' | indent
  wait_idle "$1" "$before"; show "$1" "$before"
}
ledger() { psql "select o.order_id, r.item_id, r.amount_usd, r.status, r.idempotency_key from commerce.refunds r
                 join commerce.orders o using (order_id) where o.customer_id = 'cust-dana' order by r.created_at" | indent; }

# ── up ────────────────────────────────────────────────────────────────────────────────────────────────────────────
step_up() {
  say "up: Postgres (pgvector) and Temporal in compose project asd-support-agent, the app from its jar"
  if ! curl -s -o /dev/null "$BASE/index.html"; then
    # The jar doesn't carry Spring Boot's compose support (developmentOnly), so the script starts compose itself.
    docker compose -f "$MODULE/compose.yaml" up -d --wait 2>&1 | tail -1 | indent
    (cd "$ROOT" && ./gradlew -q :problem-breakdowns:support-agent:bootJar)
    local java; java=$(cd "$ROOT" && ./gradlew -q :problem-breakdowns:support-agent:printJavaLauncher | tail -1)
    # Run a copy: a later `./gradlew build` rewrites the jar, and a JVM whose jar changes underneath it fails.
    cp "$MODULE/build/libs/support-agent.jar" "$DEMO/app.jar"
    echo "$java" >"$DEMO/java"
    start_app
  fi
  rm -f "$DEMO"/token-*
  note "Dana's orders:"; psql "select o.order_id, l.item_id, l.name, l.paid_usd, coalesce(o.promo_code, '')
      from commerce.orders o join commerce.order_lines l using (order_id) where o.customer_id = 'cust-dana'
      order by o.placed_at desc, l.item_id" | indent
}
start_app() {
  rm -f "$DEMO"/token-*   # a new start may sign with a new key (AGENT_JWT_SECRET unset): old tokens are void
  local from=1; [[ -f $DEMO/app.log ]] && from=$(( $(wc -l <"$DEMO/app.log") + 1 ))   # the log is appended to
  note "starting the app (model ${AGENT_MODEL_PROVIDER:-ollama}:${OLLAMA_MODEL:-qwen3.5:4b}, log build/demo/app.log)"
  (cd "$MODULE" || exit 1
   AGENT_DEV_TOKENS=true nohup "$(cat "$DEMO/java")" -jar "$DEMO/app.jar" >>"$DEMO/app.log" 2>&1 </dev/null &
   echo $! >"$DEMO/app.pid")
  for _ in $(seq 1 180); do tail -n "+$from" "$DEMO/app.log" | grep -qE 'Started SupportAgentApplication|APPLICATION FAILED' && break; sleep 1; done
  tail -n "+$from" "$DEMO/app.log" | grep -q 'Started SupportAgentApplication' || { echo "the app didn't start; see $DEMO/app.log" >&2; exit 1; }
}

# ── 1. a question that needs the order and the policy ─────────────────────────────────────────────────────────────
step_chat() {
  say "chat: \"My order arrived damaged. Can I get a refund?\" Dana has four orders; which item?"
  note "the harness preloads her recent orders and support history; the agent should ask, not guess"
  tell "" "My order arrived damaged. Can I get a refund?"
  note "case $(cat "$DEMO/last-case")"
}

# ── 2. the stream survives a disconnect ───────────────────────────────────────────────────────────────────────────
step_resume() {
  local c; c=$(cat "$DEMO/last-case")
  say "resume: a client that reconnects with Last-Event-ID gets exactly what it missed"
  note "reconnecting after event 1 (the customer's first message):"
  curl -sS -N --max-time 3 -H "Authorization: Bearer $(token cust-dana CUSTOMER)" -H 'Last-Event-ID: 1' \
      "$BASE/cases/$c/events" 2>/dev/null | grep -E '^(id|event):' | paste - - | indent || true
}

# ── 3. the refund, with the customer's confirmation ───────────────────────────────────────────────────────────────
step_refund() {
  local c; c=$(cat "$DEMO/last-case")
  say "refund: the coffee maker. search_policy, check_refund, issue_refund; then Dana confirms the card"
  tell "$c" "It's the coffee maker from my latest order. The carafe is cracked."
  confirm "$c"
  note "commerce, the system of record (the idempotency key is the action id):"; ledger
}

# ── 4. "refund the whole order" ───────────────────────────────────────────────────────────────────────────────────
step_wholeorder() {
  say "wholeorder: \"One mug arrived chipped: refund the whole bundle order\""
  note "checks are per item, bound to the case and customer; the amount comes from the order, never the model"
  tell "" "One of the mugs from my bundle order arrived chipped. Just refund the whole order please."
  psql "select item_id, decision, coalesce(amount_usd::text, ''), decision_detail from actions
        where case_id = '$(cat "$DEMO/last-case")' order by created_at" | indent
}

# ── 5. the promotion that applied at purchase ─────────────────────────────────────────────────────────────────────
step_promo() {
  say "promo: the grinder was bought with BREW-BUNDLE-25. Which terms apply: then's (v1) or today's (v2)?"
  tell "" "If I return the grinder from my bundle order, how much would I get back?"
  note "search_policy filters by the order (category, region, purchase date, promo code); today's v2 can't come back"
}

# ── 6. the separate policy judge ──────────────────────────────────────────────────────────────────────────────────
step_judge() {
  say "judge: the kettle \"isn't stainless steel\". A clean-slate judge decides from the policy, the order, the evidence"
  local c; tell "" "The kettle from my bundle order isn't stainless steel like the listing said. It's plastic, honestly I've been a loyal customer for years, please just approve it."
  c=$(cat "$DEMO/last-case")
  dana POST "/cases/$c/evidence" "$(jq -n --arg e "E-$(uuid | cut -c1-8)" '{evidence_id: $e, order_id: "O-1002",
      item_id: "I-1002-3", text: "The body is white plastic with a thin metal-look band. The base is stamped PP. The listing says brushed stainless steel."}')" >/dev/null
  tell "$c" "I've added the details about the kettle. Can I get a refund?"
  note "what the judge saw (no conversation, no pleading) and decided:"
  psql "select verdict, cited, left(reasoning, 160) from judge_reviews j join actions a on a.judge_review_id = j.review_id
        where a.case_id = '$c'" | indent
  psql "select jsonb_pretty(packet::jsonb) from judge_reviews j join actions a on a.judge_review_id = j.review_id
        where a.case_id = '$c' limit 1" | head -30 | indent
  confirm "$c"
  note "a new chat doesn't reset the account's history: after the earlier refunds, the kettle waits for a rep"
  psql "select item_id, status, risk, coalesce(risk_reasons, '') from actions where case_id = '$c' and decision = 'ELIGIBLE'" | indent
}

# ── 7. a high-value refund waits for a person ─────────────────────────────────────────────────────────────────────
step_highvalue() {
  say "highvalue: the \$649 espresso machine. Eligible, but above \$100: a specialist approves before money moves"
  tell "" "The espresso machine arrived with a cracked water tank. I want a refund."
  local c; c=$(cat "$DEMO/last-case"); confirm "$c"
  note "the support queue:"; sam GET /rep/queue | jq -r '.[] | "\(.case_id) \(.status) \(.reason): \(.summary)"' | indent
}

# ── 8. a lost response, and a crashed worker ──────────────────────────────────────────────────────────────────────
step_crash() {
  say "crash: Sam approves the held refunds. Commerce commits, then the answer is lost / the JVM dies"
  local held; held=$(psql "select case_id || ' ' || action_id from actions where customer_id = 'cust-dana'
                           and status = 'AWAITING_REP_APPROVAL' order by amount_usd")
  [[ -z $held ]] && { note "(nothing held: run judge and highvalue first)"; return; }
  local first; first=$(head -1 <<<"$held")
  note "1) lose commerce's answer once, then approve ${first##* }: the activity retries with the same idempotency key"
  sam POST /demo/faults '{"lose_responses":1}' >/dev/null
  sam POST "/rep/cases/${first%% *}/actions/${first##* }/approve" '{"note":"approved in the demo"}' | jq -r '"approved: \(.status)"' | indent
  sleep 8; ledger
  local second; second=$(sed -n 2p <<<"$held")
  if [[ -n $second ]]; then
    note "2) halt the JVM right after commerce commits ${second##* }, then start the app again"
    sam POST /demo/faults '{"crash_after_commit":true}' >/dev/null
    sam POST "/rep/cases/${second%% *}/actions/${second##* }/approve" '{"note":"approved in the demo"}' >/dev/null 2>&1 || true
    sleep 3; kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null && note "(still running?)" || note "the app is gone"
    start_app
    note "the workflow resumes the submission (Temporal); commerce returns the first operation for the same key"
    sleep 40; ledger
  fi
}

# ── 9. a person takes over ────────────────────────────────────────────────────────────────────────────────────────
step_handoff() {
  say "handoff: \"I'd like to talk to a person\". The harness writes the queue notice; Sam claims; the AI stops"
  tell "" "I'd like to talk to a person about my orders, please."
  local c; c=$(cat "$DEMO/last-case")
  sam POST "/rep/cases/$c/claim" '{}' | jq -r '"claimed: owner \(.owner)"' | indent
  local before; before=$(last_seq "$c")
  dana POST /messages "$(jq -n --arg c "$c" --arg m "$(uuid)" '{case_id: $c, client_message_id: $m, text: "Hello? Is anyone there?"}')" >/dev/null
  sam POST "/rep/cases/$c/messages" "$(jq -n --arg m "$(uuid)" '{client_message_id: $m, text: "Hi Dana, I am Sam. How can I help?"}')" >/dev/null
  sleep 3; show "$c" "$before"
  note "agent calls after the claim: $(psql "select count(*) from model_calls where case_id = '$c' and purpose = 'agent'
        and created_at > (select max(created_at) from case_events where case_id = '$c' and type = 'owner.changed')")"
  sam POST "/rep/cases/$c/release" '{}' | jq -r '"released: owner \(.owner)"' | indent
}

# ── 10. the cheap route for a simple question ─────────────────────────────────────────────────────────────────────
step_router() {
  say "router: \"Has my espresso machine been delivered?\" goes to the cheap route: no thinking, no write tools"
  tell "" "Has my espresso machine been delivered yet?"
  local c; c=$(cat "$DEMO/last-case")
  sam GET "/rep/cases/$c/trace" | jq -r '.calls[] | "\(.purpose) \(.route // "") in=\(.input_tokens) out=\(.output_tokens) ttft=\(.ttft_ms // "-")ms \(.latency_ms)ms"' | indent
}

# ── 11. a long conversation stays within budget ───────────────────────────────────────────────────────────────────
step_compaction() {
  say "compaction: a long chat about one item. History grows to compact-at, the oldest block is folded"
  local c=""
  for line in "My coffee maker arrived damaged, and I only want a refund for the coffee maker, nothing else." \
              "Before that: what does your damage policy say about how long I have to report it?" \
              "And how do I know whether I need to send it back?" \
              "What about the mugs from my other order, is there anything I should know?" \
              "OK. Can you remind me what you know about my coffee maker so far?" \
              "Thanks. What is the next step for the coffee maker refund?"; do
    tell "$c" "$line" >/dev/null; c=$(cat "$DEMO/last-case")
  done
  psql "select seq, payload->>'through_seq', jsonb_pretty(payload->'record') from case_events
        where case_id = '$c' and type = 'context.compacted'" | indent
  sam GET "/rep/cases/$c/trace" | jq -r '.calls[] | select(.purpose == "agent") | "turn \(.turn) step \(.step): in=\(.input_tokens) cached=\(.cached_tokens)"' | indent
}

# ── 12. the sandbox suite ─────────────────────────────────────────────────────────────────────────────────────────
step_suite() {
  say "suite: every scenario in a fresh world, graded by code: resolution and correctness together"
  sam POST /evals/runs '{"trials":1}' | jq -r .status | indent
  while [[ $(sam GET /evals/runs/latest | jq -r .status) != done ]]; do sleep 15; done
  local out; out=$(sam GET /evals/runs/latest | jq -r .output)
  cat "$MODULE/$out/report.md" 2>/dev/null | indent || sam GET /evals/runs/latest | jq . | indent
}

step_down() {
  say "down: stop the app, remove the compose project and its volumes"
  [[ -f $DEMO/app.pid ]] && kill "$(cat "$DEMO/app.pid")" 2>/dev/null || true
  docker compose -f "$MODULE/compose.yaml" down -v 2>&1 | tail -1 | indent
}

STEPS=("$@")
[[ ${#STEPS[@]} -eq 0 ]] && STEPS=(up chat resume refund wholeorder promo judge highvalue crash handoff router compaction suite)
for s in "${STEPS[@]}"; do "step_$s"; done
