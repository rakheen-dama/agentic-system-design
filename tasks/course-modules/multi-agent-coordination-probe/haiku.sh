#!/bin/bash
# The probe on Claude Haiku 5.5. Needs only ANT_API_KEY in its environment and never prints it. Saves every case as it comes (raw/haiku-*.jsonl),
# carries on where it stopped, and stops for good at $0.15 in all (haiku-spent.txt).
cd "$(dirname "$0")" && [ -n "$ANT_API_KEY" ] || { echo "needs ANT_API_KEY"; exit 1; }
unset ANTHROPIC_API_KEY; export PROBE_MODEL=haiku SECONDS_MAX=100000
p() { /opt/homebrew/bin/python3 -B "$@" || exit 1; }
export DESIGN=final
p run.py film.json raw/haiku-film.jsonl plain board turns reader single
p run.py fresh.json raw/haiku-fresh.jsonl reader board single turns plain
p change.py raw/haiku-change.jsonl
echo "spent: $(cat haiku-spent.txt)"
