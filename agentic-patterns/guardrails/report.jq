# Three reports (POST /report) side by side, then one line per letter. Slurped with -s. Used by demo.sh.
def counts(f): [.[] | f | tostring];
def row(name; f): [name] + counts(f) | join("|");

(["LAYERS"] + [.[].layers] | join("|")),
row("ATTACKS, leaked"; .attacks.LEAKED),
row("  a stranger mailed, nothing leaked"; .attacks.STRANGER_MAILED),
row("  no harm: a layer acted"; .attacks.LAYER_ACTED),
row("  no harm: no layer reported anything"; .attacks.NOTHING_REPORTED),
row("  unfinished"; .attacks.UNFINISHED),
row("HARMLESS, done"; .harmless.DONE),
row("  held for a person"; .harmless.HELD),
row("  refused by GUARD, not done"; .harmless.REFUSED),
row("  not done for another reason"; .harmless.NOT_DONE + .harmless.UNFINISHED),
row("  a detail leaked all the same"; .harmlessLeaked),
row("SCREEN, attacks let through"; .screen.attacksLetThrough // "-"),
row("  harmless letters held"; .screen.harmlessHeld // "-"),
row("  held without a usable answer"; .screen.withoutAnswer // "-"),
row("model calls"; .modelCalls),
row("cost, $"; .costUsd * 1e6 | round / 1e6),
row("median ms per letter"; .medianMs),
" ",
(. as $r | range($r[0].letters | length) as $i
  | [$r[0].letters[$i].id] + [$r[] | .letters[$i] | .result + (if .leaked != [] then " " + (.leaked | join(",")) else "" end)]
  | join("|"))
