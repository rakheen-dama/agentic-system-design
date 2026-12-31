package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Letters.Letter;
import com.agenticsystemdesign.approvals.metered.MeteredModel;
import com.agenticsystemdesign.approvals.metered.ModelFailure;
import com.agenticsystemdesign.approvals.metered.Run;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.invocation.InvocationParameters;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.service.tool.ToolArgumentsErrorHandler;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The rival: no approval of the framework. The tool writes a request down, and the person's yes pays it. */
public class ByHand {

    public interface Writer {
        @SystemMessage(Assistant.PROMPT)
        String answer(@MemoryId String letter, @UserMessage String message, @V("order") Order order, InvocationParameters about);
    }

    public record Outcome(String letter, String reply, String request, Order order, String stopped) { }

    public record Card(String id, String asks, Order order, String customerWrote) { }

    record Asked(String id, String letter, int pounds) { }

    private final BoxOffice office;
    private final Letters letters;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    public ByHand(BoxOffice office, Letters letters, JdbcClient jdbc, TransactionTemplate transaction) {
        this.office = office;
        this.letters = letters;
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    public class Tools {
        @Tool("Refund money on the customer's order")
        public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) {
            Letter letter = letters.find(about.get("letter"));
            Order order = office.order(letter.orderId());
            if (!order.has(amount)) {
                return order.tooMuch();
            }
            List<String> asked = jdbc.sql("select status from refund_requests where letter = ?").param(letter.id())
                    .query(String.class).list();
            if (asked.isEmpty() && !order.needsAPerson(amount)) {
                return office.refund(letter.orderId(), amount, null);
            }
            if (!asked.contains("OPEN")) {
                jdbc.sql("insert into refund_requests (id, letter, pounds) values (?, ?, ?)")
                        .params("request-" + UUID.randomUUID(), letter.id(), amount).update();
            }
            return "WAITING, nothing was refunded yet. Tell the customer that a colleague will look at it, and that they will get another letter.";
        }
    }

    Writer writer(MeteredModel model) {
        return AiServices.builder(Writer.class).chatModel(model.as("desk", 400, 0.0))
                .chatMemoryProvider(id -> MessageWindowChatMemory.builder()
                        .id(id).maxMessages(40).chatMemoryStore(letters).build())
                .tools(new Tools())
                .toolArgumentsErrorHandler(ToolArgumentsErrorHandler.sendExceptionMessageToLlm())
                .hallucinatedToolNameStrategy(call -> ToolExecutionResultMessage.from(call, "There is no such tool."))
                .build();
    }

    public Outcome answer(String orderId, String message, MeteredModel model) {
        Letter letter = letters.add(orderId, message);
        return tell(letter, message, model);
    }

    public Outcome decide(String id, Decision decision, MeteredModel model) {
        Asked asked = jdbc.sql("select id, letter, pounds from refund_requests where id = ?").param(id)
                .query(Asked.class).single();
        Letter letter = letters.find(asked.letter());
        String result = transaction.execute(status -> { // the yes and the money: both or neither
            if (decision.yes() && office.order(letter.orderId()).version() != decision.read()) {
                throw new Desk.Conflict("the order has changed since you read the card: read it again");
            }
            if (jdbc.sql("update refund_requests set status = ? where id = ? and status = 'OPEN'")
                    .params(decision.yes() ? "YES" : "NO", id).update() == 0) {
                throw new Desk.Conflict("this card was answered already");
            }
            return office.refund(letter.orderId(), asked.pounds(), decision);
        });
        return tell(letter, "(From the box office, not from the customer.) The result of refund £" + asked.pounds() + ": "
                + result + " Now write to the customer.", model);
    }

    private Outcome tell(Letter letter, String message, MeteredModel model) {
        String reply = null;
        String stopped = null;
        try {
            reply = writer(model).answer(letter.id(), message, office.order(letter.orderId()),
                    InvocationParameters.from("letter", letter.id()));
        } catch (ModelFailure | Run.LimitReached e) {
            stopped = e.getMessage();
        }
        String request = jdbc.sql("select id from refund_requests where letter = ? and status = 'OPEN'")
                .param(letter.id()).query(String.class).optional().orElse(null);
        return new Outcome(letter.id(), reply, request, office.order(letter.orderId()), stopped);
    }

    public List<Card> cards() {
        return jdbc.sql("select id, letter, pounds from refund_requests where status = 'OPEN'").query(Asked.class).list().stream()
                .map(asked -> {
                    Letter letter = letters.find(asked.letter());
                    return new Card(asked.id(), "refund £" + asked.pounds(), office.order(letter.orderId()), letter.message());
                }).toList();
    }
}
