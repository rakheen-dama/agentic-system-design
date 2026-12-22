package com.agenticsystemdesign.resourceawareoptimization.read;

import com.agenticsystemdesign.resourceawareoptimization.gateway.Message;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelRequest;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine.SoldAs;
import com.agenticsystemdesign.resourceawareoptimization.orders.Product;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What every tier is asked, and how its reply is read. {@link #request} gets the note and nothing else: with the
 * form's totals in the prompt, a model could adjust a number until the sum fits, and the check would prove nothing.
 *
 * <p>The wording was tested on qwen3.5:4b, both tiers. Change a word and it has to be tested again.
 */
public final class OrderPrompt {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The same for every order and first in the prompt, so that Ollama reads it from its cache. */
    private static final String SYSTEM = """
            You turn a shop's note into order lines for Quillfen Paper, a stationery wholesaler.
            Products (sku: name):
            %s

            Rules:
            - One line per product, with the final quantity the shop wants.
            - "sold_as" is BOX only if the note says "box" for that product. Otherwise it is SINGLE. Don't convert \
            between them.
            - Leave out a product the shop doesn't want.
            Answer with JSON only: {"lines": [{"sku": ..., "quantity": ..., "sold_as": ...}]}""".formatted(
            each("\n", product -> "- " + product.sku() + ": " + product.label()));

    private static final JsonNode SCHEMA = JSON.readTree("""
            {"type": "object", "properties": {"lines": {"type": "array", "items": {"type": "object", "properties": {
               "sku": {"type": "string", "enum": [%s]},
               "quantity": {"type": "integer"},
               "sold_as": {"type": "string", "enum": ["SINGLE", "BOX"]}},
             "required": ["sku", "quantity", "sold_as"]}}}, "required": ["lines"]}""".formatted(
            each(", ", product -> '"' + product.sku() + '"')));

    private OrderPrompt() { }

    public static ModelRequest request(Tier tier, String note) {
        return new ModelRequest(tier.id().name(), List.of(Message.system(SYSTEM), Message.user(note)), List.of(),
                tier.maxOutputTokens(), tier.think(), SCHEMA, tier.temperature());
    }

    /** Ollama holds a reply to the schema while the model writes it, but not to its end, and not every provider does. */
    static List<OrderLine> parse(ModelResponse reply) {
        if (reply.finishReason() == FinishReason.LENGTH) {
            throw new UnusableReplyException("the reply was cut off at " + reply.usage().outputTokens() + " tokens");
        }
        JsonNode lines;
        try {
            lines = JSON.readTree(reply.content()).path("lines");
        } catch (JacksonException e) {
            throw new UnusableReplyException("the reply isn't JSON");
        }
        if (!lines.isArray() || lines.isEmpty()) {
            throw new UnusableReplyException("the reply holds no order lines");
        }
        List<OrderLine> parsed = new ArrayList<>();
        lines.forEach(line -> parsed.add(line(line)));
        return parsed;
    }

    private static OrderLine line(JsonNode line) {
        JsonNode quantity = line.path("quantity");
        if (!quantity.isIntegralNumber() || !quantity.canConvertToInt()) {
            throw new UnusableReplyException("a line has no whole number as its quantity: " + line);
        }
        Product product = Product.bySku(line.path("sku").asString(""))
                .orElseThrow(() -> new UnusableReplyException("a line has an unknown sku: " + line));
        SoldAs soldAs = Arrays.stream(SoldAs.values())
                .filter(value -> value.name().equals(line.path("sold_as").asString(""))).findFirst()
                .orElseThrow(() -> new UnusableReplyException("a line is neither SINGLE nor BOX: " + line));
        return new OrderLine(product, quantity.intValue(), soldAs);
    }

    private static String each(String separator, Function<Product, String> text) {
        return Arrays.stream(Product.values()).map(text).collect(Collectors.joining(separator));
    }
}
