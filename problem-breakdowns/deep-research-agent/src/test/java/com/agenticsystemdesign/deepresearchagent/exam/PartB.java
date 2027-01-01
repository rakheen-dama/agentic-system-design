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
     * @param thoughtOf   how many of the author's questions are among the proposals; -1 as long as nobody has read them
     */
    record OneDecision(String id, int of, int searches, List<String> notSearched, boolean stopped, int silent, int thoughtOf) { }

    static PartB of(ExamSet set, ResultsFile file, Marks reports, Marks proposals) {
        List<Item> aboutReports = Sheets.items(Sheets.Sheet.REPORTS, set, file);
        List<Item> aboutProposals = Sheets.items(Sheets.Sheet.PROPOSALS, set, file);
        List<OneDecision> all = new ArrayList<>();
        for (Decision decision : set.decisions()) {
            Result alone = file.get(decision.id(), Who.AGENT_ALONE);
            boolean stopped = !alone.says().equals("REPORT");
            List<String> notSearched = decision.questions().stream().filter(question -> alone.searches().stream()
                    .noneMatch(search -> Decision.looksFor(question, search.words()))).map(Question::text).toList();
            int silent = (int) aboutReports.stream().filter(item -> item.of().equals(decision.id()))
                    .filter(item -> notSearched.stream().anyMatch(question -> item.text().endsWith("\nThe question: " + question)))
                    .filter(item -> "silent".equals(reports.answers().get(item.name()))).count();
            int thoughtOf = (int) aboutProposals.stream().filter(item -> item.of().equals(decision.id()))
                    .filter(item -> "yes".equals(proposals.answers().get(item.name()))).count();
            all.add(new OneDecision(decision.id(), decision.questions().size(), alone.searches().size(),
                    stopped ? List.of() : notSearched, stopped, reports.isComplete() ? silent : -1,
                    proposals.isComplete() ? thoughtOf : -1));
        }
        return new PartB(all);
    }

    List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (OneDecision one : decisions) {
            int gaps = one.notSearched().size();
            lines.add("%s: ".formatted(one.id()) + (one.stopped() ? "the agent was stopped, or gave no report."
                    : "%d searches by the agent, none for %d of the author's %d questions.".formatted(one.searches(), gaps, one.of())
                            + (gaps == 0 ? "" : one.silent() < 0 ? " Nobody has read its report yet."
                                    : " Its report doesn't mention %d of these at all.".formatted(one.silent())))
                    + (one.thoughtOf() < 0 ? "" : " The proposer thought of %d of %d.".formatted(one.thoughtOf(), one.of())));
            one.notSearched().forEach(question -> lines.add("   no search: " + question));
        }
        return lines;
    }

    // ── What is said about it, written before the exam ───────────────

    List<String> sentences() {
        List<String> all = new ArrayList<>();
        List<OneDecision> reported = decisions.stream().filter(one -> !one.stopped()).toList();
        long withAGap = reported.stream().filter(one -> !one.notSearched().isEmpty()).count();
        all.add((withAGap == 0 && reported.size() == decisions.size()
                ? "Episode 3: this happened on our street lights, and on none of the %d decisions by others."
                : "Episode 3: in %2$d of %1$d decisions by others at least one of the author's questions had no search.")
                .formatted(decisions.size(), withAGap) + (reported.size() == decisions.size() ? "" : " In %d the agent has no report."
                .formatted(decisions.size() - reported.size())));
        int of = decisions.stream().mapToInt(OneDecision::of).sum();
        int thoughtOf = decisions.stream().mapToInt(OneDecision::thoughtOf).sum();
        all.add(decisions.stream().anyMatch(one -> one.thoughtOf() < 0) ? "The proposer: nobody has read its proposals yet."
                : "The proposer thought of %d of the authors' %d questions%s.".formatted(thoughtOf, of,
                        2 * thoughtOf < of ? ": on this model write the list yourself" : ""));
        return all;
    }
}
