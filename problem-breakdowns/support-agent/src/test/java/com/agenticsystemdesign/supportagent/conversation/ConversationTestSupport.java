package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ModelRequest;
import com.agenticsystemdesign.supportagent.gateway.ScriptedModel;
import com.agenticsystemdesign.supportagent.support.SupportTestSupport;
import com.agenticsystemdesign.supportagent.support.fakes.ConversationFakes;
import com.agenticsystemdesign.supportagent.support.fakes.FakePolicySearch;
import com.agenticsystemdesign.supportagent.support.fakes.FakeResolution;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import static org.awaitility.Awaitility.await;

/** The conversation tests' base: the app with test-only Resolution and PolicySearch fakes, and a few readers. */
@Import(ConversationFakes.class)
abstract class ConversationTestSupport extends SupportTestSupport {

    private static final Pattern CHECK_ID = Pattern.compile("\"refund_check_id\"\\s*:\\s*\"([^\"]+)\"");

    @Autowired protected CaseCommands commands;
    @Autowired protected CaseActivities activities;
    @Autowired protected CaseStore cases;
    @Autowired protected CaseEventLog log;
    @Autowired protected FakeResolution resolution;
    @Autowired protected FakePolicySearch policySearch;

    /** The case a first message with this client id opens (posting it with no case id finds the same one). */
    protected String caseFor(TestCustomer customer, String firstClientMessageId) {
        return cases.openOrFind(customer.id(), firstClientMessageId).caseId();
    }

    protected List<CaseEvent> events(String caseId, EventType type) {
        return log.after(caseId, 0, true).stream().filter(e -> e.type() == type).toList();
    }

    protected void awaitTurns(String caseId, int turns) {
        await().atMost(Duration.ofSeconds(30)).until(() -> events(caseId, EventType.TURN_ENDED).size() >= turns);
    }

    protected String outcomeOfTurn(String caseId, int turn) {
        return events(caseId, EventType.TURN_ENDED).get(turn - 1).payload().path("outcome").asString();
    }

    /** The agent calls the model received for this case, in order. */
    protected List<ModelRequest> agentCalls(String caseId) {
        return model.received(ScriptedModel.AGENT).stream().filter(r -> caseId.equals(r.caseId())).toList();
    }

    protected static String last(ModelRequest request) {
        return request.messages().getLast().content();
    }

    protected static String system(ModelRequest request) {
        return request.messages().getFirst().content();
    }

    protected static String everything(ModelRequest request) {
        return String.join("\n", request.messages().stream().map(Message::content).toList());
    }

    /** issue_refund with the refund_check_id the last check returned (as a model would read it from the result). */
    protected void issueTheLastCheck() {
        model.enqueue(ScriptedModel.AGENT, request -> {
            String results = String.join("\n", request.messages().stream()
                    .filter(m -> m.role() == Message.Role.TOOL).map(Message::content).toList());
            Matcher m = CHECK_ID.matcher(results);
            String checkId = null;
            while (m.find()) {
                checkId = m.group(1);
            }
            return ScriptedModel.toolCalls(model.call("issue_refund", "{\"refund_check_id\":\"" + checkId + "\"}"));
        });
    }

    protected String checkArgs(TestCustomer customer, String order, String item) {
        return "{\"order_id\":\"%s\",\"item_id\":\"%s\",\"reason\":\"DAMAGED_ON_ARRIVAL\"}"
                .formatted(customer.order(order), customer.item(item));
    }

    protected BigDecimal refunded(TestCustomer customer, String order, String item) {
        return jdbc.sql("select refunded_usd from commerce.order_lines where order_id = :o and item_id = :i")
                .param("o", customer.order(order)).param("i", customer.item(item)).query(BigDecimal.class).single();
    }
}
