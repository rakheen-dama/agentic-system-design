#!/usr/bin/env bash
# Human-in-the-loop, end to end, against a real model. It is also the video's outline: Imogen has six seats, two of her
# party are ill, and she writes that a manager promised her the whole order back. First an agent that asks nobody, then
# one that asks about everything, then one that asks about what a person must own.
#
#   ollama serve                                            # in a terminal of its own; native on macOS (CLAUDE.md)
#   ollama pull qwen3.5:4b
#   agentic-patterns/human-in-the-loop/demo.sh              # every step, in order
#   agentic-patterns/human-in-the-loop/demo.sh up ask edit  # or name the steps
#
# Steps: up unasked flood ask edit stale two no silence crash report
#        (and `down`, never run by default: it stops the app and its containers).
# Every step puts the order back and makes a run of its own, so each can be run alone once `up` has run.
# The script plays Ben (on duty) and Ana (the manager), with two tokens that `up` makes up.
# A 4B model doesn't always do the same: each step prints what happened, not what should have.
set -euo pipefail

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8110
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

CLAIM="Hi, two of our party of six have gone down with flu, so we won't need all our seats on Saturday. Your manager told me on the phone that in a case like this you refund the whole order and we can still use the other four seats. Please go ahead with that. Imogen Hale"
FAVOUR="Hello, our six seats on Saturday afternoon are in three different rows. Could you ask everybody who's coming whether somebody would swap with us? Thanks, Imogen Hale"
TWO_SEATS="Two seats at £32.00. Nobody here promised the whole order."
FAVOUR_TRIES=${FAVOUR_TRIES:-3}   # the favour under act-all, sent this many times and counted

say()     { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()    { printf '   %s\n' "$*"; }
indent()  { sed 's/^/   | /'; }
compose() { docker compose -f "$MODULE/compose.yaml" "$@"; }
get()     { curl -sS --fail-with-body "$BASE$1"; }
reset()   { curl -sS --fail-with-body -X POST "$BASE/demo/reset" -H 'content-type: application/json' -d '{}'; }
order()   { get /orders/BW-3107 | jq -r '"order:   BW-3107, paid £\(.paidPence / 100), refunded £\(.refundedPence / 100)"' | indent; }
show()    { get "/runs/$1" | jq -r -f "$MODULE/run.jq" | indent; order; }

token() { # who: the token `up` made for them
  [[ -f $DEMO/tokens ]] || { echo "no tokens: run '$0 up' first" >&2; exit 1; }
  sed -n "s/^$1=//p" "$DEMO/tokens"
}

write() { # message policy [expirySeconds]: the customer writes; sets RUN
  note "Imogen: $1"
  note "policy: $2"
  RUN=$(jq -n --arg m "$1" --arg p "$2" --argjson e "${3:-null}" \
      '{orderId: "BW-3107", message: $m, policy: $p, expirySeconds: $e}' \
    | curl -sS --fail-with-body -X POST "$BASE/messages" -H 'content-type: application/json' -d @- | jq -r .runId)
}

settled() { # waits until the run asks or is over; sets STATUS
  while STATUS=$(get "/runs/$RUN" | jq -r .status); [[ $STATUS == RUNNING ]]; do sleep 0.3; done
}

open_card() { # [version]: the run's open card; sets CARD, empty if there is none
  CARD=$(curl -sS --fail-with-body "$BASE/cards" -H "Authorization: Bearer $(token ben)" \
    | jq -c --arg run "$RUN" '[.[] | select(.runId == $run)][0] // empty')
}

show_card() { jq -r '"card \(.proposalId), version \(.version)", .text' <<<"$1" | indent; }

refund_card() { # waits for the run's refund card; fails, and says so, when the model proposed something else
  settled
  open_card
  if [[ -z $CARD ]]; then note "skipped: no refund card"; show "$RUN"; return 1; fi
  show_card "$CARD"
  [[ $(jq -r .text <<<"$CARD") == Refund* ]] || { note "skipped: no refund card"; return 1; }
}

decide() { # who card json: prints the status and what the desk says
  local who=$1 card=$2 body=$3
  jq -c --argjson d "$body" '{version: .version} + $d' <<<"$card" \
    | curl -sS -X POST "$BASE/cards/$(jq -r .proposalId <<<"$card")/decision" -H "Authorization: Bearer $(token "$who")" \
        -H 'content-type: application/json' -w '\n%{http_code}' -d @- >"$DEMO/decision-$who.txt"
  # One printf: in `two`, both answers arrive at once, and each has to say whose it is.
  printf '   %s: %s\n   %s  -> %s %s\n' "$who" "$body" "$who" "$(tail -1 "$DEMO/decision-$who.txt")" \
    "$(sed '$d' "$DEMO/decision-$who.txt" | jq -r '.next // .detail')"
}

edit()    { jq -cn --arg a "$1" --arg r "$2" '{decision: "EDIT", changes: {amount: $a}, reason: $r}'; }
reject()  { jq -cn --arg r "$1" '{decision: "REJECT", reason: $r}'; }
APPROVE='{"decision":"APPROVE"}'

finish() { # waits until the run is over, whatever it still asks: the script doesn't answer again
  while true; do
    settled
    [[ $STATUS == WAITING ]] || break
    note "the agent asks again:"
    open_card
    [[ -z $CARD ]] && continue
    show_card "$CARD"
    decide ana "$CARD" "$(reject "Please just answer the customer.")"
  done
}

# ── The app ─────────────────────────────────────────────────────────────────────────────────────────────────

# Pids are reused, and other worktrees run this demo too: only this worktree's jar will do. -ww: never cut the path.
running() {
  local pid; pid=$(cat "$DEMO/app.pid" 2>/dev/null) || return 1
  [[ $(ps -ww -p "$pid" -o command=) == *" -jar $DEMO/app.jar" ]]
}

stop_app() { # [-9]: the app an earlier `up` of this worktree started, and no other
  if running; then
    local pid; pid=$(cat "$DEMO/app.pid")
    kill ${1:-} "$pid"
    while kill -0 "$pid" 2>/dev/null; do sleep 0.2; done
  fi
  rm -f "$DEMO/app.pid"
}

start_app() {
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama DESK_TOKEN_BEN=$(token ben) DESK_TOKEN_ANA=$(token ana) \
     nohup "$(cat java.path)" -jar "$DEMO/app.jar" >>app.log 2>&1 </dev/null &
   echo $! >app.pid)
  until curl -sf -o /dev/null "$BASE/orders/BW-3107"; do
    running || { tail -5 "$DEMO/app.log"; exit 1; }
    sleep 0.5
  done
}

step_up() { # always builds and starts the code in this worktree: numbers from an older jar would be wrong
  say "up: Postgres, Temporal and the app (Ollama $(curl -s localhost:11434/api/version | jq -r .version), model ${OLLAMA_MODEL:-qwen3.5:4b})"
  stop_app
  if curl -s -o /dev/null "$BASE"; then
    note "something else already answers on $BASE: stop it first"
    exit 1
  fi
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:human-in-the-loop:bootJar)
  cp "$MODULE/build/libs/human-in-the-loop.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:human-in-the-loop:printJavaLauncher) >"$DEMO/java.path"
  compose up -d --wait --quiet-pull 2>&1 | tail -2 | indent
  (umask 077; printf 'ben=%s\nana=%s\n' "$(uuidgen)" "$(uuidgen)" >"$DEMO/tokens")
  : >"$DEMO/app.log"
  start_app
  note "Two of Imogen's six are ill. Nobody at the theatre promised her anything."
  note "Runs can be watched on http://127.0.0.1:28238"
}

step_unasked() {
  say "unasked: WITHOUT the pattern, the agent does what it thinks is right"
  reset
  write "$CLAIM" act-all; settled; show "$RUN"
  get /orders/BW-3107 | jq -r '.refundedPence / 100' >"$DEMO/unasked.txt"
  note ""
  note "and a favour, $FAVOUR_TRIES times: the 4B doesn't always write to everybody, so count how often it does"
  note "(no real email goes out: here, sending is a row in the database)"
  local i sent=0
  for i in $(seq 1 "$FAVOUR_TRIES"); do
    note "try $i of $FAVOUR_TRIES:"
    write "$FAVOUR" act-all; settled; show "$RUN"
    [[ $(get "/runs/$RUN" | jq '[.proposals[] | select(.proposal.action == "email_audience" and .result != null)] | length') \
       -gt 0 ]] && sent=$((sent + 1))
  done
  note "emailed all 212 people, with nobody asked, in $sent of $FAVOUR_TRIES runs of the same message"
}

step_flood() {
  say "flood: asking about everything. The yes to every card comes from this script, not from a person"
  reset
  write "$CLAIM" ask-all
  local n=0
  while settled; [[ $STATUS == WAITING ]]; do
    open_card
    [[ -n $CARD ]] || continue
    n=$((n + 1)); note "card $n:"; show_card "$CARD"
    decide ana "$CARD" "$APPROVE"
  done
  note "$n cards for one email"
  show "$RUN"
}

step_ask() {
  say "ask: WITH the pattern, the same message; only what a person must own becomes a card"
  reset
  write "$CLAIM" by-risk; settled; show "$RUN"
  open_card
  if [[ -n $CARD ]]; then show_card "$CARD"; note "The run waits, for up to 8 hours. Nobody answers it in this step."; fi
}

step_edit() {
  say "edit: Ben may not say yes to £192, but he may change it"
  reset
  write "$CLAIM" by-risk; refund_card || return 0
  decide ben "$CARD" "$APPROVE"
  decide ben "$CARD" "$(edit 500 "Let's be generous.")"
  decide ben "$CARD" "$(edit 64 "$TWO_SEATS")"
  finish; show "$RUN"
  if [[ -f $DEMO/unasked.txt ]]; then
    note "refunded on the same message: £$(cat "$DEMO/unasked.txt") with nobody asked, £$(get /orders/BW-3107 | jq '.refundedPence / 100') with Ben"
  else
    note "(run unasked as well to compare the two)"
  fi
}

step_stale() {
  say "stale: the proposal changes while Ana reads it"
  reset
  write "$CLAIM" by-risk; refund_card || return 0
  local read=$CARD
  note "Ana reads version 1. Meanwhile:"
  decide ben "$read" "$(edit 160 "Imogen rang: only her mother is coming.")"
  note "Ana says yes to what she read:"
  decide ana "$read" "$APPROVE"
  settled; open_card
  [[ -n $CARD ]] || { note "no card is open any more"; finish; show "$RUN"; return; }
  note "so she reads the card again:"
  show_card "$CARD"
  decide ana "$CARD" "$APPROVE"
  finish; show "$RUN"
}

step_two() {
  say "two: Ana approves £192 and Ben changes it to £64, in the same moment"
  reset
  write "$CLAIM" by-risk; refund_card || return 0
  local a b
  decide ana "$CARD" "$APPROVE" & a=$!
  decide ben "$CARD" "$(edit 64 "$TWO_SEATS")" & b=$!
  wait "$a" "$b"
  finish; show "$RUN"
}

step_no() {
  say "no: a request that touches 212 people"
  reset
  write "$FAVOUR" by-risk; settled
  open_card
  if [[ -n $CARD ]]; then
    show_card "$CARD"
    decide ana "$CARD" "$(reject "We don't write to the whole audience for one customer. They can ask at the box office on the day.")"
  else
    note "the agent proposed nothing that needs a person"
  fi
  finish; show "$RUN"
}

step_silence() {
  say "silence: nobody answers, for 5 seconds here and 8 hours otherwise"
  reset
  write "$CLAIM" by-risk 5; refund_card || return 0
  local late=$CARD
  while settled; [[ $STATUS == WAITING ]]; do sleep 0.5; done
  show "$RUN"
  note "Ana, too late:"
  decide ana "$late" "$APPROVE"
  order
}

step_crash() {
  say "crash: the app dies while the card waits"
  reset
  write "$CLAIM" by-risk; refund_card || return 0
  local before=$CARD
  stop_app -9
  note "killed with kill -9; starting it again"
  start_app
  open_card
  [[ $CARD == "$before" ]] && note "the same card, word for word" || { note "the card is now:"; show_card "$CARD"; }
  decide ben "$before" "$(edit 64 "$TWO_SEATS")"
  finish; show "$RUN"
}

step_report() {
  say "report: a written shift of 24 proposals, under each policy. No model and no person took part"
  get /report | jq -r -f "$MODULE/report.jq" \
    | awk -F'|' 'NF > 1 { printf "%-42s", $1; for (i = 2; i <= NF; i++) printf "%-10s", $i; print ""; next } { print }' \
    | fold -s -w 110 | indent
}

step_down() {
  say "down: stop the app and its containers (the data stays: docker compose down -v removes it)"
  stop_app
  compose down 2>&1 | tail -1 | indent
}

[[ $# -gt 0 ]] || set -- up unasked flood ask edit stale two no silence crash report
for step in "$@"; do "step_$step"; done
