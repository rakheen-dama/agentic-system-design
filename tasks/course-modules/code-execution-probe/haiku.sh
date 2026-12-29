#!/bin/bash
# The second probe on Claude Haiku 5.5. Needs only ANT_API_KEY in its environment, never prints it, and needs Docker, Java and h2.jar beside it.
# Saves every answer as it comes (out/haiku-*.jsonl), carries on where it stopped, and stops for good at $0.15 in all (haiku-spent.txt).
cd "$(dirname "$0")" && [ -n "$ANT_API_KEY" ] && [ -f h2.jar ] || { echo "needs ANT_API_KEY and h2.jar"; exit 1; }
unset ANTHROPIC_API_KEY; export PROBE_MODEL=haiku SECONDS_MAX=100000
p() { /opt/homebrew/bin/python3 -B probe.py "$@" || exit 1; }
p new module,sql
p film module,sql
p film plain O1 O2 O3 O4 B1 B2 B3 B4
p new sqltool,filter
p new plain
MONTH=2 /opt/homebrew/bin/python3 -B month2.py haiku && /opt/homebrew/bin/python3 -B blind.py haiku second-haiku && mkdir -p blind2 && cp out/answers-second-haiku.json blind2/
echo "spent: $(cat haiku-spent.txt)"
