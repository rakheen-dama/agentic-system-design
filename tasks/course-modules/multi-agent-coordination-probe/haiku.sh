#!/bin/bash
# The probe on Claude Haiku 5.5: ANTHROPIC_API_KEY=... ./haiku.sh   The key goes to this command only and is never printed.
# Stops before a call that could take the sum over $0.15 (raw/haiku-spent.txt). Every reply is saved by its request (raw/haiku-replies.jsonl): a second start asks only what is missing.
# UNTIL=team stops before the versions that write to the sheet; start it again without it to carry on.
cd "$(dirname "$0")" && [ -n "$ANTHROPIC_API_KEY" ] || { echo "needs ANTHROPIC_API_KEY"; exit 1; }
unset ANT_API_KEY; export PROBE_MODEL=haiku SECONDS_MAX=100000; OUT="${HAIKU_OUT:-raw}"
p() { /opt/homebrew/bin/python3 -B "$@" || { echo "spent: \$$(cat "$OUT/haiku-spent.txt")"; exit 1; }; }
t() { env -u ANTHROPIC_API_KEY /opt/homebrew/bin/python3 -B tab.py "$@"; }
p run.py film.json "$OUT/haiku-film.jsonl" plain reader
p again.py "$OUT/haiku-again.jsonl"
p run.py order.json "$OUT/haiku-order.jsonl" reader
p run.py fresh.json "$OUT/haiku-fresh.jsonl" reader plain
if [ "$UNTIL" != team ]; then
  p run.py film.json "$OUT/haiku-film.jsonl" team
  p run.py order.json "$OUT/haiku-order.jsonl" team
  p run.py fresh.json "$OUT/haiku-fresh.jsonl" team relay single
fi
echo "spent: \$$(cat "$OUT/haiku-spent.txt")"
for f in film order fresh; do echo "$f"; t "$OUT/haiku-$f.jsonl"; done
