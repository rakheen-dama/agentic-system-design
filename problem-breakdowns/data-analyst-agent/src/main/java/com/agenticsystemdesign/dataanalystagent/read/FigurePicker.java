package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelGateway;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelRequest;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Asks the model which of the agreed figures a question means. It is the model's only part in an official answer. */
@Component
public class FigurePicker {

    private static final String SYSTEM = "You match questions from the staff of Saltmarsh Cinemas to the figures the "
            + "company has agreed on. You don't answer the question.";
    private static final String USER = """
            Figures:
            %s

            Question: %s

            Which of these figures does the question ask for? Give one. Give two only if the question can really mean \
            either. Give none if it asks for something that isn't in the list.""";
    private static final int REPLY_TOKENS = 80;

    private final Map<String, Figure> figures;
    private final String list;
    private final JsonNode schema;
    private final ModelGateway gateway;
    private final JsonMapper json;

    public FigurePicker(Catalogue catalogue, ModelGateway gateway, JsonMapper json) {
        this.figures = catalogue.figures().stream().collect(Collectors.toMap(Figure::name, figure -> figure));
        this.list = catalogue.figures().stream().map(figure -> "- " + figure.name() + ": " + figure.says())
                .collect(Collectors.joining("\n"));
        this.schema = json.readTree("""
                {"type": "object", "properties": {"figures": {"type": "array", "items": {"type": "string",
                 "enum": %s}, "maxItems": 3}}, "required": ["figures"]}""".formatted(
                json.writeValueAsString(catalogue.figures().stream().map(Figure::name).toList())));
        this.gateway = gateway;
        this.json = json;
    }

    /** @return the figures it could mean, or nothing if the reply makes no sense */
    Optional<List<Figure>> pick(String question, Run run) {
        ModelResponse reply = gateway.complete(run, new ModelRequest("figure-picker",
                List.of(Message.system(SYSTEM), Message.user(USER.formatted(list, question))), List.of(),
                REPLY_TOKENS, false, schema, 0.0));
        return reply.finishReason() == FinishReason.LENGTH ? Optional.empty() : figures(reply.content());
    }

    private Optional<List<Figure>> figures(String reply) {
        try {
            JsonNode names = json.readTree(reply).path("figures");
            List<String> known = names.valueStream().map(JsonNode::asString).filter(figures::containsKey).toList();
            return names.isArray() && known.size() == names.size()
                    ? Optional.of(known.stream().distinct().map(figures::get).toList()) : Optional.empty();
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }
}
