package com.agenticsystemdesign.planning.planner;

import com.agenticsystemdesign.planning.gateway.Message;
import com.agenticsystemdesign.planning.gateway.ModelGateway;
import com.agenticsystemdesign.planning.gateway.ModelRequest;
import com.agenticsystemdesign.planning.plan.Finished;
import com.agenticsystemdesign.planning.plan.PlanValidator;
import com.agenticsystemdesign.planning.plan.PlanValidator.Accepted;
import com.agenticsystemdesign.planning.plan.PlanValidator.Rejected;
import com.agenticsystemdesign.planning.plan.Step;
import com.agenticsystemdesign.planning.plan.ValidPlan;
import com.agenticsystemdesign.planning.run.Run;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One round of planning: the model writes steps, code checks them, and the reasons go back until a plan is accepted or
 * the tries are used up. The model can only propose: it has no tools, and what it writes is a list until the validator
 * makes a {@link ValidPlan} of it.
 */
public final class Planner {

    /**
     * How a round ended.
     *
     * @param plan    null when no answer was usable
     * @param by      who wrote the accepted plan: {@code model}, or {@code supplied} if it came with the job
     * @param refused the problems of each plan that was refused on the way, supplied ones included
     */
    public record Round(ValidPlan plan, String goal, String by, List<List<String>> refused) { }

    private static final int MAX_ANSWER_TOKENS = 700;

    private final ModelGateway gateway;
    private final PlanPrompt prompt;
    private final PlanValidator validator;
    private final int tries;

    public Planner(ModelGateway gateway, PlanPrompt prompt, PlanValidator validator, int tries) {
        this.gateway = gateway;
        this.prompt = prompt;
        this.validator = validator;
        this.tries = tries;
    }

    /** @param supplied a plan that came with the job, or null: checked like any other, and not one of the tries */
    public Round firstPlan(Run run, String request, List<Step> supplied) {
        List<Message> conversation = start(prompt.firstPlan(request));
        List<List<String>> refused = new ArrayList<>();
        if (supplied != null) {
            switch (check(run, "supplied", supplied, List.of())) {
                case Accepted(ValidPlan plan) -> {
                    return new Round(plan, "", "supplied", refused);
                }
                case Rejected(List<String> problems) ->
                        refuse(conversation, refused, prompt.asAnswer(supplied), problems);
            }
        }
        return ask(run, conversation, List.of(), refused);
    }

    /** Asks in a fresh conversation, which holds what was done but no earlier plan. */
    public Round newPlan(Run run, String request, List<Finished> finished, BigInteger firstNewId) {
        return ask(run, start(prompt.newPlan(request, finished, firstNewId)), finished, new ArrayList<>());
    }

    private Round ask(Run run, List<Message> conversation, List<Finished> finished, List<List<String>> refused) {
        for (int i = 0; i < tries; i++) {
            String reply = gateway.complete(run, new ModelRequest("plan", conversation, List.of(), MAX_ANSWER_TOKENS,
                    false, prompt.schema(), 0.0)).content();
            var answer = prompt.read(reply);
            PlanValidator.Check check = answer.map(a -> check(run, "model", a.steps(), finished))
                    .orElseGet(() -> unreadable(run));
            switch (check) {
                case Accepted(ValidPlan plan) -> {
                    return new Round(plan, answer.orElseThrow().goal(), "model", refused);
                }
                case Rejected(List<String> problems) -> refuse(conversation, refused, reply, problems);
            }
        }
        return new Round(null, "", "model", refused);
    }

    private List<Message> start(String question) {
        return new ArrayList<>(List.of(Message.system(prompt.system()), Message.user(question)));
    }

    private void refuse(List<Message> conversation, List<List<String>> refused, String answer, List<String> problems) {
        refused.add(problems);
        conversation.add(Message.assistant(answer));
        conversation.add(Message.user(prompt.correction(problems)));
    }

    private PlanValidator.Check check(Run run, String by, List<Step> steps, List<Finished> finished) {
        PlanValidator.Check check = validator.check(steps, finished);
        record(run, by, steps, check);
        return check;
    }

    private static PlanValidator.Check unreadable(Run run) {
        PlanValidator.Check check = new Rejected(List.of("the answer was not a plan in JSON"));
        record(run, "model", List.of(), check);
        return check;
    }

    private static void record(Run run, String by, List<Step> steps, PlanValidator.Check check) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("by", by);
        event.put("steps", steps);
        event.put("problems", check instanceof Rejected(List<String> problems) ? problems : List.of());
        run.record("PLAN", event);
    }
}
