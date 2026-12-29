#!/bin/bash
# The same probe on Claude Haiku 5.5. Needs ANT_API_KEY in its environment, for this command only; never prints it.
# Stops at $0.09 in all (haiku-spent.txt), saves every answer as it comes (out2-haiku.jsonl), and carries on where it stopped.
cd "$(dirname "$0")" && [ -n "$ANT_API_KEY" ] || { echo "no ANT_API_KEY"; exit 1; }
export PROBE_MODEL=haiku
for run in 1 2; do for v in module rival; do for set in G S F; do python3 probe2.py $v $set || exit 1; done; done; done
python3 probe2.py plain G D1 D3 && python3 probe2.py plain S S1 S5 S8 S18
python3 plainw2.py 0 1 2 3
python3 table.py out2-haiku.jsonl; cat haiku-spent.txt
