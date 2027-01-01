package com.agenticsystemdesign.multiagentcoordination;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the two models were asked while the prompts were written (scripts in tasks/course-modules), and what they answered.
 * The module has to send the same words, or the numbers say nothing about it, and come to the same plans.
 */
class RecordedRunsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode RECORDED = read();

    private static JsonNode read() {
        try (InputStream file = RecordedRunsTest.class.getResourceAsStream("/recorded-runs.json")) {
            return JSON.readTree(file);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void theFilmedLettersFirstRequestsAreTheMeasuredOnesWordForWord() {
        Evening evening = new Evening().otherwise(request -> "");
        evening.plan(Version.TEAM);
        Evening reader = new Evening(recorded("E1").path("letter").asString(), party(recorded("E1"))).otherwise(request -> "");
        reader.plan(Version.ONE_READER);

        for (Part part : Part.values()) {
            assertThat(whole(evening.asked(part).getFirst())).isEqualTo(RECORDED.at("/whole/" + part).asString());
        }
        assertThat(whole(reader.asked("reader").getFirst())).isEqualTo(RECORDED.at("/whole/reader").asString());
    }

    /** An unknown request has no answer here, and its part would end open. */
    @Test
    void everyRecordedRunIsAskedTheSameAndEndsTheSame() {
        List<String> different = new ArrayList<>();
        int requests = 0;
        for (JsonNode run : RECORDED.path("plans")) {
            Map<String, String> replies = new HashMap<>();
            run.path("calls").forEach(call -> replies.put(call.path("hash").asString(), call.path("reply").asString()));
            List<String> asked = run.path("calls").valueStream().map(call -> call.path("who").asString()).toList();
            Evening evening = new Evening(run.path("letter").asString(), party(run))
                    .comeBack(run.path("comeBack").valueStream().map(JsonNode::asString).filter(asked::contains)
                            .map(part -> Part.valueOf(part.toUpperCase(Locale.ROOT))).toArray(Part[]::new))
                    .otherwise(request -> {
                        String reply = replies.get(hash(whole(request)));
                        if (reply == null) {
                            throw new AssertionError("never asked: " + whole(request));
                        }
                        return reply;
                    });
            Plan plan = evening.plan(Version.valueOf(run.path("version").asString()));
            requests += evening.model.received().size();
            String name = "%s %s %s".formatted(run.path("run").asString(), run.path("case").asString(),
                    run.path("version").asString());
            if (evening.model.received().size() != asked.size() || !end(plan).equals(run.path("end"))) {
                different.add("%s: %d calls of %d, %s and not %s".formatted(name, evening.model.received().size(), asked.size(),
                        end(plan), run.path("end")));
            }
        }
        assertThat(different).isEmpty();
        assertThat(requests).isGreaterThan(200);
    }

    private static JsonNode recorded(String id) {
        return StreamSupport.stream(RECORDED.path("plans").spliterator(), false)
                .filter(run -> run.path("case").asString().equals(id)).findFirst().orElseThrow();
    }

    private static Party party(JsonNode run) {
        JsonNode party = run.path("party");
        return new Party(party.path("guests").asInt(), party.path("opens").asInt(), party.path("ends").asInt(),
                party.path("budget").asInt());
    }

    /** In the words of the scripts that made the recordings. */
    private static ObjectNode end(Plan plan) {
        ObjectNode end = JSON.createObjectNode();
        for (Part part : List.of(Part.MUSIC, Part.SUPPER, Part.GAMES)) {
            ArrayNode one = JSON.createArrayNode();
            plan.bookings().stream().filter(booking -> booking.part() == part).forEach(booking -> one.add("PLANNED")
                    .add(booking.entry().id()).add(booking.room().name()).add(booking.start()));
            if (plan.missing().get(part) != null) {
                one.add(!plan.missing().get(part).wanted() ? "NOT_WANTED"
                        : plan.missing().get(part).reason().equals("no answer that can be read") ? "UNREADABLE" : "CANT");
            }
            end.set(part.toString(), one);
        }
        return end;
    }

    private static String whole(ModelRequest request) {
        ObjectNode whole = JSON.createObjectNode();
        ArrayNode messages = whole.putArray("messages");
        request.messages().forEach(message -> messages.addArray().add(message.role().name().toLowerCase(Locale.ROOT))
                .add(message.content()));
        whole.set("schema", request.responseSchema());
        return whole.toString();
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
