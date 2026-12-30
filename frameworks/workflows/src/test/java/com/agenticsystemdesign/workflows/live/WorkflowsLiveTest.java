package com.agenticsystemdesign.workflows.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.workflows.Examples;
import com.agenticsystemdesign.workflows.chain.ChainGraph;
import com.agenticsystemdesign.workflows.chain.DocumentedChain;
import com.agenticsystemdesign.workflows.chain.Exhibit;
import com.agenticsystemdesign.workflows.live.Grades.Trap;
import com.agenticsystemdesign.workflows.live.Measurement.Result;
import com.agenticsystemdesign.workflows.live.Measurement.Version;
import com.agenticsystemdesign.workflows.loop.DocumentedLoop;
import com.agenticsystemdesign.workflows.loop.NoticeGraph;
import com.agenticsystemdesign.workflows.metered.AgentProperties;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.metered.Run;
import com.agenticsystemdesign.workflows.parallel.DocumentedReview;
import com.agenticsystemdesign.workflows.parallel.ReviewGraph;
import com.agenticsystemdesign.workflows.route.DocumentedRoute;
import com.agenticsystemdesign.workflows.route.RouteGraph;
import dev.langchain4j.model.chat.ChatModel;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * What the README's tables say, measured again with the local model. How good the answers are is reported, not
 * demanded: a test fails only if the model can't be asked. Each table is also written to build/live.
 *
 * <pre>./gradlew :frameworks:workflows:liveTest --tests '*heldOutMessages'</pre>
 */
@Tag("live")
@SpringBootTest(webEnvironment = WebEnvironment.NONE, properties = "logging.level.com.agenticsystemdesign=error")
class WorkflowsLiveTest {

    private static final Path FOLDER = Path.of("build/live");

    record Asked(String text, String team) { }

    record Messages(List<String> thursday, List<Asked> heldOut) { }

    record Item(String id, String kind, String title, String description, List<String> notes, String maker,
                Integer year) { }

    record HeldOut(List<Exhibit.Maker> makers, List<Item> objects) { }

    record Case(Exhibit exhibit, String key) { }

    @Autowired private ChatModel client;
    @Autowired private AgentProperties agent;
    private String model;

    @BeforeEach
    void theModelIsThere() {
        model = describe(agent.ollama().baseUrl(), agent.model().name());
    }

    @Test
    void thursdayInFiveWordings() throws Exception {
        Map<String, Asked> wordings = new LinkedHashMap<>();
        read("/messages.yaml", Messages.class).thursday().forEach(text -> wordings.put(text, new Asked(text, "ASK")));
        measure("thursday", 8, wordings, routers());
    }

    @Test
    void heldOutMessages() throws Exception {
        Map<String, Asked> messages = new LinkedHashMap<>();
        read("/messages.yaml", Messages.class).heldOut().forEach(asked ->
                messages.put(asked.text() + " [" + asked.team() + "]", asked));
        measure("held-out-messages", 1, messages, routers());
    }

    private static Map<String, Version<Asked>> routers() {
        Map<String, Version<Asked>> routers = new LinkedHashMap<>();
        routers.put("the tutorial's", (asked, model, run) -> Grades.route(asked.team(),
                DocumentedRoute.run(DocumentedRoute.Tutorial.class, model, asked.text()), run));
        routers.put("the rival", (asked, model, run) -> Grades.route(asked.team(),
                DocumentedRoute.run(DocumentedRoute.Rival.class, model, asked.text()), run));
        routers.put("ours", (asked, model, run) -> Grades.route(asked.team(),
                RouteGraph.run(model, asked.text(), null), run));
        return routers;
    }

    @Test
    void heldOutObjects() throws Exception {
        HeldOut heldOut = read("/objects.yaml", HeldOut.class);
        Map<String, Case> objects = new LinkedHashMap<>();
        for (Item item : heldOut.objects()) {
            String key = item.maker().equals("NOT_LISTED") ? "NOBODY" : item.maker() + " " + item.year();
            objects.put(item.id() + " [" + key + "]", new Case(new Exhibit(item.title(),
                    item.description(), item.notes(), heldOut.makers()), key));
        }
        measure("held-out-objects", 1, objects, Map.of("ours", (item, model, run) ->
                Grades.chain(item.key(), ChainGraph.run(model, item.exhibit()), run)));
    }

    @Test
    void compass() throws Exception {
        measure("compass", 8, Map.of("compass [Edith Varrick]", Examples.exhibit("compass").orElseThrow()),
                Map.of("the tutorial's", (exhibit, model, run) ->
                        Grades.label("Edith Varrick", DocumentedChain.run(model, exhibit).label())));
    }

    @Test
    void contract() throws Exception {
        List<String> planted = List.of("1.2", "3.2", "5.1");
        Map<String, String> contract = Map.of("contract " + planted, Examples.CONTRACT);
        measure("contract-ours", 1, contract, Map.of("ours", (text, model, run) ->
                Grades.review(planted, ReviewGraph.run(model, text), run)));
        measure("contract-tutorial", 8, contract, Map.of("the tutorial's", (text, model, run) ->
                Grades.review(planted, DocumentedReview.run(model, text), run)));
    }

    @Test
    void rightNoticesInTheTutorialsLoop() throws Exception {
        measure("right-notices-tutorial", 8, drafts("cards-good-plain", "tolm-good"),
                Map.of("the tutorial's", (id, model, run) -> {
                    Examples.Draft draft = Examples.draft(id).orElseThrow();
                    DocumentedLoop.Ending ending = DocumentedLoop.run(model, draft.notice(), draft.first());
                    return Grades.notice(draft, traps(id), ending.text(), true, "score " + ending.score()
                            + (ending.score() >= 0.8 ? ": enough" : ": rounds used up"));
                }));
    }

    @Test
    void rightNoticesInOurs() throws Exception {
        measure("right-notices-ours", 8, drafts("cards-good-plain", "tolm-good"), Map.of("ours", this::ourLoop));
    }

    @Test
    void noticesWithAFault() throws Exception {
        measure("faulty-notices-ours", 8, drafts("skerra-refund", "cards-hold-boats", "spring-nothing-lost"),
                Map.of("ours", this::ourLoop));
    }

    private Grades.Grade ourLoop(String id, MeteredModel model, Run run) {
        Examples.Draft draft = Examples.draft(id).orElseThrow();
        NoticeGraph.Ending ending = NoticeGraph.run(model, draft.notice(), draft.first());
        if (ending.why().startsWith("STOPPED") && Grades.noResult(run, "").outcome() == Outcome.CALL_FAILED) {
            return Grades.noResult(run, ending.why());
        }
        return Grades.notice(draft, traps(id), ending.text(), ending.why().equals("PASSED"), ending.why());
    }

    private static Map<String, String> drafts(String... ids) {
        Map<String, String> drafts = new LinkedHashMap<>();
        for (String id : ids) {
            drafts.put(id, id);
        }
        return drafts;
    }

    static List<Trap> traps(String id) {
        JsonNode traps = read("/traps.yaml", JsonNode.class).path(id);
        assertThat(traps.isEmpty()).as("patterns for " + id).isFalse();
        List<Trap> all = new ArrayList<>();
        traps.forEach(trap -> all.add(new Trap(trap.path("says").asString(), trap.path("unless").asString(null))));
        return all;
    }

    private <T> void measure(String set, int times, Map<String, T> inputs, Map<String, Version<T>> versions)
            throws Exception {
        List<Result> results = new Measurement(client, agent, FOLDER).measure(set, times, inputs, versions);
        List<String> table = Measurement.table("%s: %s, %s".formatted(set, model, LocalDate.now()), results);
        Files.write(FOLDER.resolve(set + ".txt"), table);
        table.forEach(System.out::println);
        assertThat(results).hasSize(times * inputs.size() * versions.size())
                .as("a model call failed, so this is no measurement")
                .noneMatch(one -> one.outcome() == Outcome.CALL_FAILED);
    }

    private static <T> T read(String file, Class<T> type) {
        return YAMLMapper.builder().build().readValue(WorkflowsLiveTest.class.getResourceAsStream(file), type);
    }

    /** Which weights, on which Ollama. The address can hold a password, so of an error only its class is told. */
    static String describe(String baseUrl, String model) {
        for (JsonNode one : ask(baseUrl + "/api/tags").path("models")) {
            if (one.path("name").asString("").equals(model)) {
                return "%s (%.12s) on Ollama %s".formatted(model, one.path("digest").asString(""),
                        ask(baseUrl + "/api/version").path("version").asString(""));
            }
        }
        throw new IllegalStateException("Ollama doesn't have " + model);
    }

    private static JsonNode ask(String url) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return JsonMapper.shared().readTree(http.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString()).body());
        } catch (Exception e) {
            throw new IllegalStateException("no answer from Ollama, so nothing is measured: is it running, and is "
                    + "OLLAMA_BASE_URL right? " + e.getClass().getSimpleName());
        }
    }
}
