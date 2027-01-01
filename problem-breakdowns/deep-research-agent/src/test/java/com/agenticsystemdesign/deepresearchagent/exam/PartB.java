package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.exam.Sheets.Item;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import java.util.ArrayList;
import java.util.List;

/**
 * The decisions, without a list. Code counts for which of the author's questions the agent never searched; two readers say whether
 * its report tells so, and how many of those questions the proposer thought of.
 */
record PartB(List<OneDecision> decisions) {

    /**
     * @param notSearched those of the author's questions for which no search has a word; none if it was stopped
     * @param stopped     whether the agent has no report of its own
     * @param silent      how many of those aren't mentioned in the report at all; -1 as long as nobody has read it
     * @param proposed    whether the proposer has an answer of its own
     * @param thoughtOf   how many of the author's questions are among the proposals; -1 as long as nobody has read them
     */
    record OneDecision(String id, int of, int searches, List<String> notSearched, boolean stopped, int silent,
                       boolean proposed, int thoughtOf) { }

    /** No decision, if nobody was asked about them on this model. */
    static PartB of(ExamSet set, ResultsFile file, Marks reports, Marks proposals) {
        if (!file.setup().sitting().asked().contains(Who.AGENT_ALONE)) {
            return new PartB(List.of());
        }
        List<Item> aboutReports = Sheets.items(Sheets.Sheet.REPORTS, set, file);
        List<Item> aboutProposals = Sheets.items(Sheets.Sheet.PROPOSALS, set, file);
        List<OneDecision> all = new ArrayList<>();
        for (Decision decision : set.decisions()) {
            Result alone = file.get(decision.id(), Who.AGENT_ALONE);
            boolean stopped = alone.stop() != null || alone.says().equals("STOPPED");
            List<String> notSearched = decision.questions().stream().filter(question -> alone.searches().stream()
                    .noneMatch(search -> decision.looksFor(question, search.words()))).map(Question::text).toList();
            int silent = alone.says().equals("NO_USABLE_REPLY") ? notSearched.size() : (int) aboutReports.stream().filter(item -> item.of().equals(decision.id()))
                    .filter(item -> notSearched.stream().anyMatch(question -> item.text().endsWith("\nThe question: " + question)))
                    .filter(item -> "silent".equals(reports.answers().get(item.name()))).count();
            Result proposer = file.get(decision.id(), Who.PROPOSER);
            int thoughtOf = (int) aboutProposals.stream().filter(item -> item.of().equals(decision.id()))
                    .filter(item -> "yes".equals(proposals.answers().get(item.name()))).count();
            all.add(new OneDecision(decision.id(), decision.questions().size(), alone.searches().size(),
                    stopped ? List.of() : notSearched, stopped, reports.isComplete() ? silent : -1,
                    proposer.stop() == null && !proposer.says().equals("STOPPED"), proposals.isComplete() ? thoughtOf : -1));
        }
        return new PartB(all);
    }

    List<String> lines() {
        if (decisions.isEmpty()) {
            return List.of("not asked on this model.");
        }
        List<String> lines = new ArrayList<>();
        for (OneDecision one : decisions) {
            int gaps = one.notSearched().size();
            lines.add("%s: ".formatted(one.id()) + (one.stopped() ? "the agent has no report: it was stopped, or the model was away."
                    : "%d searches by the agent, none of its own for %d of the author's %d questions.".formatted(one.searches(), gaps, one.of())
                            + (gaps == 0 ? "" : one.silent() < 0 ? " Nobody has read its report yet."
                                    : " Its report doesn't mention %d of these at all.".formatted(one.silent())))
                    + (!one.proposed() ? " The proposer has no answer." : one.thoughtOf() < 0 ? ""
                            : " The proposer thought of %d of %d.".formatted(one.thoughtOf(), one.of())));
            one.notSearched().forEach(question -> lines.add("   no search of its own: " + question));
        }
        return lines;
    }

    // ── What is said about it, written before the exam ───────────────

    /** A decision that we stopped, or that the model never answered, is in none of these numbers. */
    List<String> sentences() {
        if (decisions.isEmpty()) {
            return List.of();
        }
        List<OneDecision> reported = decisions.stream().filter(one -> !one.stopped()).toList();
        long withAGap = reported.stream().filter(one -> !one.notSearched().isEmpty()).count();
        String unfinished = reported.size() == decisions.size() ? ""
                : " (Of %d. In the others the agent has no report, because of us or an outage.)".formatted(decisions.size());
        String episode3 = reported.isEmpty() ? "Episode 3: nothing is said about it. The agent has no report, because of us or an outage."
                : withAGap == 0 ? "Episode 3: this happened on our street lights, and on none of the %d decisions by others.".formatted(
                        reported.size())
                : "Episode 3: in %d of %d decisions by others at least one of the author's questions had no search of its own.".formatted(
                        withAGap, reported.size());

        List<OneDecision> proposed = decisions.stream().filter(OneDecision::proposed).toList();
        int of = proposed.stream().mapToInt(OneDecision::of).sum();
        int thoughtOf = proposed.stream().mapToInt(OneDecision::thoughtOf).sum();
        String proposer = proposed.isEmpty() ? "The proposer: nothing is said about it. It has no answer, because of us or an outage."
                : proposed.stream().anyMatch(one -> one.thoughtOf() < 0) ? "The proposer: nobody has read its proposals yet."
                : "The proposer thought of %d of the authors' %d questions%s.".formatted(thoughtOf, of,
                        2 * thoughtOf < of ? ": on this model write the list yourself" : "")
                        + (proposed.size() == decisions.size() ? "" : " (In %d of %d decisions. In the others it has no answer, because of us"
                                .formatted(proposed.size(), decisions.size()) + " or an outage.)");
        return List.of(episode3 + (reported.isEmpty() ? "" : unfinished), proposer);
    }
}
