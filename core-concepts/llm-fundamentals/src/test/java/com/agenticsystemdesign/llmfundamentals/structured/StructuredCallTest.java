package com.agenticsystemdesign.llmfundamentals.structured;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.llmfundamentals.AgentProperties.Price;
import com.agenticsystemdesign.llmfundamentals.AgentProperties.Retry;
import com.agenticsystemdesign.llmfundamentals.budget.PriceTable;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.gateway.DefaultModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;
import com.agenticsystemdesign.llmfundamentals.gateway.ScriptedModel;
import com.agenticsystemdesign.llmfundamentals.structured.PlaceExtractor.Mode;
import jakarta.validation.Validation;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Component 6: each layer catches what the one before it can't, and a retry shows the model its mistake. */
class StructuredCallTest {

    private final ScriptedModel model = new ScriptedModel(8192);
    private final RunBudget budget = new RunBudget(1.0, 8);
    private final StructuredCall structured = new StructuredCall(
            new DefaultModelGateway(model, budget, new PriceTable(Map.of("scripted", Price.ZERO)),
                    new Retry(1, Duration.ZERO, Duration.ZERO), d -> { }),
            Validation.buildDefaultValidatorFactory().getValidator());
    private final PlaceExtractor extractor = new PlaceExtractor(structured);

    @Test
    void aSchemaGoesToTheProviderOnlyInSchemaMode() {
        model.enqueueReply("{\"city\":\"Lyon\",\"country\":\"France\"}")
                .enqueueReply("{\"city\":\"Lyon\",\"country\":\"France\"}");

        extractor.extract("r", "Meet me in Lyon", Mode.SCHEMA, 0);
        extractor.extract("r", "Meet me in Lyon", Mode.PROMPT_ONLY, 0);

        assertThat(model.received().get(0).responseSchema()).isEqualTo(Schemas.PLACE);
        assertThat(model.received().get(1).responseSchema()).isNull();
    }

    @Test
    void proseAroundTheJsonIsRejected() {
        model.enqueueReply("Sure! Here is the JSON:\n```json\n{\"city\":\"Lyon\",\"country\":\"France\"}\n```");

        var result = extractor.extract("r", "Meet me in Lyon", Mode.PROMPT_ONLY, 0);

        assertThat(result.ok()).isFalse();
        assertThat(result.attempts().getFirst().errors().getFirst()).startsWith("not valid JSON");
    }

    @Test
    void aMissingFieldIsCaughtByValidationAndTheRetryShowsTheModelWhy() {
        model.enqueueReply("{\"city\":\"Lyon\",\"country\":\"\"}")
                .enqueueReply("{\"city\":\"Lyon\",\"country\":\"France\"}");

        var result = extractor.extract("r", "Meet me in Lyon", Mode.SCHEMA, 1);

        assertThat(result.ok()).isTrue();
        assertThat(result.attempts()).hasSize(2);
        ModelRequest retry = model.received().get(1);
        assertThat(retry.messages().getLast().content()).contains("rejected").contains("country");
    }

    @Test
    void validJsonThatMakesNoSenseIsCaughtByTheSemanticCheck() {
        model.enqueueReply("{\"city\":\"Paris\",\"country\":\"Germany\"}");

        var result = extractor.extract("r", "I'm flying to Paris, Germany", Mode.SCHEMA, 0);

        assertThat(result.ok()).isFalse();
        assertThat(result.attempts().getFirst().errors()).containsExactly("Paris is in France, not Germany");
    }

    @Test
    void retriesStopAtTheLimitAndEachOneIsAModelCall() {
        for (int i = 0; i < 3; i++) {
            model.enqueueReply("not json");
        }

        var result = extractor.extract("r", "x", Mode.SCHEMA, 2);

        assertThat(result.ok()).isFalse();
        assertThat(result.attempts()).hasSize(3);
        assertThat(budget.totals("r").orElseThrow().calls()).isEqualTo(3);
    }

    @Test
    void aJsonNullReplyIsRejectedAndRetried() {
        // CodeRabbit: "null" parsed to Java null with no error, so the call ended without a retry.
        model.enqueueReply("null").enqueueReply("{\"city\":\"Lyon\",\"country\":\"France\"}");

        var result = extractor.extract("r", "Lyon", Mode.SCHEMA, 1);

        assertThat(result.ok()).isTrue();
        assertThat(result.attempts().getFirst().errors()).containsExactly("the reply was JSON null, not a Place");
    }

    @Test
    void aRetryThatNoLongerFitsTheWindowIsRefusedBeforeItIsSent() {
        // CodeRabbit: only the first request was checked; each retry appends the reply and the errors.
        ScriptedModel small = new ScriptedModel(300);
        StructuredCall tight = new StructuredCall(new DefaultModelGateway(small, new RunBudget(1.0, 8),
                new PriceTable(Map.of("scripted", Price.ZERO)), new Retry(1, Duration.ZERO, Duration.ZERO), d -> { }),
                Validation.buildDefaultValidatorFactory().getValidator());
        small.enqueueReply("x".repeat(400)); // a long, invalid reply: appending it overflows the window
        var request = ModelRequest.of("r", "t", java.util.List.of(
                com.agenticsystemdesign.llmfundamentals.gateway.Message.user("Lyon"))).withMaxOutputTokens(100);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tight.call(request, PlaceExtractor.Place.class,
                        p -> java.util.List.of(), 2,
                        com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener.NONE))
                .isInstanceOf(com.agenticsystemdesign.llmfundamentals.tokens.ContextBudget.ContextOverflowException.class);
        assertThat(small.received()).hasSize(1);
    }

    @Test
    void whenReasoningUsesTheWholeLimitTheRetryTurnsThinkingOff() {
        model.enqueue(ScriptedModel.reasoningTruncated("Let me think about Lyon..."))
                .enqueueReply("{\"city\":\"Lyon\",\"country\":\"France\"}");
        var request = ModelRequest.of("r", "t", java.util.List.of(
                com.agenticsystemdesign.llmfundamentals.gateway.Message.user("Lyon"))).withThink(true);

        var result = structured.call(request, PlaceExtractor.Place.class, p -> java.util.List.of(), 1,
                com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener.NONE);

        assertThat(result.ok()).isTrue();
        assertThat(model.received().get(0).think()).isTrue();
        assertThat(model.received().get(1).think()).isFalse();
    }
}
