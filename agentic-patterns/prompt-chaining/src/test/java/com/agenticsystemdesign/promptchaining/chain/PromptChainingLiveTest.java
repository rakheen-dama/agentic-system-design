package com.agenticsystemdesign.promptchaining.chain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.abort;

import com.agenticsystemdesign.promptchaining.chain.Verdict.Key;
import com.agenticsystemdesign.promptchaining.check.CheckedFacts;
import com.agenticsystemdesign.promptchaining.check.FactSheet;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.UncheckedAnswer;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibits;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.gateway.ModelException;
import com.agenticsystemdesign.promptchaining.gateway.ModelGateway;
import com.agenticsystemdesign.promptchaining.gateway.OllamaModel;
import com.agenticsystemdesign.promptchaining.gateway.Price;
import com.agenticsystemdesign.promptchaining.gateway.Retry;
import com.agenticsystemdesign.promptchaining.naive.OnePrompt;
import com.agenticsystemdesign.promptchaining.run.LimitException;
import com.agenticsystemdesign.promptchaining.run.Run;
import com.agenticsystemdesign.promptchaining.run.Runs;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * The lesson against qwen3.5:4b on Ollama. Code compares maker and year with a key and prints the counts per kind of
 * object; those made by nobody in the makers file stay apart. How often the model is right is reported, not demanded.
 *
 * <p>The test fails when there is nothing to report: Ollama doesn't answer, a run hits its limits, or a held-out key
 * can't be right. The model is Ollama's, built here, whatever the shell exports.
 *
 * <pre>./gradlew :agentic-patterns:prompt-chaining:liveTest -i | grep -E 'LIVE|FAILED|BUILD'</pre>
 */
@Tag("live")
class PromptChainingLiveTest {

    /** The museum's own five. The telescope's notes hold a wrong year, so there the right thing is to stop. */
    private static final Map<String, Key> MUSEUM = new TreeMap<>(Map.of(
            "compass", new Key("Edith Varrick", 1866),
            "figurehead", new Key("Rufus Tean", 1847),
            "quilt", new Key("Martha Orme", 1872),
            "telescope", new Key(null, null),
            "barograph", new Key(null, null)));

    private final ModelGateway gateway = new ModelGateway(new OllamaModel(RestClient.builder(),
            JsonMapper.builder().build(), System.getenv().getOrDefault("OLLAMA_BASE_URL", "http://localhost:11434"),
            System.getenv().getOrDefault("OLLAMA_MODEL", "qwen3.5:4b"), 8192, Duration.ofSeconds(5),
            Duration.ofMinutes(3)),
            new Price(0.10, 0.50, 0.01), 8192, new Retry(3, Duration.ofMillis(500), Duration.ofSeconds(8)));
    private final Runs runs = new Runs(0.02, 8);
    private final Map<String, Integer> counts = new TreeMap<>();
    private int objects;
    private int scored;
    private final Map<String, Bill> bills = new TreeMap<>();

    /** What one version cost: every model call of its runs. */
    private static final class Bill {
        private int calls;
        private double costUsd;
        private final List<Long> latenciesMs = new ArrayList<>();
    }

    @Test
    void theMuseumsOwnExhibits() {
        objects = MUSEUM.size();
        Exhibits exhibits = new Exhibits();
        Chain chain = new Chain(new Steps(new GatedStep(gateway), new MakersFile()));
        MUSEUM.forEach((id, key) -> {
            Run run = runs.start();
            ChainReport report = chain.run(run, new ChainRecord(id, exhibits.find(id).orElseThrow()), null);
            score(id, "museum", key, report);
            print("     %s %s", report.status(), report.texts());
            assertThat(Verdict.brokeOff(report)).as(id + " broke off: " + report.problems()).isFalse();
            paid("whole chain with gates", run);
            scored++;
        });
    }

    @Test
    void objectsThePromptsHaveNeverSeen() throws Exception {
        Optional<HeldOut> file = HeldOut.read();
        if (file.isEmpty()) {
            print("SKIPPED: no src/test/resources/held-out.yaml yet, so nothing is scored on unseen objects");
            abort("held-out.yaml isn't there yet");
        }
        HeldOut heldOut = file.get();
        assertThat(heldOut.mistakes()).as("keys that can't be right; no model has seen the set yet").isEmpty();

        objects = heldOut.objects().size();
        Steps steps = new Steps(new GatedStep(gateway), heldOut.makersFile());
        OnePrompt onePrompt = new OnePrompt(gateway, heldOut.makersFile());
        for (HeldOut.Item item : heldOut.objects()) {
            Run run = runs.start();
            score(item.id(), item.kind(), item.key(), firstStep(steps, run, item));
            paid("first step with its gate", run);
            onePrompt(onePrompt, heldOut.makersFile(), item);
            scored++;
        }
    }

    private static ChainReport firstStep(Steps steps, Run run, HeldOut.Item item) {
        ChainRecord record = new ChainRecord(item.id(), item.exhibit());
        record.startPass(run.id(), null);
        try {
            steps.readFacts(run, record, item.exhibit());
        } catch (ChainStopped e) {
            record.stopped(e.reasons());
        } catch (LimitException | ModelException e) {
            record.stopped(List.of(e.getMessage()));
        }
        return record.report();
    }

    /** Two grades from one run. The first answer is what a chain without gates would have written its texts from. */
    private void score(String id, String kind, Key key, ChainReport report) {
        Verdict verdict = Verdict.ofFacts(key, report);
        List<ChainReport.Attempt> attempts = report.steps().getFirst().attempts();
        print("%s (%s), key %s, %s", id, kind, key.maker(), key.year());
        for (ChainReport.Attempt attempt : attempts) {
            print("     first step: %s %s", attempt.reply().replaceAll("\\s+", " "),
                    attempt.problems().isEmpty() ? "passed" : attempt.problems());
        }
        assertThat(verdict).as(id + ": " + report.problems()).isNotEqualTo(Verdict.NO_ANSWER);
        String firstAnswer = Verdict.isRight(key, FactSheet.read(attempts.getFirst().reply())) ? "RIGHT" : "WRONG";
        print("     first answer %s, with the gate %s", firstAnswer, verdict);
        count("first answer, no gate", kind, firstAnswer);
        count("with the gate", kind, verdict.name());
    }

    private void onePrompt(OnePrompt onePrompt, MakersFile makers, HeldOut.Item item) {
        Run run = runs.start();
        UncheckedAnswer answer = onePrompt.run(run, item.exhibit()); // throws at an outage or a limit
        paid("one prompt", run);
        boolean gatePasses = CheckedFacts.check(item.exhibit(), makers, answer.factsReply()) instanceof Passed;
        String verdict = (Verdict.isRight(item.key(), answer.facts()) ? "RIGHT" : "WRONG")
                + (gatePasses ? " (the gate would pass it)" : " (the gate would stop it)");
        print("     one prompt: %s, %s %s", answer.facts().maker(), answer.facts().madeYear(), verdict);
        count("one prompt", item.kind(), verdict);
    }

    private void count(String version, String kind, String verdict) {
        counts.merge("%-22s %-15s %s".formatted(version, kind, verdict), 1, Integer::sum);
        if (!List.of("NOBODY", "museum").contains(kind)) {
            counts.merge("%-22s %-15s %s".formatted(version, "all but NOBODY", verdict), 1, Integer::sum);
        }
    }

    private void paid(String version, Run run) {
        Run.Totals totals = run.totals();
        assertThat(totals.calls()).isLessThanOrEqualTo(totals.maxSteps());
        assertThat(totals.costUsd()).isLessThanOrEqualTo(totals.budgetUsd());
        Bill bill = bills.computeIfAbsent(version, v -> new Bill());
        bill.calls += totals.calls();
        bill.costUsd += totals.costUsd();
        run.trace().forEach(call -> bill.latenciesMs.add((Long) call.data().get("latencyMs")));
    }

    @AfterEach
    void totals() {
        if (objects == 0) {
            return; // skipped, or stopped at a key: nothing was scored
        }
        print("TOTAL scored %d of %d objects%s", scored, objects,
                scored < objects ? ": INCOMPLETE, don't report it" : "");
        counts.forEach((what, howOften) -> print("TOTAL %s: %d", what, howOften));
        bills.forEach((version, bill) -> print("TOTAL %s: %d model calls, p50 %d ms, $%.6f shadow", version, bill.calls,
                bill.latenciesMs.stream().sorted().toList().get(bill.latenciesMs.size() / 2), bill.costUsd));
    }

    private static void print(String format, Object... values) {
        System.out.println("LIVE " + String.format(Locale.ROOT, format, values));
    }
}
