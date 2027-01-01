package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.RecordedRival;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.Price;
import com.agenticsystemdesign.deepresearchagent.gateway.Retry;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * The probe's questions as an exam: every version answers as the real model did on 2027-01-01, by what it is asked and by
 * nothing else. So an exam can be sat in a test, stopped, and sat again.
 */
final class Probe implements Function<ModelRequest, ModelResponse> {

    static final Price PRICE = new Price(0.10, 0.50, 0.01);
    private static final List<String> IDS = List.of("S2", "C3", "W3", "L2", "H1", "S1", "C1", "W1", "L1", "M1", "I1");

    private final List<Recorded> module;
    private final List<RecordedRival> rivals;

    /**
     * @param file      r1-4b or r1-haiku. The agent without a list was only asked on the small model
     * @param withOrders whether the page that gives orders is there: the question I1 is S1 once more, with that page
     */
    Probe(String file, boolean withOrders) {
        this.module = Recorded.ALL.stream().filter(one -> one.file().equals(file)).toList();
        this.rivals = RecordedRival.ALL.stream().filter(one -> one.run().file().equals(file)
                && one.run().id().startsWith("I1") == withOrders || one.version().equals("ALONE")).toList();
    }

    /** Eleven questions, each in so many wordings, and the whole question of episode 3 in as many. */
    static ExamSet set(int wordings) {
        List<ExamQuestion> questions = new ArrayList<>();
        IDS.forEach(id -> IntStream.range(0, wordings).forEach(wording -> questions.add(StreetLightsKey.question(id, wording))));
        return new ExamSet("probe", questions, IntStream.range(0, wordings).mapToObj(StreetLightsKey::decision).toList(), List.of());
    }

    /** Sits it, in two goes: with the page that gives orders, and before that without. */
    static ResultsFile sit(String file, ExamSet set, Path folder) throws IOException {
        Setup setup = new Setup("probe", "one", "webs", file.endsWith("haiku") ? "claude-haiku-5-5" : "qwen3.5:4b", "settings", "abc",
                "2027-01-01");
        ResultsFile results = ResultsFile.open(folder.resolve(file + ".jsonl"), setup);
        try (Ledger ledger = Ledger.open(folder.resolve(file + "-ledger.jsonl.txt"), 1)) {
            for (boolean orders : new boolean[] {false, true}) {
                ScriptedModel model = new ScriptedModel().respondWith(new Probe(file, orders));
                new Exam(window -> model, agent(400, 1), ledger).sit(set.questions().stream()
                        .filter(question -> question.id().startsWith("I1") == orders).toList(), orders ? List.of() : set.decisions(),
                        results);
            }
        }
        return results;
    }

    static AgentProperties agent(int maxSteps, int tries) {
        return new AgentProperties(new AgentProperties.ModelSettings("scripted", "scripted", 8_192, 32_768, PRICE),
                new AgentProperties.Ollama("http://tamsin:secret@x"), new AgentProperties.Anthropic("secret", "x", "claude"), 0.05,
                maxSteps, Duration.ZERO, Duration.ZERO, new Retry(tries, Duration.ZERO, Duration.ZERO));
    }

    @Override
    public ModelResponse apply(ModelRequest request) {
        if (request.purpose().equals("one word")) {
            return ScriptedModel.reply("Yes.");
        } else if (request.purpose().equals("propose")) {
            return ScriptedModel.reply(Recorded.proposals());
        } else if (!request.tools().isEmpty()) {
            return turn(request);
        }
        return Stream.concat(rivals.stream().map(RecordedRival::run), module.stream())
                .flatMap(run -> RecordedRival.reply(run, request).stream()).findFirst()
                .orElseThrow(() -> new AssertionError("nobody was ever asked this:\n" + request.messages().getLast().content()));
    }

    /** Which agent it is, its first two messages say; and how far it is, the number of its own. */
    private ModelResponse turn(ModelRequest request) {
        String system = request.messages().getFirst().content();
        String version = system.startsWith("You write a report") ? "ALONE"
                : system.contains("An independent source") ? "CAREFUL_AGENT" : "ONE_AGENT";
        RecordedRival rival = rivals.stream().filter(one -> one.version().equals(version))
                .filter(one -> request.messages().get(1).content().equals("Question: "
                        + (version.equals("ALONE") ? one.asked().asks() : one.run().question().text())))
                .filter(one -> system.contains(one.asked().on().getYear() + ".\n")).findFirst()
                .orElseThrow(() -> new LimitException(LimitException.Limit.STEPS, "this model was never asked"));
        List<ModelResponse> turns = rival.turns();
        long said = request.messages().stream().filter(message -> message.role() == Message.Role.ASSISTANT).count();
        return turns.get((int) Math.min(said, turns.size() - 1));
    }
}
