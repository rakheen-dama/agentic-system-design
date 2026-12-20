# One line per turn of a GoalReport (POST /runs), then how it ended. Used by demo.sh.
def gaps: if . == 1 then "1 gap" else "\(.) gaps" end;
def part(name): if . == [] then "" else "  | \(name) \(join(", "))" end;

def turn:
  (.interventions | index("UNDO_TURN")) as $undone
  | "turn \(.turn): \(.gaps | gaps)"
    + (if .brokenPromises != [] and $undone == null then ", promise broken: \(.brokenPromises | join(", "))" else "" end)
    + "  | \((.changes + .notes) | join(", ") | if . == "" then "-" else . end)"
    + (.closed | part("closed")) + (.opened | part("opened")),
    (.claim // empty | "        agent: \"\(gsub("\\s+"; " ") | .[0:200])\""),
    (if $undone then "        -> UNDO_TURN: it broke the promise on \(.brokenPromises | join(", "))" else empty end),
    (.interventions[] | select(. != "GO_ON" and . != "UNDO_TURN")
      | "        -> " + if . == "REFUSE_CLAIM" then "REFUSE_CLAIM: claimed too early, refused" else . end);

"start:  \(.startGaps | gaps)",
(.turns[] | turn),
"\(.outcome) after \(.turns | length) turns, \(.modelCalls) model calls, $\(.costUsd * 1e6 | round / 1e6)"
  + (if .outcome == "CLAIMED" then "" else ": \(.why)" end),
"the probe, on the returned rota: "
  + (if .gaps == [] and .brokenPromises == [] then "nothing wrong" else .gaps | length | gaps end),
(.gaps[] | "  - " + .),
(.brokenPromises[] | "  - the promise on \(.) is broken")
