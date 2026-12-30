package com.agenticsystemdesign.workflows.parallel;

import com.agenticsystemdesign.workflows.Gate;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;

/** What became of one section: read, or missing with the reason. */
public sealed interface SectionResult {

    record Read(@JsonProperty(required = true) List<Finding> findings) implements SectionResult { }

    record Missing(String why) implements SectionResult { }

    record Finding(@JsonProperty(required = true) String clause,
                   @JsonProperty(required = true) String problem,
                   @JsonProperty(required = true) Severity severity) { }

    enum Severity { HIGH, MEDIUM, LOW }

    /** "I couldn't read it" is no empty list: every finding has to name a clause of this section. */
    final class ReviewGate extends Gate<Read> {

        @Override
        protected Verdict<Read> read(String reply, Map<String, Object> inputs) {
            List<String> clauses = ((Section) inputs.get("section")).clauses();
            return json(reply, Read.class)
                    .filter(read -> read.findings().stream().allMatch(f -> clauses.contains(f.clause())))
                    .<Verdict<Read>>map(Verdict.Pass::new)
                    .orElse(new Verdict.Stop<>("its answer can't be used"));
        }
    }
}
