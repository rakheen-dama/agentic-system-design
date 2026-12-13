package com.agenticsystemdesign.supportagent.policy;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.commerce.CommerceClient;
import com.agenticsystemdesign.supportagent.commerce.Order;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * search_policy: full text and vector search over the policy passages, fused by {@link Rrf}. Guarantee: only
 * passages of versions that govern the purchase come back, each with its policy id and version.
 *
 * <p>What makes it hold: the applicability filter is a {@code WHERE} clause in both searches, built from trusted
 * data only (the order as commerce reports it, or the customer's region and today), so a passage that doesn't apply
 * is never a candidate, however well it matches. The model's query only ranks. It is the SQL form of
 * {@link Applicability#governs}, with the order's line categories as the purchase's categories.
 *
 * <p>Why both searches: the model writes "my coffee maker arrived smashed" where the policy says "damaged in
 * transit" (the vectors find it), and it writes {@code BREW-BUNDLE-25} where only the exact code will do (full text
 * finds it: the english parser keeps {@code brew-bundl} whole and indexes {@code brew}, {@code bundl} and {@code 25}
 * beside it, and {@code websearch_to_tsquery} turns the hyphenated code into a phrase of those lexemes, in order).
 */
@Component
class HybridPolicySearch implements PolicySearch {

    /** Applicability, in SQL over {@code policies p}: the same rule as {@link Applicability#governs}. */
    private static final String GOVERNS = """
            ('*' = any(p.categories) or :anyCategory or p.categories && cast(:categories as text[]))
            and ('*' = any(p.regions) or :region = any(p.regions))
            and p.effective_from <= :purchasedOn
            and (p.effective_to is null or :purchasedOn < p.effective_to)
            and (p.promo_code is null or p.promo_code = :promo)""";

    // websearch_to_tsquery never fails on raw input, but it ANDs the words, and the model's question rarely uses
    // every word of the policy. Turning the top-level ANDs into ORs lets ts_rank_cd reward the passages that match
    // more of them; a code stays a phrase (its lexemes are joined by <->, not &).
    private static final String TEXT_SEARCH = """
            select pp.passage_id, pp.policy_id, pp.version, p.title, pp.heading, pp.text
            from policy_passages pp join policies p on p.policy_id = pp.policy_id and p.version = pp.version,
                 (select replace(websearch_to_tsquery('english', :query)::text, ' & ', ' | ')::tsquery as q) words
            where pp.tsv @@ words.q and %s
            order by ts_rank_cd(pp.tsv, words.q) desc, pp.passage_id
            limit :limit""".formatted(GOVERNS);

    // The filter applies inside the nearest-neighbour search. On a corpus of tens of passages Postgres scans them
    // all; on a large one, pgvector's hnsw.iterative_scan keeps a filtered HNSW scan from returning too few.
    private static final String VECTOR_SEARCH = """
            select pp.passage_id, pp.policy_id, pp.version, p.title, pp.heading, pp.text
            from policy_passages pp join policies p on p.policy_id = pp.policy_id and p.version = pp.version
            where %s
            order by pp.embedding <=> cast(:vector as vector), pp.passage_id
            limit :limit""".formatted(GOVERNS);

    private final JdbcClient jdbc;
    private final CommerceClient commerce;
    private final Embedder embedder;
    private final Clock clock;
    private final int candidates;

    HybridPolicySearch(JdbcClient jdbc, CommerceClient commerce, Embedder embedder, Clock clock,
                       AgentProperties properties) {
        this.jdbc = jdbc;
        this.commerce = commerce;
        this.embedder = embedder;
        this.clock = clock;
        this.candidates = properties.policy().candidates();
    }

    /** The purchase the filter matches: from the order, or (no order) the customer's region today, any category. */
    private record Purchase(boolean anyCategory, List<String> categories, String region, LocalDate purchasedOn,
                            String promoCode) { }

    private record Hit(String passageId, String policyId, int version, String title, String heading, String text) { }

    @Override
    public List<PolicyPassage> search(String customerId, String query, String orderId, int topK) {
        if (query == null || query.isBlank() || topK < 1) {
            throw new IllegalArgumentException("search needs a query and topK >= 1");
        }
        Purchase purchase = orderId == null ? today(customerId) : fromOrder(customerId, orderId);
        List<Hit> text = run(TEXT_SEARCH, purchase).param("query", query).query(Hit.class).list();
        List<Hit> vector = run(VECTOR_SEARCH, purchase)
                .param("vector", Embedder.literal(embedder.embedQuery(query))).query(Hit.class).list();

        Map<String, Hit> hits = new HashMap<>();
        text.forEach(h -> hits.put(h.passageId(), h));
        vector.forEach(h -> hits.put(h.passageId(), h));
        return Rrf.fuse(ids(text), ids(vector)).stream().limit(topK)
                .map(f -> {
                    Hit h = hits.get(f.id());
                    return new PolicyPassage(h.passageId(), h.policyId(), h.version(), h.title(), h.heading(),
                            h.text(), f.score(), f.matchedBy());
                })
                .toList();
    }

    private Purchase fromOrder(String customerId, String orderId) {
        Order order = commerce.order(orderId)
                .filter(o -> o.customerId().equals(customerId))
                .orElseThrow(() -> new IllegalArgumentException(
                        "order " + orderId + " is not one of this customer's orders"));
        List<String> categories = order.lines().stream().map(Order.Line::category).distinct().toList();
        return new Purchase(false, categories, order.region(),
                order.placedAt().atZone(ZoneOffset.UTC).toLocalDate(), order.promoCode());
    }

    private Purchase today(String customerId) {
        String region = jdbc.sql("select region from commerce.customers where customer_id = :c")
                .param("c", customerId).query(String.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("unknown customer " + customerId));
        return new Purchase(true, List.of(), region, LocalDate.now(clock.withZone(ZoneOffset.UTC)), null);
    }

    private JdbcClient.StatementSpec run(String sql, Purchase purchase) {
        return jdbc.sql(sql)
                .param("anyCategory", purchase.anyCategory())
                .param("categories", purchase.categories().toArray(String[]::new))
                .param("region", purchase.region())
                .param("purchasedOn", purchase.purchasedOn())
                .param("promo", purchase.promoCode())
                .param("limit", candidates);
    }

    private static List<String> ids(List<Hit> hits) {
        return hits.stream().map(Hit::passageId).toList();
    }
}
