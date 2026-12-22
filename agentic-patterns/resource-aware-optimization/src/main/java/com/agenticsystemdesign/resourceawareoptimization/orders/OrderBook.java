package com.agenticsystemdesign.resourceawareoptimization.orders;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The fixtures in {@code resources/orders}: two sets of order forms and, in a file of their own, the right readings. */
@Component
public class OrderBook {

    private final Map<String, List<Order>> sets;
    private final Map<String, Map<String, Integer>> rightUnits;

    public OrderBook(JsonMapper json) {
        this.sets = Map.of("queue", orders(json, "queue"), "fresh", orders(json, "fresh"));
        this.rightUnits = read(json, "answers", new TypeReference<>() { });
    }

    /** @throws IllegalArgumentException for a set that doesn't exist */
    public List<Order> orders(String set) {
        List<Order> orders = sets.get(set);
        if (orders == null) {
            throw new IllegalArgumentException("no order set '" + set + "'; there are queue and fresh");
        }
        return orders;
    }

    /** Order id to units per sku, as a person reads the notes. For the report, after a run. */
    public Map<String, Map<String, Integer>> rightUnits() {
        return rightUnits;
    }

    private static List<Order> orders(JsonMapper json, String file) {
        return List.copyOf(read(json, file, new TypeReference<List<Order>>() { }));
    }

    private static <T> T read(JsonMapper json, String file, TypeReference<T> type) {
        try (InputStream in = new ClassPathResource("orders/" + file + ".json").getInputStream()) {
            return json.readValue(in, type);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
