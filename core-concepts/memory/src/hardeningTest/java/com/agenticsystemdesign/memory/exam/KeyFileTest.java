package com.agenticsystemdesign.memory.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The held-out set runs once: one slip of the pen in its keys would be a wrong number in the README. */
class KeyFileTest {

    @Test
    void theSampleIsFineAndAFileThatIsNotThereIsNone() throws Exception {
        assertThat(KeyFile.read(sample()).customers()).hasSize(1);
        assertThat(ExamSet.read("/nowhere.yaml")).isEmpty();
    }

    @Test
    void everySlipIsFoundBeforeAModelSeesTheSet() throws Exception {
        String ask = "\"How do I get in?\", kind: today, accept: [\"5150\"], reject: [\"boathouse\"]";
        refused(ask, ask.replace("5150", "5510"), "How do I get in?: no message has \"5510\"");
        refused(ask, ask.replace("boathouse\"]", "boat house\"]"), "How do I get in?: no message has \"boat house\"");
        refused(ask, ask.replace("boathouse", "515"), "How do I get in?: \"5150\" is accepted and rejected");
        refused(ask, ask.replace("[\"5150\"]", "[]"), "How do I get in?, accept: it has to be a list with something");
        refused(ask, ask.replace("5150", " "), "How do I get in?, accept: \" \" is no text");
        refused(ask, ask.replace("\"5150\"", "5150"), "How do I get in?, accept: 5150 is no text. Put it in quotes");
        refused(ask, ask.replace("[\"5150\"]", "[\"5150\", \"5150\"]"), "How do I get in?, accept: twice: 5150");
        refused(ask, ask.replace("[\"5150\"]", "none"), "How do I get in?: accept: none belongs to unknown");
        refused(ask, ask.replace("[\"5150\"]", "nobody"), "How do I get in?, accept: it has to be a list");
        refused(ask, ask.replace("accept: [\"5150\"], ", ""), "How do I get in?: accept is missing");
        refused(ask, ask.replace("reject", "rejects"), "How do I get in?: there is no field rejects");
        refused(ask, ask.replace("[\"boathouse\"]", "\"boathouse\""), "How do I get in?, reject: it has to be a list");
        refused(ask, ask.replace("get in", "get in, by the 5150"), "\"5150\" stands in the question");
        refused(ask, ask.replace("today", "now"), "How do I get in?: kind is today, past, other or unknown");
        refused(ask, ask.replace("How do I get in?", "Where was  the KEY in March?"), "Ines Corrie, questions: twice:");
        refused(ask, ask.replace("How do I", "x".repeat(200)), "a question has 1 to 200 bytes");
        refused("What pitch does she want?\", kind: unknown, accept: none", "What pitch does she want?\", kind: unknown, "
                + "accept: [\"432\"]", "What pitch does she want?: accept: none belongs to unknown");

        String now = "ACCESS: {accept: [\"5150\"], reject: [\"hangs\"]}";
        refused(now, now.replace("hangs", "boathouse"), "ACCESS: no sentence has accepted words and no rejected ones");
        refused(now, now.replace("5150", "9999"), "Ines Corrie, ACCESS: no message has \"9999\"");
        refused(now, "ACCESS: nobody", "Ines Corrie, ACCESS: it needs the fields [accept]");
        String gone = "PARKING: {gone: [\"built over\"]}";
        refused(gone, "PARKING: {gone: []}", "PARKING, gone: it has to be a list with something in it");
        refused(gone, "PARKING: {gone: \"built over\"}", "PARKING, gone: it has to be a list");
        refused(gone, "PARKING: {gone: [\"torn down\"]}", "PARKING, gone: no message has \"torn down\"");
        refused(gone, "PARKING: {gone: [\"built over\"], accept: [\"smithy\"]}", "PARKING, gone: there is no field accept");
        refused(gone, "PARKING: {gone: [\"built over\"], reject: []}", "PARKING, gone: there is no field reject");
        refused(ask, ask.replace("reject: [", "gone: ["), "How do I get in?: there is no field gone");
        refused("PITCH: none", "PITSCH: none", "now: PITCH is missing");
        refused("PITCH: none", "PITSCH: none", "now: there is no field PITSCH");
        refused("PITCH: none", "PIANO: none", "it can't be read: Duplicate");
        refused("PITCH: none", "PITCH: none\n      TASTE: none", "now: there is no field TASTE");

        refused("2026-05-10", "2026-05-32", "a message needs a day such as 2026-02-03");
        refused("name: Ines Corrie", "name: 7", "a customer's name: 7 is no text");
        refused("    messages:", "    letters:", "messages is missing");
        refused("My aunt tunes hers to 432, can you believe it?", "This is one of many. ".repeat(21), "more than 20");
        refused("My aunt tunes hers to 432, can you believe it?", "[]", "Ines Corrie: a message has no sentence: []");
        refused("My aunt tunes hers to 432, can you believe it?", "The piano is at 7 Lantern Steps. The key hangs in the "
                + "boathouse.", "Ines Corrie, messages: twice:");
        assertThatThrownBy(() -> KeyFile.read("customers: []")).hasMessageContaining("a list with something in it");
        assertThatThrownBy(() -> KeyFile.read("")).hasMessageContaining("the file: it needs the fields [customers]");
        String ines = sample().substring(sample().indexOf("  - name"));
        assertThatThrownBy(() -> KeyFile.read("customers:\n" + ines + ines)).hasMessageContaining(
                "customers: twice: Ines Corrie");
    }

    /** What the answers rest on, and what only their grades do. */
    @Test
    void aChangedKeyIsNoChangedQuestion() throws Exception {
        ExamSet before = KeyFile.read(sample());
        ExamSet key = KeyFile.read(sample().replace("reject: [\"boathouse\"]", "reject: [\"hangs\"]"));
        assertThat(key.hash()).isNotEqualTo(before.hash());
        assertThat(key.askedHash()).isEqualTo(before.askedHash());
        assertThat(KeyFile.read(sample().replace("gone: [\"built over\"]", "gone: [\"smithy's yard has\"]")).askedHash())
                .as("the perfect reader goes by it").isNotEqualTo(before.askedHash());
        assertThat(KeyFile.read(sample().replace("in March?", "in April?")).askedHash()).isNotEqualTo(before.askedHash());
        assertThat(KeyFile.read(sample().replace("# The format", "# A format")).hash()).isEqualTo(before.hash());
    }

    private static void refused(String words, String instead, String why) throws Exception {
        assertThat(sample()).contains(words);
        assertThatThrownBy(() -> KeyFile.read(sample().replace(words, instead))).as(instead)
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no model has seen this key file")
                .hasMessageContaining(why);
    }

    private static String sample() throws Exception {
        try (InputStream in = KeyFileTest.class.getResourceAsStream("/sample.yaml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
