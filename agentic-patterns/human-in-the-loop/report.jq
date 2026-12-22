# The fatigue report (GET /report): how to read it first, then one column per policy. Used by demo.sh.
def row(name; value): [name, (.policies[] | value | tostring)] | join("|");
.howToRead,
"",
([""] + [.policies[].policy] | join("|")),
row("cards, of 24 proposals"; .cards),
row("  needed"; .needed),
row("  needless"; .needless),
row("ran unasked, though a person was needed"; .ranUnaskedThoughNeeded | length),
row("cards before the email to 212 people"; .cardsBeforeTheEmail // "no card"),
"",
(.policies[] | select(.policy == "BY_RISK") | .ranUnaskedThoughNeeded[] | "BY_RISK let this through: " + .)
