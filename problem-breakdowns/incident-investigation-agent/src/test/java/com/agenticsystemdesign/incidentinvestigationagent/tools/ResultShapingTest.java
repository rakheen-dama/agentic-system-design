package com.agenticsystemdesign.incidentinvestigationagent.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.TokenEstimator;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome.Status;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** C4: the lesson's "keep tool results manageable", on checkout's 12,000 timeout lines. */
class ResultShapingTest extends ToolTestSupport {

    @Autowired AgentProperties properties;

    @Test
    void thousandsOfLogLinesArriveAsGroupsAndTruncationIsDeclared() {
        ToolContext lead = investigate("checkout-timeout");
        clock.advance(Duration.ofMinutes(45)); // the incident has run its course: the revert was at T+40
        int cap = properties.context().resultTokens();
        long raw = sources.forRealm(Realm.live()).logs("checkout", null, null, lead.alertAt().minus(Duration
                .ofMinutes(60)), lead.alertAt().plus(Duration.ofMinutes(45)), 1).total();
        assertThat(raw).isGreaterThan(12_000);

        // Over twelve thousand lines arrive as a handful of groups, numbers and ids stripped from their patterns,
        // biggest first, under the result cap. Nothing was left out, so nothing claims truncation.
        ToolOutcome search = call(lead, "search_logs", "{\"service\":\"checkout-api\",\"from_min\":-60,\"to_min\":45}");
        assertThat(search.status()).isEqualTo(Status.OK);
        assertThat(TokenEstimator.estimate(search.content())).isLessThanOrEqualTo(cap);
        assertThat(search.content()).startsWith("\"ev-1\" search_logs checkout-api, T-60..T+45: " + String.format(
                Locale.ROOT, "%,d lines in 6 groups", raw))
                .contains("\" ERROR x 6,0", "T-6..T+40", "Read timed out after 250 ms").doesNotContain("truncated");
        Matcher biggest = Pattern.compile("\"(lg-[0-9a-f]{6})\" ERROR x ([\\d,]+)").matcher(search.content());
        assertThat(biggest.find()).isTrue();
        String group = biggest.group(1);
        long groupSize = Long.parseLong(biggest.group(2).replace(",", ""));

        // A group's lines come a page at a time. The page is capped too, and says so: truncated, and the exact call
        // that gets the next page.
        ToolOutcome first = call(lead, "get_log_group", "{\"group_id\":\"" + group + "\"}");
        assertThat(TokenEstimator.estimate(first.content())).isLessThanOrEqualTo(cap);
        assertThat(first.content()).contains("lines 1-", String.format(Locale.ROOT, "of %,d", groupSize))
                .containsPattern("truncated: true; lines 1-\\d+ of [\\d,]+ shown; more: get_log_group "
                        + "\\{\"group_id\":\"" + group + "\",\"page\":2}$");
        Evidence page1 = evidence.get(lead.investigationId(), first.evidenceSeqs().getFirst()).orElseThrow();
        assertThat(page1.truncated()).isTrue();
        assertThat(evidence.get(lead.investigationId(), 1).orElseThrow().truncated()).isFalse();

        int shown = Integer.parseInt(first.content().replaceAll("(?s).*lines 1-(\\d+) of.*", "$1"));
        ToolOutcome second = call(lead, "get_log_group", "{\"group_id\":\"" + group + "\",\"page\":2}");
        assertThat(second.content()).contains("lines %d-".formatted(shown + 1));

        // An id the search never showed is the model's mistake to fix, not an empty answer.
        ToolOutcome unknown = call(lead, "get_log_group", "{\"group_id\":\"lg-000000\"}");
        assertThat(unknown.status()).isEqualTo(Status.INVALID);
        assertThat(unknown.content()).contains("group ids come from search_logs results");

        // Levels are shown and filtered normalised: Postgres writes WARNING, and level WARN (the only spelling the
        // schema offers) finds those lines, in its own realm so the orders-db incident stays out of this world.
        ToolContext db = investigate("orders-db-disk", "c4-" + now().getEpochSecond());
        ToolOutcome warnings = call(db, "search_logs", "{\"service\":\"orders-db\",\"level\":\"WARN\"}");
        assertThat(warnings.status()).isEqualTo(Status.OK);
        assertThat(warnings.content()).containsPattern("search_logs orders-db WARN, T-60..T\\+0: \\d+ lines in 1 group")
                .contains("\" WARN x ", "analytics_cdc").doesNotContain("WARNING");
    }
}
