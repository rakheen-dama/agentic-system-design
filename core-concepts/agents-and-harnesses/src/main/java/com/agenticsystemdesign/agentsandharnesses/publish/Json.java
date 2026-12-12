package com.agenticsystemdesign.agentsandharnesses.publish;

import java.util.SortedMap;
import java.util.TreeMap;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Trees and verdicts as the {@code jsonb} columns hold them. A tree reads back sorted by path. */
final class Json {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Json() {
    }

    static String write(Object value) {
        return MAPPER.writeValueAsString(value);
    }

    static SortedMap<String, String> tree(String json) {
        return MAPPER.readValue(json, new TypeReference<TreeMap<String, String>>() { });
    }

    static <T> T read(String json, Class<T> type) {
        return MAPPER.readValue(json, type);
    }
}
