package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties.ModelSettings;
import com.agenticsystemdesign.deepresearchagent.gateway.Retry;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * What a model is asked in the exam, and what that may cost: section 14 of the plan.
 *
 * @param asked       who answers on this model. Nobody else is in its results, and the table says so
 * @param capUsd      for every start, every set of questions and every version of the code together: {@link Ledger}
 * @param runUsd      for one question, or null for the app's own budget
 * @param ofItsOwn    what the names of its ledger and its results end with. The readers' files fit the results of the others
 * @param bothCounts  whether a verdict has to come out under both ways of counting: {@link BothCounts}
 */
record Sitting(List<Who> asked, double capUsd, Double runUsd, String ofItsOwn, boolean bothCounts) {

    private static final Sitting EVERYBODY = new Sitting(Stream.concat(Exam.ON_A_QUESTION.stream(), Exam.ON_A_DECISION.stream())
            .toList(), Exam.BUDGET_USD, null, "", false);

    /** Twenty times Haiku's price, so twenty times the app's $0.05 for the same number of tokens. */
    private static final Sitting SONNET = new Sitting(List.of(Who.CAREFUL_AGENT, Who.ONE_PROMPT, Who.MODULE), 3.00, 1.00,
            "-claude-sonnet-5-6", true);

    /** @param model as {@link Setup} has it */
    static Sitting of(String model) {
        return model.equals("claude-sonnet-5-6") ? SONNET : EVERYBODY;
    }

    /**
     * Whether it may be asked in parts, and a table printed of what is there: who has no answer yet isn't in it, and neither is a
     * question that somebody in it hasn't reached. The other two models were asked everything, and a gap there is a mistake.
     */
    boolean inParts() {
        return this == SONNET;
    }

    /**
     * Who of them is asked by this start, or stands in this table.
     *
     * @param names such as {@code MODULE,ONE_PROMPT}; null for everybody
     * @throws IllegalArgumentException for anybody who isn't asked on this model, and for a part of an exam that has none
     */
    List<Who> only(String names) {
        if (names == null) {
            return asked;
        }
        List<Who> some = Stream.of(names.split(",")).map(String::strip).map(Who::valueOf).toList();
        if (!inParts() || !asked.containsAll(some) || !some.contains(Who.MODULE)) {
            throw new IllegalArgumentException("EXAM_ASKED=" + names + ": this model is asked " + asked + (inParts()
                    ? ", and MODULE always" : ", all of them"));
        }
        return asked.stream().filter(some::contains).toList();
    }

    /**
     * With the price of the model that is asked, and this sitting's budget for a question. A failed call counts what it could have
     * cost, and here that is eight cents: two tries, far apart, instead of four.
     */
    AgentProperties settings(AgentProperties agent) {
        ModelSettings model = agent.model();
        Retry retry = inParts() ? new Retry(Math.min(2, agent.retry().maxAttempts()), agent.retry().maxDelay(), agent.retry().maxDelay())
                : agent.retry();
        return new AgentProperties(new ModelSettings(model.provider(), model.name(), model.contextWindow(), model.wideWindow(),
                agent.price()), agent.ollama(), agent.anthropic(), runUsd == null ? agent.budgetUsd() : runUsd, agent.maxSteps(),
                agent.connectTimeout(), agent.responseTimeout(), retry);
    }

    /** Not in build/: a clean must not forget what was paid. {@code dollars} are billed, or shadow. */
    Path ledger(String dollars) {
        return Path.of("exam/ledger", dollars + ofItsOwn + ".jsonl");
    }

    Path results(String set) {
        return Path.of("build/exam", set + ofItsOwn);
    }
}
