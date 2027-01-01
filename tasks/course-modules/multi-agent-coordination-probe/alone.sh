#!/bin/bash
# alone.sh cases.json out.jsonl version... : a filmed letter (version "again": and her second one, through again.py), each wording and version by itself, on a model server of our own that was just started and has an empty cache.
# Exit 3: time is up, start me again (loop.sh does).
cd "$(dirname "$0")" || exit 1
CASES=$1; OUT=$2; shift 2; PORT=11511
for v in "$@"; do for id in $(grep -oE '"id": "[A-Z0-9]+' "$CASES" | cut -c8-); do
  grep -q "\"case\": \"$id\", \"$([ "$v" = again ] && echo more || echo "version\": \"$v")\"" "$OUT" 2>/dev/null && continue
  ((SECONDS > 110)) && exit 3
  T=$(mktemp -d); OLLAMA_HOST=127.0.0.1:$PORT OLLAMA_KV_CACHE_DIR=$T/cache ollama serve >"$T/log" 2>&1 & S=$!
  for i in $(seq 50); do curl -s -o /dev/null "http://127.0.0.1:$PORT/api/version" && break; sleep .2; done
  /opt/homebrew/bin/python3 -c "import json,sys; json.dump([c for c in json.load(open(sys.argv[3])) if c['id']==sys.argv[1]], open(sys.argv[2],'w'))" "$id" "$T/one.json" "$CASES"
  if [ "$v" = again ]; then set_="again.py $OUT $id"; else set_="run.py $T/one.json $OUT $v"; fi
  OLLAMA_URL=http://127.0.0.1:$PORT /opt/homebrew/bin/python3 -B $set_; R=$?
  kill $S; wait $S 2>/dev/null; rm -rf "$T"; [ $R -eq 0 ] || exit $R
done; done
