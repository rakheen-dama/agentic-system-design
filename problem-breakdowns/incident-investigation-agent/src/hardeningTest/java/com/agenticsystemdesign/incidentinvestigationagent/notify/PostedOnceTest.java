package com.agenticsystemdesign.incidentinvestigationagent.notify;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationStatus;
import com.agenticsystemdesign.incidentinvestigationagent.slack.FakeSlack;
import com.agenticsystemdesign.incidentinvestigationagent.slack.Slack;
import com.agenticsystemdesign.incidentinvestigationagent.slack.SlackMessage;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * H2: Slack took the post, but the activity died before it recorded the ts. The retry finds its update row without a
 * ts, reads the channel (the first message) or the thread (a reply) back, finds its update id in the metadata and
 * records that message instead of posting again.
 */
@Import(PostedOnceTest.LosesFirstReply.class)
class PostedOnceTest extends IncidentTestSupport {

    /** A Slack whose first answer to each update is lost after the message went out. */
    @TestConfiguration(proxyBeanMethods = false)
    static class LosesFirstReply {

        static final Set<Object> LOST = ConcurrentHashMap.newKeySet();

        @Bean
        @Primary
        Slack losesFirstReply(FakeSlack slack) {
            return new Slack() {
                @Override
                public String post(String channel, String threadTs, String text, Map<String, Object> metadata) {
                    String ts = slack.post(channel, threadTs, text, metadata);
                    if (LOST.add(metadata.get("event_payload"))) {
                        throw new IllegalStateException("connection reset after Slack accepted the message");
                    }
                    return ts;
                }

                @Override
                public List<SlackMessage> replies(String channel, String threadTs) {
                    return slack.replies(channel, threadTs);
                }

                @Override
                public List<SlackMessage> history(String channel, int limit) {
                    return slack.history(channel, limit);
                }
            };
        }
    }

    @Autowired FakeSlack slack;

    @Test
    void anUpdatePostedBeforeTheActivityDiedIsNotPostedAgain() throws Exception {
        model.on(Role.LEAD).says("Nothing to add.");
        String inv = postAlert(startIncident("checkout-timeout"));
        awaitStatus(inv, InvestigationStatus.REPORTED);

        Map<String, Object> thread = jdbc.sql("select slack_channel, slack_thread_ts from investigations where id = :i")
                .param("i", inv).query().singleRow();
        List<SlackMessage> messages = slack.replies((String) thread.get("slack_channel"),
                (String) thread.get("slack_thread_ts"));
        List<Map<String, Object>> updates = jdbc.sql("select seq, kind, slack_ts from updates where investigation_id = :i"
                + " order by seq").param("i", inv).query().listOfRows();

        // INITIAL (read back from the channel) and FINAL (from the thread): each lost its first reply, each is one
        // message, and the row holds that message's ts.
        assertThat(updates).extracting(u -> u.get("kind")).containsExactly("INITIAL", "FINAL");
        assertThat(LosesFirstReply.LOST).contains(Map.of("update_id", inv + "/1"), Map.of("update_id", inv + "/2"));
        assertThat(messages).extracting(SlackMessage::ts)
                .containsExactlyElementsOf(updates.stream().map(u -> (String) u.get("slack_ts")).toList());
        assertThat(messages).extracting(m -> m.metadata().get("event_payload"))
                .containsExactly(Map.of("update_id", inv + "/1"), Map.of("update_id", inv + "/2"));
    }
}
