package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties.ModelSettings;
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

    /** With the price of the model that is asked, and this sitting's budget for a question. */
    AgentProperties settings(AgentProperties agent) {
        ModelSettings model = agent.model();
        return new AgentProperties(new ModelSettings(model.provider(), model.name(), model.contextWindow(), model.wideWindow(),
                agent.price()), agent.ollama(), agent.anthropic(), runUsd == null ? agent.budgetUsd() : runUsd, agent.maxSteps(),
                agent.connectTimeout(), agent.responseTimeout(), agent.retry());
    }

    /** Not in build/: a clean must not forget what was paid. {@code dollars} are billed, or shadow. */
    Path ledger(String dollars) {
        return Path.of("exam/ledger", dollars + ofItsOwn + ".jsonl");
    }

    Path results(String set) {
        return Path.of("build/exam", set + ofItsOwn);
    }
}
