package com.agenticsystemdesign.contextengineering.store;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The store's own systems of record, as fixtures: customers, orders, products, sellers, warranty plans, stock and
 * the returns policy. Everything the agent knows about a customer's situation comes from here (or from the
 * Postgres tables), never from what the model said earlier.
 */
public class Store {

    public record Customer(String id, String name, String region, boolean pickupAddressVerified) { }

    public record Order(String id, String customerId, String productId, String variant, double price,
                        int deliveredDaysAgo) {

        public LocalDate deliveredOn(LocalDate today) {
            return today.minusDays(deliveredDaysAgo);
        }
    }

    public record Product(String id, String name, String category, String sellerId, String warrantyPlanId) { }

    public record Seller(String id, String name, String returnPolicyId, String termsDocument) { }

    public record WarrantyPlan(String id, String name, int months, String remedy, String termsDocument) { }

    public record StockLevel(String productId, String variant, String region, int units) { }

    public record Clause(String id, String title, String text, List<String> related) {

        public String render() {
            return id + " " + title + ": " + text;
        }
    }

    record Fixtures(List<Customer> customers, List<Order> orders, List<Product> products, List<Seller> sellers,
                    List<WarrantyPlan> warrantyPlans, List<StockLevel> stock) { }

    record PolicyFile(String version, LocalDate effective, List<Clause> clauses) { }

    private static final Set<String> STOPWORDS = Set.of("the", "a", "an", "and", "or", "of", "for", "to", "in",
            "on", "is", "can", "i", "my", "it", "with", "what", "which", "be", "if", "that", "this", "policy");

    private final Fixtures fixtures;
    private final PolicyFile policy;
    private final Map<String, String> documents = new LinkedHashMap<>();
    private final LocalDate today;

    public Store(LocalDate today) {
        this.today = today;
        ObjectMapper yaml = YAMLMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        this.fixtures = read(yaml, "store/store.yaml", Fixtures.class);
        this.policy = read(yaml, "store/policies.yaml", PolicyFile.class);
        for (String doc : List.of("warranty-arc-2y", "seller-soundline-terms", "regional-exceptions")) {
            documents.put(doc, text("store/documents/" + doc + ".md"));
        }
    }

    public LocalDate today() {
        return today;
    }

    public Customer customer(String id) {
        return fixtures.customers().stream().filter(c -> c.id().equals(id)).findFirst()
                .orElseThrow(() -> new NoSuchElementException("No customer " + id));
    }

    public Optional<Order> order(String id) {
        return fixtures.orders().stream().filter(o -> o.id().equalsIgnoreCase(id.trim())).findFirst();
    }

    /** A customer's orders, most recent delivery first. */
    public List<Order> ordersOf(String customerId) {
        return fixtures.orders().stream().filter(o -> o.customerId().equals(customerId))
                .sorted(Comparator.comparingInt(Order::deliveredDaysAgo)).toList();
    }

    public Optional<Product> product(String id) {
        return fixtures.products().stream().filter(p -> p.id().equalsIgnoreCase(id.trim())).findFirst();
    }

    public Optional<Seller> seller(String id) {
        return fixtures.sellers().stream().filter(s -> s.id().equalsIgnoreCase(id.trim())).findFirst();
    }

    public Optional<WarrantyPlan> warranty(String id) {
        return fixtures.warrantyPlans().stream().filter(w -> w.id().equalsIgnoreCase(id.trim())).findFirst();
    }

    public int stock(String productId, String variant, String region) {
        return fixtures.stock().stream().filter(s -> s.productId().equals(productId) && s.variant().equals(variant)
                && s.region().equals(region)).mapToInt(StockLevel::units).sum();
    }

    public String policyVersion() {
        return policy.version();
    }

    public List<Clause> clauses() {
        return policy.clauses();
    }

    public Optional<Clause> clause(String id) {
        return policy.clauses().stream().filter(c -> c.id().equalsIgnoreCase(id)).findFirst();
    }

    /** The returns rules a return decision needs (RET-*, REP-*), not the whole handbook. */
    public List<Clause> returnRules() {
        return policy.clauses().stream().filter(c -> c.id().startsWith("RET-") || c.id().startsWith("REP-")).toList();
    }

    /**
     * Word-overlap search over clause titles and text: small and visible. Ranking by meaning is the RAG module's
     * job; here the lesson is how much a search returns and how many turns it takes.
     */
    public List<Clause> search(String query, int limit) {
        Set<String> words = words(query);
        return policy.clauses().stream()
                .map(c -> Map.entry(c, overlap(words, words(c.title() + " " + c.text()))))
                .filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<Clause, Integer>comparingByValue().reversed())
                .limit(limit).map(Map.Entry::getKey).toList();
    }

    public Map<String, String> documents() {
        return documents;
    }

    /** Facts about an order, worked out in code: the model never does date arithmetic here. */
    public String orderFacts(Order o) {
        Product p = product(o.productId()).orElseThrow();
        return "Order %s: %s (%s), %.2f, delivered %s, %d days before today (%s)."
                .formatted(o.id(), p.name(), o.variant(), o.price(), o.deliveredOn(today), o.deliveredDaysAgo(), today);
    }

    /** Lower-case words, stopwords out, a trailing plural s folded. Used by every word-overlap match here. */
    public static Set<String> words(String text) {
        return java.util.Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                .filter(w -> w.length() > 1 && !STOPWORDS.contains(w))
                .map(w -> w.endsWith("s") && w.length() > 3 ? w.substring(0, w.length() - 1) : w)
                .collect(Collectors.toSet());
    }

    private static int overlap(Set<String> a, Set<String> b) {
        List<String> common = new ArrayList<>(a);
        common.retainAll(b);
        return common.size();
    }

    private static <T> T read(ObjectMapper yaml, String path, Class<T> type) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return yaml.readValue(in, type);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String text(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The extra tool definitions used by the definitions demo. */
    public static JsonNode toolCatalog() {
        try (InputStream in = new ClassPathResource("store/tool-catalog.yaml").getInputStream()) {
            return YAMLMapper.builder().build().readTree(in).path("tools");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
