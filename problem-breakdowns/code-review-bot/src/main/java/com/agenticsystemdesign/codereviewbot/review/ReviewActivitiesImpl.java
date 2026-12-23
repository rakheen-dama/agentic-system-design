package com.agenticsystemdesign.codereviewbot.review;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import com.agenticsystemdesign.codereviewbot.findings.Finding.Evidence;
import com.agenticsystemdesign.codereviewbot.findings.FindingGate;
import com.agenticsystemdesign.codereviewbot.gateway.BudgetExceededException;
import com.agenticsystemdesign.codereviewbot.gateway.BudgetLedger;
import com.agenticsystemdesign.codereviewbot.gateway.ContextOverflowException;
import com.agenticsystemdesign.codereviewbot.gateway.Message;
import com.agenticsystemdesign.codereviewbot.gateway.ModelException;
import com.agenticsystemdesign.codereviewbot.gateway.ModelGateway;
import com.agenticsystemdesign.codereviewbot.gateway.ModelRequest;
import com.agenticsystemdesign.codereviewbot.gateway.ModelResponse;
import com.agenticsystemdesign.codereviewbot.gateway.ModelUnavailableException;
import com.agenticsystemdesign.codereviewbot.gateway.Role;
import com.agenticsystemdesign.codereviewbot.gateway.ToolCall;
import com.agenticsystemdesign.codereviewbot.gateway.ToolDefinition;
import com.agenticsystemdesign.codereviewbot.graph.CodeGraph;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords.Checked;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords.Review;
import com.agenticsystemdesign.codereviewbot.sandbox.Experiment;
import com.agenticsystemdesign.codereviewbot.sandbox.ExperimentResult;
import com.agenticsystemdesign.codereviewbot.snapshot.GitRepositories;
import com.agenticsystemdesign.codereviewbot.snapshot.Lines;
import com.agenticsystemdesign.codereviewbot.snapshot.ReviewScope;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import com.agenticsystemdesign.codereviewbot.temporal.Heartbeats;
import com.agenticsystemdesign.codereviewbot.tools.ReadTools;
import com.agenticsystemdesign.codereviewbot.tools.ShownCode;
import com.agenticsystemdesign.codereviewbot.verify.Verdict;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One turn of an agent: ask the model, run what it asked for, write both down. The reviewer and each verifier run the
 * same turn with another prompt, another concluding tool and a conversation of their own; a verifier never sees the
 * reviewer's, only the claim.
 *
 * <p>A turn's messages have fixed numbers ({@code 100 x step}), so an attempt that died after the model answered finds
 * the answer and doesn't pay for it again.
 */
@Component
class ReviewActivitiesImpl implements ReviewActivities {

    private static final int MAX_CALLS_PER_TURN = 4;
    private static final int MAX_EXPERIMENTS = 2;
    private static final int NOTE_BEFORE = -1;
    private static final int NOTE_AFTER = 50;
    private static final String EVIDENCE = "{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{"
            + "\"path\":{\"type\":\"string\"},\"start_line\":{\"type\":\"integer\"},\"end_line\":{\"type\":\"integer\"},"
            + "\"revision\":{\"type\":\"string\",\"enum\":[\"HEAD\",\"BASE\"]}},"
            + "\"required\":[\"path\",\"start_line\",\"end_line\"]}}";

    private final ReviewRecords records;
    private final GitRepositories git;
    private final CodeGraph graph;
    private final ReadTools tools;
    private final ShownCode shown;
    private final ModelGateway gateway;
    private final BudgetLedger budgets;
    private final AgentProperties properties;
    private final ToolDefinition reportFindings;
    private final ToolDefinition giveVerdict;
    private final ToolDefinition runExperiment;
    private final Map<Role, String> prompts;

    ReviewActivitiesImpl(ReviewRecords records, GitRepositories git, CodeGraph graph, ReadTools tools,
                         ShownCode shown, ModelGateway gateway, BudgetLedger budgets, AgentProperties properties,
                         JsonMapper json) {
        this.records = records;
        this.git = git;
        this.graph = graph;
        this.tools = tools;
        this.shown = shown;
        this.gateway = gateway;
        this.budgets = budgets;
        this.properties = properties;
        // Evidence comes before the judgment it supports: the model writes fields in order.
        this.reportFindings = new ToolDefinition("report_findings", "End the review with the bugs this change introduces.",
                json.readTree("{\"type\":\"object\",\"properties\":{\"findings\":{\"type\":\"array\",\"items\":{"
                        + "\"type\":\"object\",\"properties\":{\"evidence\":" + EVIDENCE + ",\"path\":{\"type\":\"string\"},"
                        + "\"line\":{\"type\":\"integer\",\"description\":\"A changed line, in the new version\"},"
                        + "\"explanation\":{\"type\":\"string\"},\"severity\":{\"type\":\"string\","
                        + "\"enum\":[\"LOW\",\"MEDIUM\",\"HIGH\"]}},\"required\":[\"evidence\",\"path\",\"line\","
                        + "\"explanation\",\"severity\"]}}},\"required\":[\"findings\"]}"));
        this.giveVerdict = new ToolDefinition("give_verdict", "End the check with your verdict on the claim.",
                json.readTree("{\"type\":\"object\",\"properties\":{\"evidence\":" + EVIDENCE
                        + ",\"reason\":{\"type\":\"string\"},\"verdict\":{\"type\":\"string\","
                        + "\"enum\":[\"SUPPORTED\",\"DISPROVED\",\"UNRESOLVED\"]}},"
                        + "\"required\":[\"evidence\",\"reason\",\"verdict\"]}"));
        this.runExperiment = new ToolDefinition("run_experiment", "Try the claim out when reading doesn't settle it. "
                + "Your check runs on the code before and after the change, with no network. It must pass if the code "
                + "behaves correctly and throw if it doesn't, and it must use the code in question.",
                json.readTree("{\"type\":\"object\",\"properties\":{\"code\":{\"type\":\"string\",\"description\":"
                        + "\"Java import lines, then plain statements (no class or method around them). Throw an "
                        + "AssertionError that names the wrong value.\"}},\"required\":[\"code\"]}"));
        this.prompts = Map.of(Role.REVIEWER, prompt("reviewer"), Role.VERIFIER, prompt("verifier"));
    }

    @Override
    public void prepare(String reviewId) {
        records.running(reviewId);
        ReviewScope scope = records.review(reviewId).scope();
        Heartbeats.beating(() -> {
            try (var snapshot = git.pin(scope.repo(), scope.baseSha(), scope.headSha())) {
                graph.prepare(scope, snapshot);
            }
            return null;
        });
    }

    @Override
    public State step(String reviewId, int finding, int step, boolean conclude) {
        return Heartbeats.beating(() -> {
            try {
                return turn(reviewId, finding, step, conclude);
            } catch (BudgetExceededException | ContextOverflowException | ModelUnavailableException e) {
                records.cutShort(reviewId, author(finding) + ": " + e.getClass().getSimpleName());
                return State.STOPPED;
            }
        });
    }

    private State turn(String reviewId, int finding, int step, boolean conclude) {
        Role role = finding == 0 ? Role.REVIEWER : Role.VERIFIER;
        String author = author(finding);
        Review review = records.review(reviewId);
        ReviewScope scope = review.scope();
        boolean graphless = ReviewVersion.without(review.version(), ReviewVersion.NO_GRAPH);
        List<ToolDefinition> offered = new ArrayList<>(tools.definitions().stream()
                .filter(t -> !graphless || !ReadTools.GRAPH_TOOLS.contains(t.name())).toList());
        if (finding > 0) {
            offered.add(runExperiment);
        }
        offered.add(finding == 0 ? reportFindings : giveVerdict);
        String concluding = offered.getLast().name();
        int at = 100 * step;

        if (step == 1) {
            open(scope, role, author, finding);
        }
        TreeMap<Integer, Message> turns = records.turns(reviewId, author);
        Message reply = turns.get(at);
        if (reply == null) {
            boolean mustConclude = conclude || nearlyFull(role, reviewId, turns, offered);
            if (mustConclude) {
                records.turn(reviewId, author, at + NOTE_BEFORE, Message.user("You are out of room to investigate. Call "
                        + concluding + " now with what you have established."));
                turns = records.turns(reviewId, author);
            }
            try {
                ModelResponse response = gateway.call(role, reviewId, author, request(role, reviewId, author, step,
                        turns, offered));
                reply = Message.assistant(response);
            } catch (ModelException garbled) {
                return mistake(reviewId, author, at, "Your last tool call couldn't be read. Write it again as valid JSON.");
            }
            records.turn(reviewId, author, at, reply);
            reply = records.turns(reviewId, author).get(at);   // an overlapping attempt may have answered first
        }
        if (!reply.hasToolCalls()) {
            return mistake(reviewId, author, at, "Nobody reads plain replies. Call a tool, or end with " + concluding + ".");
        }
        boolean onlyConclude = conclude || records.turns(reviewId, author).containsKey(at + NOTE_BEFORE);
        State state = State.MISTAKE;
        for (int i = 0; i < reply.toolCalls().size(); i++) {
            ToolCall call = reply.toolCalls().get(i);
            ReadTools.Result result;
            if (state == State.DONE) {
                result = new ReadTools.Result("Not run: you have already concluded.", false);
            } else if (call.name().equals(concluding)) {
                List<String> problems = conclude(scope, finding, author, call);
                result = new ReadTools.Result(problems.isEmpty() ? "Recorded." : String.join("\n", problems),
                        problems.isEmpty());
                state = problems.isEmpty() ? State.DONE : state;
            } else if (onlyConclude || i >= MAX_CALLS_PER_TURN) {
                result = new ReadTools.Result(onlyConclude ? "Not run: call " + concluding + " now."
                        : "Not run: at most " + MAX_CALLS_PER_TURN + " calls at a time.", false);
            } else if (finding > 0 && call.name().equals(runExperiment.name())) {
                String refused = state == State.EXPERIMENT ? "One experiment at a time."
                        : refuseExperiment(scope, finding, call);
                if (refused == null) {
                    state = state == State.DONE ? state : State.EXPERIMENT;
                    continue;                           // its result is written when the sandbox has answered
                }
                result = new ReadTools.Result(refused, false);
            } else {
                result = graphless && ReadTools.GRAPH_TOOLS.contains(call.name())
                        ? new ReadTools.Result("There is no such tool here.", false) : tools.run(scope, author, call);
                state = result.ok() && state == State.MISTAKE ? State.CONTINUE : state;
            }
            records.turn(reviewId, author, at + 1 + i, Message.toolResult(call.id(), call.name(), result.text()));
        }
        return state;
    }

    /** Why this experiment won't be run, or null. A check that never touches the claim's code would prove nothing. */
    private String refuseExperiment(ReviewScope scope, int finding, ToolCall call) {
        if (records.experiments(scope.reviewId(), finding) >= MAX_EXPERIMENTS) {
            return "No experiments left. Decide with what you have.";
        }
        String code = call.argumentsObject().map(a -> a.path("code").asString("")).orElse("");
        if (code.isBlank()) {
            return "code is required.";
        }
        var claim = records.checked(scope.reviewId()).get(finding - 1).finding();
        Set<String> inQuestion = new TreeSet<>(Set.of(claim.path()));
        claim.evidence().forEach(e -> inQuestion.add(e.path()));
        try (var snapshot = git.pin(scope.repo(), scope.baseSha(), scope.headSha())) {
            return new Experiment(scope, code).uses(snapshot.files(Side.HEAD), inQuestion) ? null
                    : "The check doesn't use the code in question: " + inQuestion + ". Call it.";
        }
    }

    @Override
    public Experiment experiment(String reviewId, int finding, int step) {
        ToolCall call = experimentCall(reviewId, finding, step);
        return new Experiment(records.review(reviewId).scope(),
                call.argumentsObject().orElseThrow().path("code").asString(""));
    }

    @Override
    public void recordExperiment(String reviewId, int finding, int step, ExperimentResult result) {
        ToolCall call = experimentCall(reviewId, finding, step);
        Message reply = records.turns(reviewId, author(finding)).get(100 * step);
        records.experiment(reviewId, finding, step, call.argumentsObject().orElseThrow().path("code").asString(""),
                result);
        records.turn(reviewId, author(finding), 100 * step + 1 + reply.toolCalls().indexOf(call),
                Message.toolResult(call.id(), call.name(), result.forTheModel()));
    }

    /** The call of this step that ran: the first one that wasn't refused. */
    private ToolCall experimentCall(String reviewId, int finding, int step) {
        TreeMap<Integer, Message> turns = records.turns(reviewId, author(finding));
        List<ToolCall> calls = turns.get(100 * step).toolCalls();
        for (int i = 0; i < calls.size(); i++) {
            Message answer = turns.get(100 * step + 1 + i);
            if (calls.get(i).name().equals(runExperiment.name())
                    && (answer == null || answer.content().startsWith(ExperimentResult.HEADLINE))) {
                return calls.get(i);
            }
        }
        throw new IllegalStateException("step " + step + " asked for no experiment");
    }

    private State mistake(String reviewId, String author, int at, String note) {
        records.turn(reviewId, author, at + NOTE_AFTER, Message.user(note));
        return State.MISTAKE;
    }

    /** Checks and saves the model's conclusion. What is wrong with it goes back to the model. */
    private List<String> conclude(ReviewScope scope, int finding, String author, ToolCall call) {
        Optional<JsonNode> arguments = call.argumentsObject();
        if (arguments.isEmpty()) {
            return List.of("Arguments are not a valid JSON object.");
        }
        Predicate<Evidence> read = e -> shown.covers(scope.reviewId(), author, e.side(), e.path(), e.startLine(),
                e.endLine());
        if (finding == 0) {
            Map<String, TreeSet<Integer>> anchors = new TreeMap<>();
            try (var snapshot = git.pin(scope.repo(), scope.baseSha(), scope.headSha())) {
                snapshot.changes().forEach(file -> anchors.put(file.path(), file.anchors()));
            }
            var result = FindingGate.check(arguments.get(), anchors, read, properties.limits().maxFindings());
            if (result.accepted()) {
                records.findings(scope.reviewId(), result.findings());
            }
            return result.problems();
        }
        List<String> problems = new ArrayList<>();
        List<Evidence> evidence = FindingGate.evidence(arguments.get().path("evidence"), read, "", problems);
        String reason = arguments.get().path("reason").asString("").strip();
        Verdict verdict = null;
        try {
            verdict = Verdict.valueOf(arguments.get().path("verdict").asString(""));
        } catch (IllegalArgumentException e) {
            problems.add("verdict must be SUPPORTED, DISPROVED or UNRESOLVED.");
        }
        if (reason.isEmpty()) {
            problems.add("reason is required.");
        }
        if (evidence.isEmpty() && verdict != Verdict.UNRESOLVED) {
            problems.add("cite the lines that decide it.");
        }
        if (problems.isEmpty()) {
            records.verdict(scope.reviewId(), finding, verdict, reason, evidence);
        }
        return problems;
    }

    /** The first messages: instructions, then the diff, then (for a verifier) the claim. What repeats comes first. */
    private void open(ReviewScope scope, Role role, String author, int finding) {
        records.turn(scope.reviewId(), author, 1, Message.system(prompts.get(role)));
        try (var snapshot = git.pin(scope.repo(), scope.baseSha(), scope.headSha())) {
            int window = gateway.budget(role, scope.reviewId()).contextWindow();
            DiffView diff = DiffView.of(snapshot.changes(), window / 3);
            diff.lines().forEach(l -> shown.record(scope.reviewId(), author, l.side(), l.path(), l.number(), l.number()));
            var text = new StringBuilder("The pull request changes this:\n\n").append(diff.text());
            if (!diff.leftOut().isEmpty()) {
                text.append("\nAlso changed, but not shown here (read them):\n")
                        .append(String.join("\n", diff.leftOut())).append('\n');
            }
            if (finding > 0) {
                Checked claim = records.checked(scope.reviewId()).get(finding - 1);
                text.append("\nThe claim, about ").append(claim.finding().path()).append(" line ")
                        .append(claim.finding().line()).append(":\n");
                claim.finding().explanation().lines().forEach(l -> text.append("  claim| ").append(l).append('\n'));
                text.append("\nThe code it cites:\n");
                for (Evidence e : claim.finding().evidence()) {
                    List<String> lines = Lines.of(snapshot.read(e.side(), e.path()).orElse(""));
                    text.append(e.side()).append(' ').append(e.path()).append('\n');
                    int last = Math.min(e.endLine(), Math.min(lines.size(), e.startLine() + 40));
                    for (int n = e.startLine(); n <= last; n++) {
                        text.append("%5d| %s\n".formatted(n, lines.get(n - 1)));
                    }
                    if (last >= e.startLine()) {
                        shown.record(scope.reviewId(), author, e.side(), e.path(), e.startLine(), last);
                    }
                }
            }
            records.turn(scope.reviewId(), author, 2, Message.user(text.toString()));
        }
    }

    /** Whether another full turn (its results and two replies) might not fit the window. */
    private boolean nearlyFull(Role role, String reviewId, TreeMap<Integer, Message> turns,
                               List<ToolDefinition> offered) {
        var budget = gateway.budget(role, reviewId);
        int next = MAX_CALLS_PER_TURN * properties.context().resultTokens() + 2 * budget.replyTokens();
        return gateway.estimateInput(role, reviewId, request(role, reviewId, "estimate", 0, turns, offered)) + next
                > budget.contextWindow();
    }

    private ModelRequest request(Role role, String reviewId, String author, int step, TreeMap<Integer, Message> turns,
                                 List<ToolDefinition> offered) {
        return ModelRequest.of(author + "/step-" + step, List.copyOf(turns.values()), offered,
                gateway.budget(role, reviewId).replyTokens());
    }

    @Override
    public List<Integer> findings(String reviewId) {
        return records.checked(reviewId).stream().map(Checked::seq).toList();
    }

    @Override
    public int settleVerdicts(String reviewId) {
        records.checked(reviewId).stream().filter(c -> c.verdict() == null).forEach(c -> records.verdict(reviewId,
                c.seq(), Verdict.UNRESOLVED, "The check didn't finish.", List.of()));
        return (int) records.checked(reviewId).stream().filter(c -> c.verdict() == Verdict.SUPPORTED).count();
    }

    @Override
    public void closeBudget(String reviewId) {
        budgets.close(reviewId);
    }

    private static String author(int finding) {
        return finding == 0 ? "reviewer" : "verifier/" + finding;
    }

    private static String prompt(String name) {
        try {
            return new ClassPathResource("prompts/" + name + ".txt").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
