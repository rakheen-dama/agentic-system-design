package com.agenticsystemdesign.promptchaining.chain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.abort;

import com.agenticsystemdesign.promptchaining.chain.Verdict.Key;
import com.agenticsystemdesign.promptchaining.check.CheckedFacts;
import com.agenticsystemdesign.promptchaining.check.FactSheet;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.UncheckedAnswer;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibits;
import com.agenticsystemdesign.promptchaining.exhibit.Maker;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.gateway.ModelGateway;
import com.agenticsystemdesign.promptchaining.gateway.OllamaModel;
import com.agenticsystemdesign.promptchaining.gateway.Price;
import com.agenticsystemdesign.promptchaining.gateway.Retry;
import com.agenticsystemdesign.promptchaining.naive.OnePrompt;
import com.agenticsystemdesign.promptchaining.run.Run;
import com.agenticsystemdesign.promptchaining.run.Runs;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The lesson against qwen3.5:4b on Ollama. Code compares maker and year with a key and prints the counts; objects made
 * by nobody in the makers file are counted apart. It fails only when a run breaks its limits: how often the
 * model is right is reported, not demanded. The model is Ollama's, built here, whatever the shell exports.
 *
 * <pre>./gradlew :agentic-patterns:prompt-chaining:liveTest -i</pre>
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

    /** Objects from an agent that has seen neither the prompts nor the plan. {@code maker} may be NOT_LISTED. */
    private record HeldOut(List<Maker> makers, List<Item> objects) { }

    private record Item(String id, String title, String description, List<String> notes, String maker, Integer year) { }

    private final ModelGateway gateway = new ModelGateway(new OllamaModel(RestClient.builder(),
            JsonMapper.builder().build(), System.getenv().getOrDefault("OLLAMA_BASE_URL", "http://localhost:11434"),
            System.getenv().getOrDefault("OLLAMA_MODEL", "qwen3.5:4b"), 8192, Duration.ofSeconds(5),
            Duration.ofMinutes(3)),
            new Price(0.10, 0.50, 0.01), 8192, new Retry(3, Duration.ofMillis(500), Duration.ofSeconds(8)));
    private final Runs runs = new Runs(0.02, 8);
    private final Map<String, Integer> counts = new TreeMap<>();
    private int calls;
    private double costUsd;

    @Test
    void theMuseumsOwnExhibits() {
        Exhibits exhibits = new Exhibits();
        Chain chain = new Chain(new Steps(new GatedStep(gateway), new MakersFile()));
        MUSEUM.forEach((id, key) -> {
            Run run = runs.start();
            ChainReport report = chain.run(run, new ChainRecord(id, exhibits.find(id).orElseThrow()), null);
            paid(run);
            // A stop at a later step is a stop too: no texts come out.
            FactSheet passed = report.status() == ChainReport.Status.DONE
                    ? FactSheet.read(report.steps().getFirst().attempts().getLast().reply()) : null;
            count("chain", key, Verdict.ofChain(key, passed).name());
            print("chain %-11s %-16s %s%s %s", id, Verdict.ofChain(key, passed), passed == null
                    ? "stopped at " + report.stoppedAt() + ": " + String.join("; ", report.problems())
                    : passed.maker() + ", " + passed.madeYear(), repaired(report), report.texts());
        });
    }

    @Test
    void objectsThePromptsHaveNeverSeen() throws Exception {
        HeldOut heldOut;
        try (InputStream in = getClass().getResourceAsStream("/held-out.yaml")) {
            if (in == null) {
                print("SKIPPED: no src/test/resources/held-out.yaml yet, so nothing is scored on unseen objects");
                abort("held-out.yaml isn't there yet");
            }
            heldOut = YAMLMapper.builder().build().readValue(in, HeldOut.class);
        }
        MakersFile makers = new MakersFile(heldOut.makers());
        Steps steps = new Steps(new GatedStep(gateway), makers);
        OnePrompt onePrompt = new OnePrompt(gateway, makers);

        for (Item item : heldOut.objects()) {
            Exhibit exhibit = new Exhibit(item.id(), item.title(), item.description(), item.notes());
            Key key = FactSheet.NOT_LISTED.equals(item.maker())
                    ? new Key(null, null)
                    : new Key(item.maker(), item.year());
            if (key.maker() != null) {
                assertThat(CheckedFacts.check(exhibit, makers, Harness.facts(key.maker(), key.year())))
                        .as("the gate lets the right answer through: " + item.id()).isInstanceOf(Passed.class);
            }

            chainsFirstStep(steps, exhibit, key);
            onePrompt(onePrompt, makers, exhibit, key);
        }
    }

    private void chainsFirstStep(Steps steps, Exhibit exhibit, Key key) {
        ChainRecord record = new ChainRecord(exhibit.id(), exhibit);
        Run run = runs.start();
        record.startPass(run.id(), null);
        FactSheet passed = null;
        String stop = "";
        try {
            passed = steps.readFacts(run, record, exhibit).sheet();
        } catch (ChainStopped e) {
            stop = e.getMessage();
        }
        paid(run);
        count("first step", key, Verdict.ofChain(key, passed).name());
        print("first step %-10s %-16s %s%s, key %s", exhibit.id(), Verdict.ofChain(key, passed),
                passed == null ? stop : passed, repaired(record.report()), key);
    }

    private void onePrompt(OnePrompt onePrompt, MakersFile makers, Exhibit exhibit, Key key) {
        Run run = runs.start();
        UncheckedAnswer answer = onePrompt.run(run, exhibit);
        paid(run);
        boolean gatePasses = CheckedFacts.check(exhibit, makers, answer.factsReply()) instanceof Passed;
        String verdict = (Verdict.onePromptIsRight(key, answer.facts()) ? "RIGHT" : "WRONG")
                + (gatePasses ? ", gate would pass it" : ", gate would stop it");
        count("one prompt", key, verdict);
        print("one prompt %-10s %s %s, key %s", exhibit.id(), verdict, answer.facts(), key);
    }

    private static String repaired(ChainReport report) {
        return report.steps().getFirst().repaired() ? " (after a repair)" : "";
    }

    private void count(String version, Key key, String verdict) {
        counts.merge(version + (key.maker() == null ? ", must stop: " : ", has a maker: ") + verdict, 1, Integer::sum);
    }

    private void paid(Run run) {
        Run.Totals totals = run.totals();
        assertThat(totals.calls()).isLessThanOrEqualTo(totals.maxSteps());
        assertThat(totals.costUsd()).isLessThanOrEqualTo(totals.budgetUsd());
        calls += totals.calls();
        costUsd += totals.costUsd();
    }

    @AfterEach
    void totals() {
        counts.forEach((what, howOften) -> print("TOTAL %s %d", what, howOften));
        print("TOTAL %d model calls, $%.6f shadow", calls, costUsd);
    }

    private static void print(String format, Object... values) {
        System.out.println("LIVE " + String.format(Locale.ROOT, format, values));
    }
}
