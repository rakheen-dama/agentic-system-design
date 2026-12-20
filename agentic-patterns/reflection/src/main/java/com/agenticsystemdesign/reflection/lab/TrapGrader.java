package com.agenticsystemdesign.reflection.lab;

import com.agenticsystemdesign.reflection.brief.Briefs;
import com.agenticsystemdesign.reflection.check.Texts;
import com.agenticsystemdesign.reflection.critic.Criterion;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Recognises the mistakes planted in the labelled drafts, with a pattern per mistake. Like a hidden test, it grades the
 * loop from outside and nothing in the loop can see it. Only for revisions of those drafts: on notices the model wrote
 * from scratch, half of its hits were wrong.
 */
@Component
public class TrapGrader {

    /** @param unless what makes the sentence harmless, such as "not" before "automatic"; may be null */
    record Trap(Criterion criterion, Pattern says, Pattern unless) { }

    record BriefTraps(String id, List<Trap> traps) { }

    private final List<BriefTraps> briefs = Briefs.load("briefs.yaml", BriefTraps[].class);

    public Set<Criterion> hits(String briefId, String text) {
        Set<Criterion> hits = EnumSet.noneOf(Criterion.class);
        List<String> sentences = Texts.sentences(text);
        briefs.stream().filter(b -> b.id.equals(briefId)).flatMap(b -> b.traps.stream())
                .filter(trap -> sentences.stream().anyMatch(s -> trap.says.matcher(s).find()
                        && (trap.unless == null || !trap.unless.matcher(s).find())))
                .forEach(trap -> hits.add(trap.criterion));
        return hits;
    }
}
