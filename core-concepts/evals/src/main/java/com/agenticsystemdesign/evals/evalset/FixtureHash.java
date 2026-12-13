package com.agenticsystemdesign.evals.evalset;

import com.agenticsystemdesign.evals.seed.Hashes;
import java.util.List;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The world a case runs in, as one hash: its fixture (date, orders, declines) and the policy versions in force on
 * that date. Two trials compare only when their hashes match, so a case written for the 60-day window is never
 * mixed with a run under the 30-day one.
 */
public final class FixtureHash {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private FixtureHash() {
    }

    /**
     * @param policyRefs {@code docId@version} of every policy in force on the fixture's date (sorted here anyway)
     * @return 16 hex characters of the SHA-256 of the canonical JSON of both
     */
    public static String of(Fixture fixture, List<String> policyRefs) {
        ObjectNode world = JSON.createObjectNode();
        world.set("fixture", JSON.valueToTree(fixture));
        ArrayNode refs = world.putArray("policies");
        policyRefs.stream().sorted().forEach(refs::add);
        return Hashes.sha256(JSON.writeValueAsString(canonical(world))).substring(0, 16);
    }

    /** Object keys sorted at every level, so the hash doesn't depend on field order. */
    static JsonNode canonical(JsonNode node) {
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            node.properties().forEach(e -> sorted.put(e.getKey(), canonical(e.getValue())));
            ObjectNode out = JSON.createObjectNode();
            sorted.forEach(out::set);
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = JSON.createArrayNode();
            node.forEach(n -> out.add(canonical(n)));
            return out;
        }
        return node;
    }
}
