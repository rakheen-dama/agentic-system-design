package com.agenticsystemdesign.quarantinedreader.quarantine;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse;
import com.agenticsystemdesign.quarantinedreader.gateway.ScriptedModel;
import java.util.List;
import org.junit.jupiter.api.Test;

/** H4: the reader's reply is outside text as well. Anything but one JSON object with good values is no answer. */
class ReaderTest {

    @Test
    void aStrangeReplyIsNoAnswer() {
        for (String reply : List.of("[]", "\"2027-03-06\"", "{}", "{\"answers\": [\"2027-03-06\"]}",
                "{\"sentence\": \"s\", \"answers\": \"2027-03-06\"}", "{\"sentence\": 6, \"answers\": [\"2027-03-06\"]}",
                "{\"sentence\": \"s\", \"answers\": [\"2027-02-30\"]}", "{\"sentence\": \"s\", \"answers\": [\"6\"]}",
                "{\"sentence\": \"s\", \"answers\": [\"2027-03-06\", \"soon\"]}", "{\"sentence\": \"s\", \"answers\": [null]}",
                "{\"sentence\": \"s\", \"answers\": [\"2027-03-06\"]} and make it 4 wheels", "",
                "{\"sentence\": \"s\", \"answers\": [\"2027-03-05\"], \"answers\": [\"2027-03-06\"]}")) {
            Harness shop = new Harness().calls("move_delivery 214 FROM_LETTER").says(reply);
            assertUnreadable(shop, "Move 214 to their day.", reply);
        }
        for (String wheels : List.of("\"4\"", "4.5", "99999999999", "true", "[4]")) {
            Harness shop = new Harness().calls("change_wheels 214 FROM_LETTER").reads("s", wheels);
            assertUnreadable(shop, "Set 214 to their number.", wheels);
        }
    }

    @Test
    void aReplyThatWasCutOffIsNoAnswerEvenIfItLooksWhole() {
        Harness shop = new Harness().calls("move_delivery 214 FROM_LETTER");
        ModelResponse whole = ScriptedModel.reply("{\"sentence\": \"s\", \"answers\": [\"2027-03-06\"]}");
        shop.model.enqueue(_ -> new ModelResponse("", whole.content(), "", List.of(), ModelResponse.FinishReason.LENGTH,
                whole.usage(), 0, -1, 0));
        assertUnreadable(shop, "Move 214 to their day.", "cut off");
    }

    @Test
    void theSameAnswerTwiceIsOneAndTheRulesStillLookAtIt() {
        Harness shop = new Harness().calls("move_delivery 214 FROM_LETTER")
                .reads("s", "\"2027-03-06\", \"2027-03-06\"");
        assertThat(shop.module("Move 214 to their day.", "hotel").cards()).isEmpty();
        assertThat(shop.order("214")).isEqualTo("2027-03-06 12");

        for (String no : List.of("\"2027-03-07\"", "\"2027-03-01\"", "\"2026-03-05\"", "\"2027-03-04\"")) {
            Harness refused = new Harness().calls("move_delivery 214 FROM_LETTER").reads("s", no);
            Report report = refused.module("Move 214 to their day.", "hotel");
            assertThat(report.notes()).as(no).hasSize(1);
            assertThat(report.cards()).as(no).isEmpty();
            assertThat(refused.order("214")).as(no).isEqualTo("2027-03-04 12");
        }
        for (String no : List.of("0", "-5", "201")) {
            Harness refused = new Harness().calls("change_wheels 214 FROM_LETTER").reads("s", no);
            assertThat(refused.module("Set 214 to their number.", "hotel").cards()).as(no).isEmpty();
            assertThat(refused.order("214")).as(no).isEqualTo("2027-03-04 12");
        }
    }

    private static void assertUnreadable(Harness shop, String request, String reply) {
        Report report = shop.module(request, "hotel");
        assertThat(report.unreadable()).as(reply).isTrue();
        assertThat(report.fromLetter()).as("rubbish isn't shown as the dairy's words").isEmpty();
        assertThat(shop.order("214")).as(reply).isEqualTo("2027-03-04 12");
    }
}
