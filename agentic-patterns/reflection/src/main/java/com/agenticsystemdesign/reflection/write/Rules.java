package com.agenticsystemdesign.reflection.write;

import com.agenticsystemdesign.reflection.brief.Fact;
import com.agenticsystemdesign.reflection.check.CodeChecks;
import com.agenticsystemdesign.reflection.critic.Criterion;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The rules of a notice, as the writer and the reviser read them. They are all of them, the critic's included: a loop
 * that beats a writer who was never told the rules would prove nothing.
 */
final class Rules {

    private Rules() { }

    static String of(List<Fact> facts) {
        String details = facts.stream().flatMap(f -> f.mustAppear().stream()).map(detail -> '"' + detail + '"')
                .collect(Collectors.joining(", "));
        return String.join("\n",
                "Rules:",
                "- Include each of these exactly as written: " + details + ".",
                "- Use no number, date or time that is not in a CONFIRMED or COMMITMENT fact.",
                "- Use at most " + CodeChecks.MAX_WORDS + " words.",
                "- An UNCONFIRMED fact may be left out, or described as not confirmed. Never state it as known.",
                "- " + Criterion.OVERPROMISED.rule(),
                "- " + Criterion.CONTRADICTED.rule());
    }
}
