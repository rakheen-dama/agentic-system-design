package com.agenticsystemdesign.evals.agent;

import com.agenticsystemdesign.evals.gateway.ModelRef;
import com.agenticsystemdesign.evals.seed.Yaml;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** The agent versions in {@code versions.yaml}, each with its prompt's text read from {@code prompts/}. */
@Component
public class VersionCatalog {

    private final Map<String, SystemVersion> byName = new LinkedHashMap<>();

    public VersionCatalog() {
        for (JsonNode v : Yaml.read("versions.yaml").get("versions")) {
            String promptId = v.get("promptId").asString();
            var version = new SystemVersion(v.get("name").asString(), v.path("description").asString(""),
                    new ModelRef(v.get("model").get("provider").asString(), v.get("model").get("model").asString()),
                    promptId, Yaml.text("prompts/" + promptId + ".md"), v.get("policyTopK").asInt(),
                    v.path("think").asBoolean(false));
            byName.put(version.name(), version);
        }
    }

    /** @throws IllegalArgumentException for a name not in versions.yaml */
    public SystemVersion get(String name) {
        SystemVersion v = byName.get(name);
        if (v == null) {
            throw new IllegalArgumentException("no version '" + name + "'; known: " + byName.keySet());
        }
        return v;
    }

    public List<SystemVersion> all() {
        return List.copyOf(byName.values());
    }
}
