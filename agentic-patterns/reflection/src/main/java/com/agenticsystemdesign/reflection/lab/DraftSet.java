package com.agenticsystemdesign.reflection.lab;

import com.agenticsystemdesign.reflection.brief.Briefs;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The hand-labelled drafts in {@code drafts.yaml}: six wrong in a known way, six good. */
@Component
public class DraftSet {

    /**
     * @param brief    the id of its brief
     * @param violates the one fault it has: UNCONFIRMED_AS_KNOWN for the code checks to find, or a criterion of the
     *                 critic; null when it is good
     */
    public record Draft(String id, String brief, String violates, String text) { }

    private final List<Draft> drafts = Briefs.load("drafts.yaml", Draft[].class);

    public List<Draft> all() {
        return drafts;
    }

    public Optional<Draft> find(String id) {
        return drafts.stream().filter(d -> d.id().equals(id)).findFirst();
    }
}
