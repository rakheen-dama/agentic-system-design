package com.agenticsystemdesign.deepresearchagent.gateway;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * The Claude models that can be asked. One that isn't here has no price, so no budget would hold for it: it is refused when
 * the app starts.
 */
enum ClaudeModel {

    HAIKU("claude-haiku-5-5", new Price(0.10, 0.50, 0.01), 0),
    /**
     * It always thinks: "disabled" is a 400. Its thinking is billed as output and counts toward {@code max_tokens}, so it gets
     * room of its own on top of each of our limits: four times the longest reply that we ask for. Too little would end a
     * reply before its first word; each token of it is reserved with every call, at the price of output.
     */
    SONNET("claude-sonnet-5-6", new Price(2.00, 10.00, 0.10), 6_000);

    final String id;
    /** Dollars per million tokens, checked 2027-01-01 on https://platform.claude.com/docs/en/about-claude/pricing */
    final Price price;
    /** In tokens; 0 for a model that doesn't think. */
    final int roomForThinking;

    ClaudeModel(String id, Price price, int roomForThinking) {
        this.id = id;
        this.price = price;
        this.roomForThinking = roomForThinking;
    }

    boolean thinks() {
        return roomForThinking > 0;
    }

    /** @throws IllegalStateException for any other; what stands in the setting isn't quoted */
    static ClaudeModel named(String id) {
        return Arrays.stream(values()).filter(one -> one.id.equals(id)).findFirst().orElseThrow(() -> new IllegalStateException(
                "agent.anthropic.name is no model that this module has a price for: " + Arrays.stream(values())
                        .map(one -> one.id).collect(Collectors.joining(", "))));
    }
}
