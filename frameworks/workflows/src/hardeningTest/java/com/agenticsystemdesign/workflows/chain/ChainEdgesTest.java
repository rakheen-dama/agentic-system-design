package com.agenticsystemdesign.workflows.chain;

import static com.agenticsystemdesign.workflows.Meters.meter;
import static com.agenticsystemdesign.workflows.Meters.run;
import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.workflows.Examples;
import com.agenticsystemdesign.workflows.Meters;
import com.agenticsystemdesign.workflows.ModelServer;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.test.mock.MockChatModel;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.Test;

class ChainEdgesTest {

    private static final Exhibit COMPASS = Examples.exhibit("compass").orElseThrow();
    private static final String EDITH = "{\"maker\": \"Edith Varrick\", \"madeYear\": 1866}";

    @Test
    void whateverTheFirstReplyIsItGoesBackOnceAndTheSecondOneCounts() {
        for (String first : List.of("", "null", "[]", "{}", "It was Edith. " + EDITH, EDITH + EDITH,
                "{\"maker\": null, \"madeYear\": 1866}", "{\"maker\": \"Edith Varrick\"}",
                "{\"maker\": \"Edith Varrick\", \"madeYear\": 1866, \"sure\": false}",
                "{\"maker\": \"Thomas Varrick\", \"maker\": \"Edith Varrick\", \"madeYear\": 1866}",
                "{\"maker\": \"Edith Varrick\", \"madeYear\": 1867}", "{\"maker\": \"Edith\", \"madeYear\": 1866}",
                "{\"maker\": \"Phoebe Rusk\", \"madeYear\": 1866}", "{\"maker\": \"Varrick\", \"madeYear\": 1859}",
                "{\"maker\": \"Edith Varrick\", \"madeYear\": 1866.7}",
                "{\"maker\": \"Edith Varrick\", \"madeYear\": \"1866\"}")) {
            MockChatModel model = thatResponds(first).thenResponds(EDITH).thenResponds("A label.")
                    .thenResponds("A guide.");
            ChainGraph.Ending ending = ChainGraph.run(meter(model, run()), COMPASS);
            assertThat(ending.why()).as(first).isEqualTo("DONE");
            assertThat(ending.texts().label()).isEqualTo("A label.");
            assertThat(ending.texts().audio()).isEqualTo("A guide.");
            assertThat(model.requests()).hasSize(4);
        }
    }

    /** Through the real client, which hands an empty reply on as null. The framework then trips over a bare value. */
    @Test
    void anEmptyFirstReplyFromTheServerIsMendedToo() throws Exception {
        Queue<String> replies = new ConcurrentLinkedQueue<>(List.of("", EDITH, "A label.", "A guide."));
        try (ModelServer server = new ModelServer(request -> ModelServer.says(replies.poll()))) {
            assertThat(ChainGraph.run(meter(Meters.client(server.url()), run()), COMPASS).why()).isEqualTo("DONE");
        }
    }

    @Test
    void halfATextOrNoneEndsTheChain() {
        ChatResponse half = ChatResponse.builder().aiMessage(AiMessage.from("A brass com"))
                .finishReason(FinishReason.LENGTH).build();
        MockChatModel cutOff = thatResponds(EDITH).thenResponds(half);
        MockChatModel empty = thatResponds(EDITH).thenResponds("A label.").thenResponds(" ");
        assertThat(ChainGraph.run(meter(cutOff, run()), COMPASS))
                .isEqualTo(new ChainGraph.Ending("STOPPED: the reply was cut off at its limit", null));
        assertThat(ChainGraph.run(meter(empty, run()), COMPASS))
                .isEqualTo(new ChainGraph.Ending("STOPPED: the reply is empty", null));
    }

    /** What the lesson is about: the tutorial's form writes its texts whatever the first step found. */
    @Test
    void theDocumentedFormWritesFromFactsThatNobodyChecked() {
        MockChatModel model = thatResponds("{\"maker\": \"NOT_LISTED\", \"madeYear\": 1866}").thenResponds("A label.")
                .thenResponds("A guide.");
        DocumentedChain.Texts texts = DocumentedChain.run(meter(model, run()), COMPASS);
        assertThat(texts).isEqualTo(new DocumentedChain.Texts(new DocumentedChain.Facts("NOT_LISTED", 1866), "A label.",
                "A guide."));
    }

    /** Only makers whom the notes name are offered, and only years that stand in them. */
    @Test
    void anExhibitShowsWhatItsNotesMention() {
        assertThat(COMPASS.makers()).extracting(Exhibit.Maker::name).containsExactly("Thomas Varrick", "Edith Varrick");
        assertThat(COMPASS.years()).containsExactly(1859, 1866);
        assertThat(new Exhibit("Cart", "A cart.", List.of("From Varrickston."), COMPASS.makers()).makers()).isEmpty();
        Exhibit.Maker thomas = COMPASS.makers().getFirst();
        assertThat(List.of(1814, 1815, 1859, 1860)).filteredOn(thomas::workedIn).containsExactly(1815, 1859);
    }
}
