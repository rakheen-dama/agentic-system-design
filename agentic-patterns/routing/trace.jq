# One line per event of a run's trace (GET /runs/{id}), then what the run used. Used by demo.sh.
def call: "\(.purpose) call: \(.inputTokens) in (\(.cachedInputTokens) cached), \(.outputTokens) out"
  + " (\(.reasoningTokens) reasoning), \(.latencyMs) ms (model \(.modelMs) ms)";

def event:
  if .kind == "ROUTE" and .data.route then "ROUTE -> \(.data.route), by \(.data.by)"
  elif .kind == "ROUTE" then "ROUTE -> ask about \(.data.ask | join(", ")) (\(.data.why))"
  elif .kind == "HANDLE" then "HANDLE \(.data.route), tools offered: \(.data.tools | join(", "))"
  elif .kind == "TOOL" then "TOOL \(.data.name), \(if .data.ok then "ok" else "error" end): \(.data.result | gsub("\n"; "; "))"
  elif .data.outcome == "OK" then .data | call
  else "\(.data.purpose) call: \(.data.outcome) \(.data.limit // .data.error)" end;

(.trace[] | "trace:   " + event),
"run:     \(.totals.calls) model calls, $\(.totals.costUsd * 1e6 | round / 1e6)"
