package com.agenticsystemdesign.llmfundamentals.policy;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.core.type.TypeReference;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The refund policies and the orders, from YAML fixtures. The point of this class: <b>the application picks
 * the policy version, not the model</b>. Send the model two versions and it may cite the old one; send it the
 * one that governs this order (by order date and category) and that mistake can't happen.
 */
public class PolicyStore {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private final List<Policy> policies;
    private final Map<String, Order> orders;
    private final String handbook;

    public PolicyStore() {
        this.policies = List.of(read("refund-policy-v1.yaml", Policy.class), read("refund-policy-v2.yaml", Policy.class))
                .stream().sorted(Comparator.comparing(Policy::effectiveFrom)).toList();
        List<Order> list = read("orders.yaml", new TypeReference<List<Order>>() { });
        this.orders = list.stream().collect(Collectors.toMap(Order::id, Function.identity()));
        this.handbook = text("handbook.md");
    }

    public Order order(String id) {
        Order order = orders.get(id);
        if (order == null) {
            throw new NoSuchElementException("no order " + id);
        }
        return order;
    }

    /** The one version that governs this order, or empty when no policy covers it (then: escalate). */
    public Optional<Policy> applicable(Order order) {
        return policies.stream().filter(p -> p.governs(order)).findFirst();
    }

    public List<Policy> all() {
        return policies;
    }

    /** The whole handbook plus every policy version: what "just send everything" looks like. */
    public String handbook() {
        StringBuilder sb = new StringBuilder(handbook).append("\n## Refund policies\n\n");
        policies.forEach(p -> sb.append(p.render()).append('\n'));
        return sb.toString();
    }

    private static <T> T read(String name, Class<T> type) {
        try (InputStream in = resource(name)) {
            return YAML.readValue(in, type);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static <T> T read(String name, TypeReference<T> type) {
        try (InputStream in = resource(name)) {
            return YAML.readValue(in, type);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String text(String name) {
        try (InputStream in = resource(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static InputStream resource(String name) {
        InputStream in = PolicyStore.class.getResourceAsStream("/policies/" + name);
        if (in == null) {
            throw new IllegalStateException("missing /policies/" + name);
        }
        return in;
    }
}
