package com.agenticsystemdesign.dataanalystagent.read;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelRequest;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.dataanalystagent.gateway.ScriptedModel;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import com.agenticsystemdesign.dataanalystagent.support.Readers;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the model can say about a question, and what code makes of it. */
class FigurePickerTest {

    private final ScriptedModel model = new ScriptedModel();
    private final FigurePicker picker = Readers.picker(model);

    @Test
    void theModelNamesFiguresFromTheList() {
        assertThat(pick("{\"figures\": [\"takings\", \"box_office\"]}")).contains(List.of("takings", "box_office"));
        assertThat(pick("{\"figures\": [\"takings\", \"takings\"]}")).contains(List.of("takings"));
        assertThat(pick("{\"figures\": []}")).contains(List.of());

        ModelRequest sent = model.received().getFirst();
        assertThat(sent.messages()).extracting(Message::role).containsExactly(Message.Role.SYSTEM, Message.Role.USER);
        assertThat(sent.messages().getLast().content())
                .startsWith("Figures:\n- takings: all the money that came in: tickets, snacks and booking fees, less")
                .contains("\n- takings_per_open_day: takings for each day a cinema was open\n\nQuestion: 100% %s?\n\n");
        assertThat(sent.responseSchema().at("/properties/figures/items/enum")).hasSize(10);
        assertThat(sent.maxOutputTokens()).isEqualTo(80);
        assertThat(sent.temperature()).isZero();
        assertThat(sent.think()).isFalse();
    }

    /** Never a guess and no second try: the desk asks the person. */
    @ParameterizedTest
    @ValueSource(strings = {"", "takings", "{\"figures\": [\"takings\"", "{\"figures\": [\"profit\"]}",
            "{\"figures\": [\"takings\", \"profit\"]}", "{\"figures\": \"takings\"}", "{\"figures\": [[\"takings\"]]}",
            "{\"figures\": null}",
            "{\"figure\": [\"takings\"]}", "[\"takings\"]", "{\"figures\": [\"takings\"]} or so"})
    void aReplyThatMakesNoSenseIsNoPick(String reply) {
        assertThat(pick(reply)).isEmpty();
        assertThat(model.received()).hasSize(1);
    }

    @Test
    void aReplyThatIsCutOffIsNoPickAndTheDeskAsks() {
        model.enqueue(request -> {
            ModelResponse whole = ScriptedModel.reply("{\"figures\": []}");
            return new ModelResponse(whole.model(), whole.content(), "", List.of(), FinishReason.LENGTH, whole.usage(),
                    0, -1, 0);
        });
        assertThat(picker.pick("What did we take last week?", run())).isEmpty();

        model.enqueueReply("no idea");
        assertThat(Readers.reader(model, Readers.FILMS).read("What did we take last week?", Readers.ALL,
                run())).isEqualTo(new Outcome.Ask("I can't tell which figure you mean.", false,
                List.of(new Option.WriteQuery())));
    }

    private Optional<List<String>> pick(String reply) {
        model.enqueueReply(reply);
        return picker.pick("100% %s?", run()).map(figures -> figures.stream().map(Figure::name).toList());
    }

    private static Run run() {
        return new Run("test", 1, 1);
    }
}
