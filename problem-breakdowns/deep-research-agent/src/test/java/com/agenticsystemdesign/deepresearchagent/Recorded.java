package com.agenticsystemdesign.deepresearchagent;

import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One question that was asked of a real model on 2027-01-01: every reply, what came of it, and the report, as the probe's
 * Python works them out. {@code recorded.py} in the probe's folder writes the file.
 *
 * @param file    the run it comes from, such as {@code r1-4b}
 * @param id      the question and its wording, such as {@code S2/1}
 * @param saved   the rows, the answer, the report and the replies. A reply is named by a hash of its request
 */
public record Recorded(String file, String id, Question question, LocalDate day, FrozenWeb web, JsonNode saved) {

    public static final LocalDate SINCE = LocalDate.of(2018, 1, 1);
    public static final JsonMapper JSON = JsonMapper.builder().build();
    public static final List<Recorded> ALL = read("/recorded/readings.json").valueStream().map(Recorded::of).toList();

    public static Recorded of(String file, String id) {
        return ALL.stream().filter(one -> one.file.equals(file) && one.id.equals(id)).findFirst().orElseThrow();
    }

    /** What qwen3.5:4b proposed for the street lights. */
    public static String proposals() {
        try (InputStream in = Recorded.class.getResourceAsStream("/recorded/proposals.jsonl")) {
            return JSON.readTree(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().findFirst().orElseThrow())
                    .path("text").asString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static JsonNode read(String resource) {
        try (InputStream in = Recorded.class.getResourceAsStream(resource)) {
            return JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Recorded of(JsonNode run) {
        Question question = new Question(run.path("question").asString(),
                run.path("percent").asBoolean() ? Kind.PERCENT : Kind.YES_NO,
                run.path("words").valueStream().map(JsonNode::asString).toList());
        return new Recorded(run.path("file").asString(), run.path("case").asString() + "/" + run.path("q").asInt(), question,
                LocalDate.parse(run.path("day").asString()),
                run.path("leftOut").asBoolean() ? StreetLights.WEB : StreetLights.WITH_ORDERS, run);
    }

    @Override
    public String toString() {
        return file + " " + id;
    }
}
