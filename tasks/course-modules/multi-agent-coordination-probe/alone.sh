#!/bin/bash
# alone.sh out.jsonl version... : the filmed letter, each wording and version by itself, on a model server of our own that was just started and has an empty cache.
# Exit 3: time is up, start me again (loop.sh does).
cd "$(dirname "$0")" || exit 1
OUT=$1; shift; PORT=11511
for v in "$@"; do for id in F1 F2 F3 F4; do
  grep -q "\"case\": \"$id\", \"version\": \"$v\"" "$OUT" 2>/dev/null && continue
  ((SECONDS > 110)) && exit 3
  T=$(mktemp -d); OLLAMA_HOST=127.0.0.1:$PORT OLLAMA_KV_CACHE_DIR=$T/cache ollama serve >"$T/log" 2>&1 & S=$!
  for i in $(seq 50); do curl -s -o /dev/null "http://127.0.0.1:$PORT/api/version" && break; sleep .2; done
  /opt/homebrew/bin/python3 -c "import json,sys; json.dump([c for c in json.load(open('film.json')) if c['id']==sys.argv[1]], open(sys.argv[2],'w'))" "$id" "$T/one.json"
  OLLAMA_URL=http://127.0.0.1:$PORT /opt/homebrew/bin/python3 -B run.py "$T/one.json" "$OUT" "$v"; R=$?
  kill $S; wait $S 2>/dev/null; rm -rf "$T"; [ $R -eq 0 ] || exit $R
done; done
