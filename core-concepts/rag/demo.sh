#!/usr/bin/env bash
# The rag demo, end to end, against a real model. It is also the video's outline.
#
#   ollama serve &  ollama pull qwen3.5:4b                 # the model, native on macOS (not in Docker)
#   ./gradlew :core-concepts:rag:downloadReranker          # the cross-encoder (91 MB, pinned, checked), once
#   core-concepts/rag/demo.sh                              # every step, in order
#   core-concepts/rag/demo.sh up ask freshness             # or name the steps
#
# Steps: up chunking context hybrid followup rerank ask freshness permissions investigate trace eval
#        (and `down`, never run by default: it stops the app and deletes the compose project's volume).
# The script starts the app from its jar if nothing answers on http://127.0.0.1:8086 (log: build/demo/app.log).
# `freshness` and `permissions` change the wiki and the directory; `down` then `up` starts clean.
# A small model is not deterministic: each step prints what the pipeline put in front of the model, and what the
# model did with it.
set -euo pipefail

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8086
DEMO=$MODULE/build/demo
RERANKER=${RAG_RERANKER_DIR:-$HOME/.cache/agentic-system-design/models/ms-marco-MiniLM-L6-v2/233902d25c440f23af6f7d6e94d2946bac0bee0a}
mkdir -p "$DEMO"

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }

# ── HTTP, as a person: every request names who is asking ─────────────────────────────────────────────────────────
get()  { curl -sS --fail-with-body -H "X-User: ${AS:-ana}" "$BASE$1"; }
send() { # METHOD path [json]
  curl -sS --fail-with-body -X "$1" -H "X-User: ${AS:-ana}" -H 'content-type: application/json' "$BASE$2" \
    -d "${3:-{\}}"
}
post() { send POST "$@"; }
search() { # question [options-json]
  post /search "$(jq -nc --arg q "$1" --argjson o "${2:-{\}}" '{question: $q, options: $o}')"
}
ask() { # question [conversationId]
  post /ask "$(jq -nc --arg q "$1" --arg c "${2:-}" '{question: $q} + (if $c == "" then {} else {conversationId: $c} end)')"
}
rank_of() { # doc -> "rank N" in the final ranking, or "not found"
  jq -r --arg d "$1" '[.ranking[].docId] | index($d) | if . == null then "not found" else "rank \(. + 1)" end'
}
passages() { jq -r '.passages[] | "\(.label)  \(.docId)  (\(.heading), \(.tokens) tokens)"' | indent; }
status_of() { get /ingest/status | jq -c --arg d "$1" '.[] | select(.docId == $d)'; }
wait_indexed() { # doc revision -> waits until the index serves that revision (or forgets a retired doc)
  for _ in $(seq 1 120); do
    [[ $(status_of "$1" | jq -r '.indexedRevision') == "$2" ]] && return 0
    sleep 1
  done
  echo "the index never reached $1 at revision $2" >&2; return 1
}

# ── Steps ─────────────────────────────────────────────────────────────────────────────────────────────────────────
step_up() {
  say "up: the app, its own compose project (ParadeDB), the corpus indexed by the offline pipeline"
  if ! curl -s -o /dev/null "$BASE/wiki/docs"; then
    # The app runs from its jar, not bootRun: a running Gradle build would block every other build of the project.
    # The jar doesn't carry Spring Boot's compose support (developmentOnly), so the script starts ParadeDB itself.
    docker compose -f "$MODULE/compose.yaml" up -d --wait 2>&1 | tail -1 | indent
    (cd "$ROOT" && ./gradlew -q :core-concepts:rag:bootJar)
    local java; java=$(cd "$ROOT" && ./gradlew -q :core-concepts:rag:printJavaLauncher | tail -1)
    local jar; jar=$(ls "$MODULE"/build/libs/*.jar | grep -v -- '-plain' | head -1)
    note "starting $(basename "$jar") (model ${OLLAMA_MODEL:-qwen3.5:4b} on Ollama, log build/demo/app.log)"
    # cd first, then background only the JVM: `cd && java &` would background the whole list, and $! would be a
    # bash subshell that `down` kills while the JVM keeps running.
    (cd "$MODULE" || exit 1
     nohup "$java" -Drag.reranker.model-dir="$RERANKER" -jar "$jar" >"$DEMO/app.log" 2>&1 </dev/null &
     echo $! >"$DEMO/app.pid")
    for _ in $(seq 1 300); do grep -qE 'seeded:|APPLICATION FAILED' "$DEMO/app.log" 2>/dev/null && break; sleep 1; done
    grep -q 'seeded:' "$DEMO/app.log" || { echo "the app didn't start; see $DEMO/app.log" >&2; exit 1; }
    grep -E 'purpose=contextualize|seeded:' "$DEMO/app.log" | sed -E 's/.*(run=[^ ]+).*(in=[0-9]+ cached=[0-9]+ out=[0-9]+).*/\1 \2/;s/.*(seeded:.*)/\1/' | indent
  fi
  get /ingest/status | jq -r '"\(length) documents, \(map(select(.buildId != null)) | length) live, "
    + "\(map(.structuredChunks) | add) structured chunks, \(map(.fixedChunks) | add) fixed windows"' | indent
}

step_chunking() {
  say "chunking: a fixed window carries the --skip-drain retry without its warning; a parent section keeps both"
  local q="roll back ledger deploy"
  for scheme in fixed structured; do
    local r; r=$(AS=sam search "$q" "{\"scheme\":\"$scheme\"}")
    note "$scheme:"; echo "$r" | passages
    echo "$r" | jq -r '"retry with --skip-drain in the prompt: \(any(.passages[].text; contains("run it again with")))"
      + ", migration warning in the prompt: \(any(.passages[].text; contains("while a schema migration is pending")))"' | indent
  done
}

step_context() {
  say "context: a chunk cut from its document loses its subject; title, heading and a context sentence restore it"
  note "keyword search for \"ledger\": which of the two chunks below can it match at all?"
  note "  (the runbook's Exceptions section and Postmortem 2291's timeline never say \"ledger\")"
  for e in none headings context; do
    note "matching $(printf '%-9s' "$e"): $(search ledger "{\"vector\":false,\"rerank\":false,\"enrichment\":\"$e\",\"candidates\":200}" |
      jq -r '[.keyword[] | "\(.docId) > \(.heading)"] | map(select(test("ledger-rollback.*Exceptions|pm-2291.*Timeline"))
             | sub(" > .* > "; " > ")) | if length == 0 then "neither" else join(", ") end')"
  done
  docker exec asd-rag-postgres-1 psql -U rag -d rag -Atq -c "SET client_min_messages = error;
    SELECT 'the timeline''s context sentence: ' || c.context FROM chunks c JOIN documents d ON d.build_id = c.build_id
    WHERE c.doc_id = 'pm-2291' AND c.scheme = 'structured' AND c.heading LIKE '%Timeline'" | fold -s -w 110 | indent
}

step_hybrid() {
  say "hybrid: plain words need vectors, a bare identifier needs BM25; RRF keeps both, the reranker finishes"
  hybrid_ranks "How do I revert a broken ledger release?" ledger-rollback "(the runbook says 'roll back', never 'revert')"
  hybrid_ranks "What did we learn from 1902?" pm-1902 "(an incident number means nothing to an embedding)"
}

hybrid_ranks() { # question doc why
  note "\"$1\"  $3"
  local line=""
  for mode in '{"keyword":true,"vector":false,"rerank":false}' '{"keyword":false,"vector":true,"rerank":false}' \
              '{"keyword":true,"vector":true,"rerank":false}' '{"keyword":true,"vector":true,"rerank":true}'; do
    local name; name=$(jq -r 'if .rerank then "hybrid+rerank" elif .keyword and .vector then "hybrid (RRF)"
                              elif .keyword then "keyword" else "vector" end' <<<"$mode")
    line+="$name $(search "$1" "$mode" | rank_of "$2" | sed 's/rank //')   "
  done
  note "  $2: $line"
}

step_followup() {
  say "followup: 'What if a migration is pending?' means nothing on its own; the rewrite makes it a search"
  local body
  body=$(jq -nc '{question: "What if a migration is pending?", history: [
    {role: "user", text: "How do I roll back the ledger service?"},
    {role: "assistant", text: "Check the live release with shipctl status, check the deploy log for a running schema migration, then run shipctl rollback --service ledger --to <tag>."}]}')
  for rewrite in false true; do
    local r; r=$(post /search "$(jq -c --argjson w $rewrite '. + {options: {rewrite: $w}}' <<<"$body")")
    note "rewrite $rewrite: searched \"$(jq -r .searchText <<<"$r")\""
    echo "$r" | passages
  done
}

step_rerank() {
  say "rerank: fusion ranks a postmortem story above the procedure; the cross-encoder reads each one next to the question"
  local q="ledger rollback health checks still red, what now?"
  for rerank in false true; do
    note "rerank $rerank, top 2:"
    search "$q" "{\"rerank\":$rerank,\"topK\":2}" | jq -r '.passages[] | "\(.label)  \(.docId)  (\(.heading))"' | indent
  done
  search "$q" '{"topK":5}' | jq -r '.ranking[:6][] | "\(.docId)  keyword \(.keywordRank // "-")  vector \(.vectorRank // "-")  rerank \(.rerankScore | . * 100 | round / 100)"' | indent
}

step_ask() {
  say "ask: the answer, its citations resolved by the server, and the outdated runbook competing for attention"
  local r; r=$(ask "How do I undo a bad ledger deploy?")
  echo "$r" | jq -r .traceId >"$DEMO/last-trace"
  echo "$r" | jq -r '.answer.text' | fold -s -w 110 | indent
  echo "$r" | jq -r '"citations: \([.answer.citations[] | "\(.label) \(.docId)@\(.revision)"] | join(", "))",
    "dropped labels: \(.answer.droppedLabels), unverified quotes: \(.answer.unverifiedQuotes | length)",
    "passages: \([.context.passages[] | .docId] | join(", "))",
    "tokens in \(.totals.inputTokens) out \(.totals.outputTokens), shadow cost $\(.totals.costUsd)"' | indent
}

step_freshness() {
  say "freshness: retire the outdated runbook, edit the current one, replay a webhook"
  send DELETE /wiki/docs/ledger-rollback-legacy >/dev/null
  local rev; rev=$(get /wiki/docs/ledger-rollback-legacy | jq -r .revision)
  wait_indexed ledger-rollback-legacy "$rev"
  note "retired: $(status_of ledger-rollback-legacy | jq -c '{indexedRevision, buildId, structuredChunks, fixedChunks}')"

  local body; body=$(get /wiki/docs/ledger-rollback | jq -r .body)
  body=${body//'shipctl rollback --service ledger --to <tag>'/'shipctl rollback --service ledger --to <tag> --confirm'}
  send PUT /wiki/docs/ledger-rollback "$(jq -nc --arg b "$body" '{body: $b}')" >/dev/null
  rev=$(get /wiki/docs/ledger-rollback | jq -r .revision)
  wait_indexed ledger-rollback "$rev"
  note "edited (rollback now needs --confirm): $(status_of ledger-rollback | jq -c '.lastReport
    | {decision, sourceRevision, buildId, embeddingsComputed, embeddingsReused}')"

  post /ingest/webhook/ledger-rollback >/dev/null; sleep 2
  note "the same webhook again: $(status_of ledger-rollback | jq -c '.lastReport | {decision, buildId}')"
  local r; r=$(ask "How do I undo a bad ledger deploy?")
  echo "$r" | jq -r '.answer.text' | fold -s -w 110 | indent
  echo "$r" | jq -r '"passages: \([.context.passages[] | "\(.docId)@\(.revision)"] | join(", "))"' | indent
}

step_permissions() {
  say "permissions: groups are read when the question is asked; sharing a document needs no reindex"
  local q="How do I roll back a ledger deploy?"
  note "sam, on-call:      ledger-rollback $(AS=sam search "$q" | rank_of ledger-rollback)"
  local before; before=$(status_of ledger-rollback | jq -c '{buildId, structuredChunks}')
  AS=kai send PUT /directory/users/sam/groups '{"groups":["engineering"]}' >/dev/null   # a directory admin
  note "sam, off on-call:  ledger-rollback $(AS=sam search "$q" | rank_of ledger-rollback)   index: $before -> $(status_of ledger-rollback | jq -c '{buildId, structuredChunks}')"
  AS=kai send PUT /directory/users/sam/groups '{"groups":["engineering","ledger-oncall"]}' >/dev/null
  note "lee adding himself to ledger-oncall: HTTP $(curl -s -o /dev/null -w '%{http_code}' -X PUT -H 'X-User: lee' \
    -H 'content-type: application/json' "$BASE/directory/users/lee/groups" -d '{"groups":["engineering","ledger-oncall"]}')"

  q="How do I recover from a stuck schema migration?"
  note "lee before sharing: schema-recovery $(AS=lee search "$q" | rank_of schema-recovery)"
  local build; build=$(status_of schema-recovery | jq -r .buildId)
  send PUT /wiki/docs/schema-recovery/groups '{"groups":["ledger-oncall","engineering"]}' >/dev/null
  wait_indexed schema-recovery "$(get /wiki/docs/schema-recovery | jq -r .revision)"
  note "shared with engineering: $(status_of schema-recovery | jq -c '.lastReport | {decision, buildId}') (build was $build)"
  note "lee after sharing:  schema-recovery $(AS=lee search "$q" | rank_of schema-recovery)"
  send PUT /wiki/docs/schema-recovery/groups '{"groups":["ledger-oncall"]}' >/dev/null   # as it was: the eval expects it
  wait_indexed schema-recovery "$(get /wiki/docs/schema-recovery | jq -r .revision)"
}

step_investigate() {
  say "investigate: the next search depends on what the last one found (progress streamed over SSE)"
  local q='A customer was charged but invoice INV-88412 still shows pending. Why?'
  note "ana (payments on-call):"
  curl -sS -N -X POST -H 'X-User: ana' -H 'content-type: application/json' -H 'accept: text/event-stream' \
    "$BASE/investigations" -d "$(jq -nc --arg q "$q" '{question: $q}')" |
    sed -n 's/^data://p' | jq -r 'if .type then "[\(.elapsedMs / 1000 | floor)s] \(.type): \(.text)"
      else "outcome \(.outcome) after \(.modelTurns) turns, $\(.totals.costUsd)\n\(.answer.text // .stopReason)" end' |
    fold -s -w 110 | indent
  note "lee (not payments on-call), same question:"
  AS=lee post '/investigations?wait=true' "$(jq -nc --arg q "$q" '{question: $q}')" |
    jq -r '(.events[] | select(.type == "refused" or .type == "tool-call") | "\(.type): \(.text)"), "outcome \(.outcome)"' | indent
  note "ana with a step cap of 1 (a request may lower the cap, never raise it):"
  post '/investigations?wait=true' "$(jq -nc --arg q "$q" '{question: $q, maxSteps: 1}')" |
    jq -r '"outcome \(.outcome) after \(.modelTurns) turns: \(.stopReason)"' | indent
}

step_trace() {
  say "trace: where the last answer's time went"
  local id; id=$(cat "$DEMO/last-trace" 2>/dev/null || true)
  [[ -n $id ]] || { note "run the ask step first"; return; }
  get "/traces/$id" | jq -r '.stages[] | "\(.name)\t\(.millis) ms"' | indent
  note "as lee: HTTP $(curl -s -o /dev/null -w '%{http_code}' -H 'X-User: lee' "$BASE/traces/$id")"
}

step_eval() {
  say "eval: which strategies put the evidence in the prompt (real index, real reranker, no model)"
  curl -sS --fail-with-body -X POST -H 'accept: text/markdown' "$BASE/evals/retrieval" | indent
}

step_down() {
  say "down: stop the app, remove the compose project and its volume"
  [[ -f $DEMO/app.pid ]] && kill "$(cat "$DEMO/app.pid")" 2>/dev/null || true
  rm -f "$DEMO/app.pid"
  docker compose -f "$MODULE/compose.yaml" down -v
}

ALL=(up chunking context hybrid followup rerank ask freshness permissions investigate trace eval)
for s in "${@:-${ALL[@]}}"; do "step_$s"; done
