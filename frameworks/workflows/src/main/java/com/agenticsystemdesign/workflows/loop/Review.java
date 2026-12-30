package com.agenticsystemdesign.workflows.loop;

import com.agenticsystemdesign.workflows.Gate;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** The critic's answer: for each of two rules the words that come closest to breaking it, and a verdict. */
public record Review(@JsonProperty(required = true) Answer overpromised,
                     @JsonProperty(required = true) Answer contradicted) {

    public enum Says { OK, VIOLATED }

    public record Answer(@JsonProperty(required = true) String quote,
                         @JsonProperty(required = true) String why,
                         @JsonProperty(required = true) Says verdict) {

        private boolean accuses() {
            return verdict == Says.VIOLATED;
        }

        private boolean accuses(String draft) {
            return accuses() && !words(quote).isEmpty() && words(draft).contains(words(quote));
        }

        private static String words(String text) {
            return text.toLowerCase(Locale.UK).replaceAll("\\W+", " ").strip();
        }
    }

    private boolean approves() {
        return !overpromised.accuses() && !contradicted.accuses();
    }

    /** What the reviser has to mend. An accusation without a quote isn't here. */
    List<String> open(String draft) {
        return Stream.of(
                overpromised.accuses(draft) ? "\"" + overpromised.quote()
                        + "\" promises more than the COMMITMENT facts allow. Correct it." : "",
                contradicted.accuses(draft) ? "\"" + contradicted.quote()
                        + "\" says something that a CONFIRMED fact rules out. Correct it." : "")
                .filter(line -> !line.isEmpty()).toList();
    }

    /** Either no accusation at all, or at least one that quotes the draft. */
    static final class ReviewGate extends Gate<Review> {

        @Override
        protected Verdict<Review> read(String reply, Map<String, Object> inputs) {
            String draft = (String) inputs.get("draft");
            Optional<Review> review = json(reply, Review.class);
            if (review.isEmpty()) {
                return new Verdict.Repair<>("The answer isn't the JSON that was asked for.");
            }
            if (!review.get().approves() && review.get().open(draft).isEmpty()) {
                return new Verdict.Repair<>("An accusation has to quote the notice, word for word.");
            }
            return new Verdict.Pass<>(review.get());
        }
    }
}
