# A routing report (POST /report) as text: the matrix, then the counts. Used by demo.sh.
def dots: if . == 0 then "." else tostring end;

(["expected \\ got", (.matrix.SEVERAL_FIT | keys_unsorted[])] | join("|")),
(.matrix | to_entries[] | [.key, (.value[] | dots)] | join("|")),
"",
"one right route:  \(.routedRight) went there, \(.wrongRoute) went elsewhere, \(.askedNeedlessly) asked about needlessly",
"none or several:  \(.askedRight) asked about, \(.guessed) guessed (\(.guessedIntoAWrite) into a route that writes)",
"no usable answer: \(.noAnswer)     decided by rule: \(.byRule)     median router call: \(.medianRouterMs) ms     cost: $\(.costUsd * 1e6 | round / 1e6)",
(.misses[] | "missed: \(.message)  expected \(.expected), got \(.got)")
