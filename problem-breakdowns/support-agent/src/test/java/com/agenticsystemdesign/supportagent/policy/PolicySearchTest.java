package com.agenticsystemdesign.supportagent.policy;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.support.SupportTestSupport;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * C5, the lesson's deep dive 1: the agent searches the policies as it needs them, by meaning and by exact term, and
 * the order (never the model's words) decides which versions may come back.
 */
class PolicySearchTest extends SupportTestSupport {

    @Autowired PolicySearch search;
    @Autowired PolicyCatalog catalog;
    @Autowired PolicyIndexer indexer;
    @Autowired AgentProperties properties;

    @Test
    void policySearchReturnsOnlyPassagesThatApplyToTheOrderWithTheirVersion() {
        TestCustomer customer = newCustomer();
        int topK = properties.policy().topK();

        // An exact promotion code: full text finds it, and the bundle order (bought 20 days ago) gets the terms that
        // applied at purchase (v1, cash refunds), never today's (v2, store credit only).
        List<PolicyPassage> promo = search.search(customer.id(), "BREW-BUNDLE-25 refund", customer.order("O-1002"),
                topK);
        assertThat(promo.getFirst()).satisfies(p -> {
            assertThat(p.policyId()).isEqualTo("promo-brew-bundle-25");
            assertThat(p.version()).isEqualTo(1);
            assertThat(p.matchedBy()).contains("text");
        });
        assertThat(promo).noneMatch(p -> p.policyId().equals("promo-brew-bundle-25") && p.version() == 2);

        // Words the policy doesn't use: the vectors find it. The coffee maker was bought 3 days ago, so the
        // damaged-on-arrival version that governs is v2 (7 days to report, $75 without a return), not v1.
        List<PolicyPassage> damaged = search.search(customer.id(), "my coffee maker arrived smashed",
                customer.order("O-1001"), topK);
        assertThat(damaged).anySatisfy(p -> {
            assertThat(p.policyId()).isEqualTo("damaged-on-arrival");
            assertThat(p.version()).isEqualTo(2);
            assertThat(p.matchedBy()).contains("vector");
        });
        assertThat(damaged).noneMatch(p -> p.policyId().equals("damaged-on-arrival") && p.version() == 1);
        assertThat(damaged).noneMatch(p -> p.policyId().equals("heavy-item-damage")); // large appliances only

        // No order: the customer's region (US) and today. However hard the query asks, no promotion and no EU terms.
        List<PolicyPassage> general = search.search(customer.id(),
                "BREW-BUNDLE-25 bundle refund EU orders return within 45 days", null, 50);
        assertThat(general).isNotEmpty()
                .noneMatch(p -> p.policyId().startsWith("promo-") || p.policyId().equals("return-window-eu"));

        // Another customer's order can't be borrowed to unlock its policies.
        TestCustomer other = newCustomer();
        assertThatThrownBy(() -> search.search(customer.id(), "refund", other.order("O-1002"), topK))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("order " + other.order("O-1002") + " is not one of this customer's orders");

        // Every result names its policy and version, so the model can cite it and the Resolution Service decide by it.
        assertThat(List.of(promo, damaged, general)).allSatisfy(results -> assertThat(results).allSatisfy(p -> {
            assertThat(p.policyId()).isNotBlank();
            assertThat(p.version()).isPositive();
            assertThat(p.passageId()).startsWith(p.policyId() + "/v" + p.version() + "/");
        }));

        // Publishing makes a version searchable once the indexer derives its passages; the old version's passages
        // stay as they were. (A region of its own keeps this policy out of every other test's results.)
        String region = "T-" + customer.suffix();
        String publisher = "cust-pub-" + customer.suffix();
        world.installCustomer(publisher, "Publisher test", region, "pub-" + customer.suffix(), false);
        String policyId = "test-repairs-" + customer.suffix();
        // Publishing indexes: the version is searchable once its insert commits (the indexer listens for it).
        catalog.publish(draft(policyId, region, "## Repairs\nWe repair kettles within 30 days of a fault report."));
        List<Map<String, Object>> v1Passages = passages(policyId, 1);
        assertThat(versionsFound(publisher, "how long do kettle repairs take", policyId)).containsExactly(1);

        catalog.publish(draft(policyId, region, "## Repairs\nWe repair kettles within 60 days of a fault report."));
        assertThat(versionsFound(publisher, "how long do kettle repairs take", policyId)).containsExactlyInAnyOrder(1, 2);
        assertThat(indexer.indexMissing()).isZero(); // nothing left: the index already follows the store
        assertThat(passages(policyId, 1)).isEqualTo(v1Passages);
        assertThat(passages(policyId, 2)).singleElement()
                .satisfies(p -> assertThat(p.get("text")).asString().contains("60 days"));
    }

    private PolicyVersion draft(String policyId, String region, String body) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        return new PolicyVersion(policyId, 0, "Kettle repairs", body, List.of("*"), List.of(region), null,
                today.minusDays(10), null, null, "policy-team", null);
    }

    private List<Integer> versionsFound(String customerId, String query, String policyId) {
        return search.search(customerId, query, null, 50).stream()
                .filter(p -> p.policyId().equals(policyId)).map(PolicyPassage::version).toList();
    }

    private List<Map<String, Object>> passages(String policyId, int version) {
        return jdbc.sql("""
                        select passage_id, heading, text, embedding::text as embedding from policy_passages
                        where policy_id = :p and version = :v order by ordinal""")
                .param("p", policyId).param("v", version).query().listOfRows();
    }
}
