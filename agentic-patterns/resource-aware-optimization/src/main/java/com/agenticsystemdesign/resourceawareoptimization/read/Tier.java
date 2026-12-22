package com.agenticsystemdesign.resourceawareoptimization.read;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelGateway;

/**
 * One way to get a note read: a model behind a gateway, and how hard it may work. Nothing else differs between tiers.
 *
 * @param maxOutputTokens the reply limit; with thinking on, the thinking counts toward it
 * @param temperature     null where the model doesn't take one
 */
public record Tier(Id id, ModelGateway gateway, boolean think, int maxOutputTokens, Double temperature) {

    public enum Id {
        /** The local model, thinking off. */
        FAST(false),
        /** The same local model, thinking on. */
        THINK(false),
        /** Claude Haiku 5.5: opt in. */
        HAIKU(true);

        private final boolean billed;

        Id(boolean billed) {
            this.billed = billed;
        }

        /** Whether somebody sends a bill. A local tier's dollars are a shadow price. */
        public boolean billed() {
            return billed;
        }

        /** "shadow" or "billed": the label that goes with every dollar amount. */
        public String dollars() {
            return billed ? "billed" : "shadow";
        }
    }
}
