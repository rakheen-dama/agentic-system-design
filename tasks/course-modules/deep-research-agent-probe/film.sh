#!/bin/bash
# film.sh <out.jsonl> <script.py> <case or -> <version...> : four wordings, each alone on a model server of our own that was just started with an empty cache. Exit 3: time is up, start me again (loop.sh does).
cd "$(dirname "$0")" || exit 1
OUT=$1; SCRIPT=$2; CASE=$3; shift 3; PORT=11512
for v in "$@"; do for q in 0 1 2 3; do
  if [ "$CASE" = - ]; then KEY="\"version\": \"$v\", \"q\": $q,"; else KEY="\"version\": \"$v\", \"case\": \"$CASE\", \"q\": $q,"; fi
  grep -q "$KEY" "$OUT" 2>/dev/null && continue
  ((SECONDS > 100)) && exit 3
  T=$(mktemp -d); OLLAMA_HOST=127.0.0.1:$PORT OLLAMA_KV_CACHE_DIR=$T/cache ollama serve >"$T/log" 2>&1 & S=$!
  for i in $(seq 50); do curl -s -o /dev/null "http://127.0.0.1:$PORT/api/version" && break; sleep .2; done
  OLLAMA_URL=http://127.0.0.1:$PORT ONLY=$CASE WORDING=$q WORDINGS=4 SECONDS_MAX=1000 python3 -B "$SCRIPT" "$OUT" "$v"; R=$?
  kill $S; wait $S 2>/dev/null; rm -rf "$T"; [ $R -eq 0 ] || exit $R
done; done
