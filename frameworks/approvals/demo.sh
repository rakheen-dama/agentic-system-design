#!/usr/bin/env bash
# A refund that a person has to approve, end to end, against a real model. It is also the outline of a video:
# the manager said yes, and the customer was refunded twice.
#
#   ollama serve                                       # native on macOS (CLAUDE.md); in another terminal:
#   ollama pull qwen3.5:4b
#   frameworks/approvals/demo.sh                       # every step, in order
#   frameworks/approvals/demo.sh up page               # or name the steps: each works alone after up
#   frameworks/approvals/demo.sh down                  # stops the app; never run by default
#
# `up` always builds this checkout's code and starts it from a copy of its jar; the log is in build/demo/app.log.
# The orders, letters and cards are in data/, and stay there after `down`. Each step starts with a fresh order.
# A small model doesn't always answer the same: each step prints what happened.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8138
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
DEMO=$MODULE/build/demo
REPLY=$DEMO/reply.json
ALL_STEPS="up page ours by-hand restart"
LETTER="Hi, two of our six have gone down with flu and can't come on Saturday. Could you refund their two seats, please? Imogen Hale"
mkdir -p "$DEMO"

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '%s\n' "$*" | fold -s -w 100 | sed 's/^/   /'; }
# The model's words, or the customer's, are in some of these lines: they can't steer the terminal, and a line that goes
# on is indented, so that it doesn't look like one of ours.
PLAIN='gsub("[\\p{Cc}\\p{Cf}]"; "?")'
show() {
  local line
  jq -r "($1) | $PLAIN" "$REPLY" | while IFS= read -r line; do
    printf '%s\n' "$line" | fold -s -w 98 | sed -e '1s/^/   | /' -e '2,$s/^/   |   /'
  done
}

post() { # path body: the answer is in $REPLY
  local code
  code=$(curl -sS -o "$REPLY" -w '%{http_code}' -X POST "$BASE$1" -H 'content-type: application/json' -d "$2")
  [[ $code == 200 ]] || { note "The app says $code: $(jq -r "(.detail // .error // tojson) | $PLAIN" "$REPLY")"; return 1; }
}

cost='"\(.used.calls) model call(s), \(.used.ms / 100 | round / 10) s, tokens read \(.used.tokensRead), written \(.used.tokensWritten)"'
order='"\(.order.id), \(.order.customer), \(.order.seats) seats, paid £\(.order.paid), refunded so far £\(.order.refunded)"'

ask() { # form: Imogen's letter comes in, and a person reads the card. Sets CARD and READ
  post /reset '{}'
  note "Imogen writes: \"$LETTER\""
  post /letters "$(jq -n --arg f "$1" --arg m "$LETTER" '{form: $f, message: $m}')"
  show ".money, $cost, (.stopped // empty | \"stopped: \" + .)"
  CARD=$(jq -r '.card // empty' "$REPLY")
  if [[ -z $CARD ]]; then
    show '"DRAFT, unchecked: \(.draft | tojson)"'
    note "No card this time: run it again."
    exit 1
  fi
  read_card
}

read_card() {
  curl -sS "$BASE/cards" | jq --arg c "$CARD" '.[] | select(.card == $c)' >"$REPLY"
  echo; note "The manager reads the card. Two seats, £64:"
  # The letter last, alone and with its line breaks escaped, so that it can't look like a card.
  show "\"card:   \(.asks)\", \"order:  \" + $order + \", version \(.order.version)\", \"letter: \(.letter | tojson)\""
  READ=$(jq .order.version "$REPLY")
}

yes() { post "/cards/$CARD" "{\"yes\": true, \"read\": $READ}"; }

answer() { # what came of the yes: the till's words, or with the page's form the model's
  show "(if .draft then \"DRAFT, unchecked: \(.draft | tojson)\" else \"money: \(.result // \"nothing was paid\")\" end),
    \"refunded: £\(.order.refunded)\", (.stopped // empty | \"stopped: \" + .), $cost"
}

late_yes() { # form
  ask "$1"
  echo; note "The card waits. Meanwhile a colleague at the counter refunds the two seats:"
  post /counter '{"pounds": 64}'
  show '"refunded: £\(.refunded)"'
  echo; note "Then the manager clicks yes:"
  yes
  answer
}

our_app() { # the pid of the app that an earlier `up` of this checkout started, if it still runs
  local pid; pid=$(cat "$DEMO/app.pid" 2>/dev/null) || return 1
  # Pids are reused, and other checkouts run this demo too: only this one's jar will do. -ww: never cut the path.
  [[ $(ps -ww -p "$pid" -o command=) == *" -jar $DEMO/app.jar" ]] && echo "$pid"
}

stop_app() { # [signal]: ours, and no other
  local pid
  if pid=$(our_app); then
    kill "-${1:-TERM}" "$pid"
    local deadline=$((SECONDS + 35)) # Spring gives running requests 30 s to finish
    while kill -0 "$pid" 2>/dev/null; do
      if ((SECONDS >= deadline)); then note "The app doesn't stop by itself: killing it."; kill -9 "$pid" || true; break; fi
      sleep 0.2
    done
  fi
  rm -f "$DEMO/app.pid"
}

start_app() {
  (cd "$MODULE" # the database is in its data/
   OLLAMA_BASE_URL=$OLLAMA OLLAMA_MODEL=$MODEL nohup "$(cat "$DEMO/java")" -jar "$DEMO/app.jar" \
     >>"$DEMO/app.log" 2>&1 </dev/null &
   echo $! >"$DEMO/app.pid")
  local deadline=$((SECONDS + 60))
  until curl -s -m 2 -o /dev/null "$BASE"; do
    if ((SECONDS >= deadline)) || ! kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null; then
      note "The app didn't start. The end of its log, build/demo/app.log:"
      tail -15 "$DEMO/app.log" | sed 's/^/   | /'
      stop_app
      exit 1
    fi
    sleep 0.5
  done
}

command -v jq >/dev/null || { note "This demo needs jq: brew install jq"; exit 1; }

step_up() { # always builds and starts the code in this checkout: numbers from an older jar would be wrong
  say "up: build and start the app"
  stop_app
  local version; version=$(curl -sf -m 5 "$OLLAMA/api/version" | jq -r .version) \
    || { note "Ollama doesn't answer. Start it in another terminal: ollama serve${OLLAMA_BASE_URL:+. Or is OLLAMA_BASE_URL wrong?}"; exit 1; }
  curl -sf -m 5 -o /dev/null "$OLLAMA/api/show" -d "$(jq -n --arg m "$MODEL" '{model: $m}')" \
    || { note "Ollama doesn't have $MODEL yet: ollama pull $MODEL"; exit 1; }
  if curl -s -m 5 -o /dev/null "$BASE" || [[ $? != 7 ]]; then # 7: nobody listens there
    note "Something else already answers on $BASE: stop it first."
    exit 1
  fi
  (cd "$ROOT" && ./gradlew -q :frameworks:approvals:bootJar :frameworks:approvals:printJavaLauncher) >"$DEMO/java"
  cp "$MODULE/build/libs/approvals.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  : >"$DEMO/app.log"
  start_app
  note "$BASE, with $MODEL on Ollama $version"
}

step_page() {
  say "page: the form in LangChain4j's documentation"
  late_yes page
}

step_ours() {
  say "ours: the same form, and a yes counts for the order that was read"
  late_yes ours
}

step_by-hand() {
  say "by-hand: no approval of the framework; the tool writes a card, and the click pays it"
  late_yes by-hand
}

step_restart() {
  say "restart: the app is killed while the card waits"
  ask ours
  local card=$CARD
  echo; note "kill -9 $(our_app), and the app starts again."
  stop_app KILL
  start_app
  read_card
  echo; note "It is the same card ($card). The manager clicks yes:"
  yes
  answer
  echo; note "And once more:"
  yes || true
}

step_down() {
  say "down: stop the app"
  stop_app
}

# shellcheck disable=SC2086 # the list is meant to be split into words
[[ $# -gt 0 ]] || set -- $ALL_STEPS
for step in "$@"; do
  [[ " $ALL_STEPS down " == *" $step "* ]] || { note "There is no step \"$step\". The steps are: $ALL_STEPS down"; exit 1; }
done
for step in "$@"; do
  if [[ $step != up && $step != down ]] && ! { our_app >/dev/null && curl -s -m 5 -o /dev/null "$BASE"; }; then
    note "This checkout's app isn't running: run demo.sh up first. If something else answers on $BASE, it isn't ours."
    exit 1
  fi
  "step_$step"
done
