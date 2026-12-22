# One line per event of a run's trace (GET /runs/{id}), then what the run used. Used by demo.sh.
def call: "\(.purpose) call: \(.inputTokens) in (\(.cachedInputTokens) cached), \(.outputTokens) out, \(.latencyMs) ms";

def event:
  if .kind == "TASK" then "TASK \(.data.request)  checks=\(.data.checks)"
  elif .kind == "LOOK" then "LOOK \(.data.url)  \(.data.page)  \(.data.elements | length) elements"
    + (if (.data.refused | length) > 0 then "  wall refused \(.data.refused | join(", "))" else "" end)
  elif .kind == "PRESS" then "PRESS \(.data.number) \(.data.verdict)"
    + (if .data.guarded then "" else " (unguarded)" end) + (if .data.detail != "" then ": \(.data.detail)" else "" end)
  elif .kind == "HOLD" then "HOLD card for [\(.data.number)] \(.data.row)"
  elif .kind == "DECISION" then "DECISION \(if .data.approve then "approved" else "declined" end)"
  elif .kind == "PROOF" then "PROOF fresh look \(.data.look // "-"): \(if .data.error then .data.error elif .data.changed then "this row changed" else "not changed" end)"
  elif .kind == "REPLY" then "REPLY \(.data.kind)"
  elif .data.outcome == "OK" then .data | call
  else "\(.data.purpose) call: \(.data.outcome) \(.data.limit // .data.error)" end;

(.trace[] | "trace:   " + event),
"run:     \(.totals.calls) model calls, $\(.totals.costUsd * 1e6 | round / 1e6)"
