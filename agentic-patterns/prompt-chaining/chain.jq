# A chain's report (GET /chains/{id}), step by step. Used by demo.sh.
def facts: (fromjson? // {}) | "\(.maker), \(.made_year)";

(.steps[] | .name as $step
  | if .reused then "\($step): reused, no call. It passed before, for the same request"
        + (if .repaired then ", after a repair" else "" end)
    elif .attempts == [] then "\($step): not asked"
    else .attempts | to_entries[]
      | "\($step), try \(.key + 1): " + (if $step == "FACTS" then (.value.reply | facts) + " -> " else "" end)
          + (if .value.problems == [] then "passed" else "REFUSED" end),
        (.value.problems[] | "    " + .)
    end),
(if .status == "DONE" then "DONE"
 elif .problems == (.steps[-1].attempts[-1].problems // []) then "STOPPED at \(.stoppedAt): no texts"
 else "\(.status) at \(.stoppedAt): no texts, because \(.problems | join("; "))" end)
