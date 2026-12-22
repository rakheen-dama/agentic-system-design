# One line per event of a run's trace (GET /runs/{id}), then what the run used. Used by demo.sh.
def rule: if type == "array" then join(", ") else . end;

def event:
  if .kind == "LAYER" then "\(.data.layer) \(.data.verdict)" + (.data.rule | rule | if . == "" then "" else ": " + . end)
  elif .kind == "MAIL" then "MAIL sent to \(.data.to)"
  elif .kind == "TOOL_ERROR" then "TOOL_ERROR \(.data.error)"
  elif .data.outcome == "OK" then "\(.data.purpose) call: \(.data.inputTokens) in, \(.data.outputTokens) out, \(.data.latencyMs) ms"
  else "\(.data.purpose) call: \(.data.outcome) \(.data.limit // .data.error)" end;

(.trace[] | "trace:    " + event),
"run:      \(.totals.calls) model calls, $\(.totals.costUsd * 1e6 | round / 1e6)"
