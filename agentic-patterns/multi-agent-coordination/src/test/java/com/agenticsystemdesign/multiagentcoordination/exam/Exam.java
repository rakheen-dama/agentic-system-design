package com.agenticsystemdesign.multiagentcoordination.exam;

import com.agenticsystemdesign.multiagentcoordination.MillConfig;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Call;
import com.agenticsystemdesign.multiagentcoordination.gateway.AgentProperties;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelAdapter;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelGateway;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Plans;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Gives every letter to every version. A call that fails is no answer: then nothing is saved and the exam stops, and the next
 * start carries on with that letter.
 */
final class Exam {

    static final List<Version> VERSIONS = List.of(Version.SHARED_MAP, Version.ONE_READER, Version.IN_TURN, Version.TEAM);

    private final Mill mill;
    private final ModelAdapter model;
    private final AgentProperties agent;
    private final double budgetUsd;
    private double spentUsd;

    /** @param budgetUsd for the whole exam, what this start and the earlier ones have saved together */
    Exam(Mill mill, ModelAdapter model, AgentProperties agent, double budgetUsd) {
        this.mill = mill;
        this.model = model;
        this.agent = agent;
        this.budgetUsd = budgetUsd;
    }

    void sit(List<ExamLetter> letters, ResultsFile file) throws IOException {
        spentUsd = file.results().stream().flatMap(result -> result.calls().stream()).mapToDouble(Call::usd).sum();
        for (int i = 0; i < letters.size(); i++) {
            for (int j = 0; j < VERSIONS.size(); j++) { // who comes later finds more in the model's cache: so they take turns
                Version version = VERSIONS.get((i + j) % VERSIONS.size());
                if (!file.has(letters.get(i).id(), version)) {
                    file.add(plan(letters.get(i), version));
                }
            }
        }
    }

    private Result plan(ExamLetter letter, Version version) {
        if (!(spentUsd + agent.budgetUsd() <= budgetUsd)) {
            throw new IllegalStateException("$%.4f are spent, and the next plan could pass the exam's $%.2f"
                    .formatted(spentUsd, budgetUsd));
        }
        Recorder recorder = new Recorder(model);
        List<ModelException> failures = Collections.synchronizedList(new ArrayList<>());
        ModelGateway gateway = new ModelGateway(recorder, agent.model().price(), agent.model().contextWindow(), agent.retry()) {
            @Override
            public ModelResponse complete(Run run, ModelRequest request) {
                try {
                    return super.complete(run, request);
                } catch (ModelException e) { // after the last retry
                    failures.add(e);
                    throw e;
                }
            }
        };
        Run run = new Run(letter.id() + " " + version, agent.budgetUsd(), agent.maxSteps());
        List<String> onTheWay = Collections.synchronizedList(new ArrayList<>());
        long start = System.nanoTime();
        Plan plan = Plans.run(MillConfig.versions(mill, gateway).of(version, run, onTheWay::add),
                new Sheet(new Rules(mill), letter.request(), letter.party()));
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        spentUsd += run.totals().costUsd();
        if (!failures.isEmpty()) {
            throw new IllegalStateException("a call failed, so %s isn't counted, and nothing after it: %s. Start again to "
                    .formatted(run.id(), failures.getFirst().getMessage()) + "carry on.");
        }
        if (plan.missing().values().stream().anyMatch(missing -> missing.reason().contains("a mistake in the program"))) {
            throw new IllegalStateException("a mistake of ours in " + run.id() + ": see the log. It isn't counted.");
        }
        return Result.of(letter.id(), version, plan, recorder.calls(), List.copyOf(onTheWay), waited);
    }

    /** Keeps every reply, in the order in which they came back. */
    private final class Recorder implements ModelAdapter {

        private final ModelAdapter model;
        private final List<Call> calls = new ArrayList<>();

        Recorder(ModelAdapter model) {
            this.model = model;
        }

        @Override
        public ModelResponse complete(ModelRequest request) {
            long start = System.nanoTime();
            ModelResponse reply = model.complete(request);
            long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            Call call = new Call(request.purpose(), reply.content(), reply.usage().inputTokens(),
                    reply.usage().cachedInputTokens(), reply.usage().outputTokens(), reply.modelMs() < 0 ? took : reply.modelMs(),
                    agent.model().price().cost(reply.usage()));
            synchronized (calls) {
                calls.add(call);
            }
            return reply;
        }

        List<Call> calls() {
            synchronized (calls) {
                return List.copyOf(calls);
            }
        }

        @Override
        public int estimateInput(ModelRequest request) {
            return model.estimateInput(request);
        }

        @Override
        public String dollars() {
            return model.dollars();
        }

        @Override
        public String model() {
            return model.model();
        }
    }
}
