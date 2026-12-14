package com.agenticsystemdesign.supportagent.policy;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The policy store in Postgres ({@code policies}): append-only, so publishing is an insert of the next version.
 * The corpus is small (tens of versions), so applicability is decided in Java with {@link Applicability} over all
 * versions, the same rule the search applies in SQL.
 */
@Component
public class JdbcPolicyCatalog implements PolicyCatalog {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final org.springframework.context.ApplicationEventPublisher events;

    JdbcPolicyCatalog(JdbcClient jdbc, JsonMapper json, org.springframework.context.ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.json = json;
        this.events = events;
    }

    /** A version was published: the indexer derives its passages once the insert has committed. */
    public record Published(String policyId, int version) { }

    @Override
    public List<PolicyVersion> all() {
        return jdbc.sql("select * from policies order by policy_id, version").query(this::row).list();
    }

    @Override
    public Optional<PolicyVersion> find(String policyId, int version) {
        return jdbc.sql("select * from policies where policy_id = :id and version = :v")
                .param("id", policyId).param("v", version).query(this::row).optional();
    }

    @Override
    @Transactional
    public PolicyVersion publish(PolicyVersion draft) {
        // The policy's row lock (or the first insert) serializes publishers of one policy: versions don't collide.
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:id))").param("id", draft.policyId()).query().singleRow();
        int next = jdbc.sql("select coalesce(max(version), 0) + 1 from policies where policy_id = :id")
                .param("id", draft.policyId()).query(Integer.class).single();
        jdbc.sql("""
                        insert into policies (policy_id, version, title, body, categories, regions, promo_code,
                                              effective_from, effective_to, rule, author)
                        values (:id, :v, :title, :body, :categories, :regions, :promo, :from, :to,
                                cast(:rule as jsonb), :author)""")
                .param("id", draft.policyId()).param("v", next).param("title", draft.title())
                .param("body", draft.body())
                .param("categories", draft.categories().toArray(String[]::new))
                .param("regions", draft.regions().toArray(String[]::new))
                .param("promo", draft.promoCode()).param("from", draft.effectiveFrom())
                .param("to", draft.effectiveTo())
                .param("rule", draft.rule() == null ? null : draft.rule().toString())
                .param("author", draft.author())
                .update();
        events.publishEvent(new Published(draft.policyId(), next));
        return find(draft.policyId(), next).orElseThrow();
    }

    @Override
    public Optional<PolicyVersion> governing(String reason, Applicability.Purchase purchase) {
        return all().stream()
                .filter(p -> p.promoCode() == null && p.rule() != null
                        && reason.equals(p.rule().path("reason").asString("")))
                .filter(p -> Applicability.governs(p, purchase))
                .max(Comparator.comparing(PolicyVersion::effectiveFrom).thenComparing(PolicyVersion::version));
    }

    @Override
    public List<PolicyVersion> promotions(Applicability.Purchase purchase) {
        if (purchase.promoCode() == null) {
            return List.of();
        }
        return all().stream()
                .filter(p -> p.promoCode() != null && Applicability.governs(p, purchase))
                .toList();
    }

    private PolicyVersion row(ResultSet rs, int n) throws SQLException {
        String rule = rs.getString("rule");
        JsonNode ruleNode = rule == null ? null : json.readTree(rule);
        LocalDate to = rs.getObject("effective_to", LocalDate.class);
        return new PolicyVersion(rs.getString("policy_id"), rs.getInt("version"), rs.getString("title"),
                rs.getString("body"), strings(rs.getArray("categories")), strings(rs.getArray("regions")),
                rs.getString("promo_code"), rs.getObject("effective_from", LocalDate.class), to, ruleNode,
                rs.getString("author"), rs.getTimestamp("published_at").toInstant());
    }

    private static List<String> strings(Array array) throws SQLException {
        return Arrays.asList((String[]) array.getArray());
    }
}
