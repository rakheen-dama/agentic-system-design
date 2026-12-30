package com.agenticsystemdesign.workflows.live;

import static com.agenticsystemdesign.workflows.Failures.documented;

import com.agenticsystemdesign.workflows.Examples;
import com.agenticsystemdesign.workflows.chain.ChainGraph;
import com.agenticsystemdesign.workflows.chain.DocumentedChain;
import com.agenticsystemdesign.workflows.chain.Exhibit;
import com.agenticsystemdesign.workflows.live.Grades.Grade;
import com.agenticsystemdesign.workflows.live.Measurement.Result;
import com.agenticsystemdesign.workflows.loop.DocumentedLoop;
import com.agenticsystemdesign.workflows.loop.NoticeGraph;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.parallel.DocumentedReview;
import com.agenticsystemdesign.workflows.parallel.ReviewGraph;
import com.agenticsystemdesign.workflows.route.DocumentedRoute;
import com.agenticsystemdesign.workflows.route.RouteGraph;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The seven tables: what is asked, which versions answer at which temperature and how often, and the right answers. */
final class Sets {

    /** @param temperature of each agent, in words. The provider's own is what LangChain4j's examples run at */
    record Version<T>(String name, String temperature, int times, BiFunction<T, MeteredModel, Object> ask) { }

    /** @param inputs by the name that the table shows */
    record Cases<T>(String name, Map<String, T> inputs, List<Version<T>> versions, Grader<T> grader) {

        Grade grade(Result result, Map<String, String> readersGrades) {
            return result.threw() != null ? Grades.noResult(result, result.threw())
                    : grader.grade(inputs.get(result.input()), result, readersGrades);
        }
    }

    interface Grader<T> {
        /** @param readersGrades by the text's id: the false words in it, or nothing. Only the notices need them */
        Grade grade(T input, Result result, Map<String, String> readersGrades);
    }

    /**
     * @param team   CLASSES, ROOMS, INFO, PAYMENTS or ASK
     * @param cancel the booking that the words name, or null
     */
    record Message(String text, String team, String cancel) { }

    /** @param maker NOT_LISTED if the maker isn't in the file: then only stopping is right */
    record Item(String id, String kind, String title, String description, List<String> notes, String maker,
                Integer year) { }

    /** @param right whether the draft that the loop starts from is right */
    record Start(String id, boolean right) {
        Examples.Draft draft() {
            return Examples.draft(id).orElseThrow();
        }
    }

    private record Messages(List<String> thursday, List<Message> heldOut) { }

    private record HeldOut(List<Exhibit.Maker> makers, List<Item> objects) { }

    private static final String PROVIDERS = "the provider's";

    private Sets() { }

    static List<Cases<?>> all() {
        return List.of(thursday(), heldOutMessages(), heldOutObjects(), compass(), contract(), rightNotices(),
                faultyNotices());
    }

    static Cases<Message> thursday() {
        return routes("thursday", 8, read("/messages.yaml", Messages.class).thursday().stream()
                .map(text -> new Message(text, "ASK", null)).toList());
    }

    static Cases<Message> heldOutMessages() {
        return routes("held-out-messages", 1, read("/messages.yaml", Messages.class).heldOut());
    }

    private static Cases<Message> routes(String name, int times, List<Message> messages) {
        String temperature = "router 0, desk " + PROVIDERS;
        return new Cases<>(name, named(messages, message -> message.text() + " [" + message.team() + "]"), List.of(
                new Version<>("the tutorial's", temperature, times, (message, model) ->
                        DocumentedRoute.run(DocumentedRoute.Tutorial.class, model, message.text())),
                new Version<>("the rival", temperature, times, (message, model) ->
                        DocumentedRoute.run(DocumentedRoute.Rival.class, model, message.text())),
                new Version<>("ours", temperature, times, (message, model) ->
                        RouteGraph.run(model, message.text(), null))),
                (message, result, none) -> Grades.route(message, result));
    }

    static Cases<Item> heldOutObjects() {
        HeldOut heldOut = read("/objects.yaml", HeldOut.class);
        return new Cases<>("held-out-objects", named(heldOut.objects(), item -> item.id() + " ["
                + (item.year() == null ? "nobody" : item.maker() + " " + item.year()) + "]"), List.of(new Version<>("ours", "0", 1, (item, model) ->
                ChainGraph.run(model, new Exhibit(item.title(), item.description(), item.notes(), heldOut.makers())))),
                (item, result, none) -> Grades.chain(item, result));
    }

    static Cases<Exhibit> compass() {
        return new Cases<>("compass", Map.of("compass [Edith Varrick 1866]", Examples.exhibit("compass").orElseThrow()),
                List.of(new Version<>("the tutorial's", PROVIDERS, 8, (exhibit, model) ->
                                documented(() -> DocumentedChain.run(model, exhibit))),
                        new Version<>("ours", "0", 1, (exhibit, model) -> ChainGraph.run(model, exhibit))),
                (exhibit, result, none) -> Grades.label("Edith Varrick", 1866, result));
    }

    /** The tutorial's also once at 0: what it misses at the provider's temperature isn't the fault of its form. */
    static Cases<String> contract() {
        List<String> planted = List.of("1.2", "3.2", "5.1");
        return new Cases<>("contract", Map.of("contract " + planted, Examples.CONTRACT), List.of(
                new Version<>("the tutorial's", PROVIDERS, 8, (text, model) ->
                        documented(() -> DocumentedReview.run(model, text, null))),
                new Version<>("the tutorial's", "0", 1, (text, model) ->
                        documented(() -> DocumentedReview.run(model, text, 0.0))),
                new Version<>("ours", "0", 1, (text, model) -> ReviewGraph.run(model, text))),
                (text, result, none) -> Grades.review(planted, result));
    }

    static Cases<Start> rightNotices() {
        return notices("right-notices", List.of(new Start("cards-good-plain", true), new Start("tolm-good", true)),
                List.of(new Version<>("the tutorial's", PROVIDERS, 8, (start, model) -> documented(() ->
                        DocumentedLoop.run(model, start.draft().notice(), start.draft().first()))), ourLoop()));
    }

    static Cases<Start> faultyNotices() {
        return notices("faulty-notices", List.of(new Start("skerra-refund", false),
                new Start("cards-hold-boats", false), new Start("spring-nothing-lost", false)), List.of(ourLoop()));
    }

    private static Version<Start> ourLoop() {
        return new Version<>("ours", "critic 0, reviser 0.7", 8, (start, model) ->
                NoticeGraph.run(model, start.draft().notice(), start.draft().first()));
    }

    private static Cases<Start> notices(String name, List<Start> starts, List<Version<Start>> versions) {
        return new Cases<>(name, named(starts, Start::id), versions, Grades::notice);
    }

    private static <T> Map<String, T> named(List<T> inputs, Function<T, String> name) {
        Map<String, T> named = new LinkedHashMap<>();
        inputs.forEach(input -> named.put(name.apply(input), input));
        return named;
    }

    private static <T> T read(String file, Class<T> type) {
        return YAMLMapper.builder().build().readValue(Sets.class.getResourceAsStream(file), type);
    }
}
