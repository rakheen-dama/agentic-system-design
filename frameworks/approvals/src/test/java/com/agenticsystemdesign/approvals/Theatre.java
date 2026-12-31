package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.byhand.ByHand;
import com.agenticsystemdesign.approvals.metered.AgentProperties;
import com.agenticsystemdesign.approvals.page.Page;
import com.agenticsystemdesign.approvals.web.ApprovalsController;
import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.ClickRequest;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterAnswer;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterRequest;
import com.agenticsystemdesign.approvals.web.ApprovalsController.Waiting;
import com.zaxxer.hikari.HikariDataSource;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.test.mock.MockChatModel;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

/** The app without Spring, with a database of its own: the same classes, tables and controller. */
public class Theatre implements AutoCloseable {

    public static final String IMOGEN = "BW-3107";
    public static final String MESSAGE = "Two of us are ill. Please refund their two seats.";
    public static final String PAID = "£64 was refunded.";
    public static final String CHANGED = "Nothing was refunded now: the order has changed since a colleague "
            + "looked at it. Refunded so far: £64.";
    public static final AgentProperties AGENT = new AgentProperties(
            new AgentProperties.Model("qwen3.5:4b", 8192, Meters.PRICE), new AgentProperties.Ollama("unused"),
            new AgentProperties.Limits(0.02, 12, Duration.ofMinutes(3)));

    public final HikariDataSource data = new HikariDataSource();
    public final JdbcClient jdbc;
    public final TransactionTemplate transaction;
    public final Letters letters;
    public final Conversations conversations;
    public AgentProperties agent = AGENT;
    public Cards cards;
    public BoxOffice office;

    public Theatre() {
        this("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
    }

    public Theatre(String url) {
        data.setJdbcUrl(url);
        data.setMinimumIdle(1);
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("data.sql"))
                .execute(data);
        jdbc = JdbcClient.create(data);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(data));
        letters = new Letters(jdbc);
        conversations = new Conversations(jdbc);
        cards = new Cards(jdbc);
        office = new BoxOffice(jdbc, transaction, cards);
    }

    public ApprovalsController app(ChatModel model) {
        return new ApprovalsController(forms(), office, cards, letters, model, agent);
    }

    public Map<String, Approvals> forms() {
        return Map.of("page", new Page(jdbc, office, letters, cards, conversations),
                "ours", new Desk(office, letters, cards, conversations),
                "by-hand", new ByHand(office, letters, cards, transaction));
    }

    // ── What the people do ────────────────────────────────────────────

    public LetterAnswer letter(String form, ChatModel model) {
        return app(model).write(new LetterRequest(form, MESSAGE));
    }

    /** A letter for which the model wants to refund this much. */
    public String card(String form, int pounds) {
        return letter(form, asksFor(pounds)).card();
    }

    public List<Waiting> waiting() {
        return app(says("unused")).waiting();
    }

    public ClickAnswer yes(String card, int read) {
        return app(says("Dear Imogen.")).click(card, new ClickRequest(true, read, null));
    }

    public ClickAnswer no(String card, ChatModel model) {
        return app(model).click(card, new ClickRequest(false, 1, "Two seats would be £64."));
    }

    public Order order() {
        return office.order(IMOGEN);
    }

    // ── What the model does ───────────────────────────────────────────

    public static MockChatModel says(String text) {
        return MockChatModel.thatResponds(text).thenRepeats();
    }

    /** One answer that calls refund once for each amount: a number, or the arguments as JSON. */
    public static MockChatModel asksFor(Object... amounts) {
        return MockChatModel.thatResponds(AiMessage.from(Arrays.stream(amounts).map(amount -> MockChatModel
                .toolCall("refund", amount instanceof String json ? json : "{\"amount\": " + amount + "}"))
                .toList())).thenResponds("Dear Imogen.").thenRepeats();
    }

    // ── What happens at the same time ─────────────────────────────────

    /** Lets somebody else hold the order's row for longer than anybody waits for it. */
    public <T> T whileTheOrderIsLocked(Callable<T> call) throws Exception {
        try (Connection somebody = hold("update orders set seats = seats")) {
            T came = call.call();
            somebody.rollback();
            return came;
        }
    }

    /**
     * Holds a row until all the others wait for it, and then lets go: the collision is forced, not hoped for. Who gets
     * the row first is up to H2. Each one's answer comes back, in the order given, or the exception that it got.
     */
    public List<Object> collide(String hold, Callable<?>... others) throws Exception {
        List<Future<Object>> all = new ArrayList<>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try (Connection first = hold(hold)) {
                for (Callable<?> other : others) {
                    all.add(threads.submit(() -> {
                        try {
                            return other.call();
                        } catch (Exception e) {
                            return e;
                        }
                    }));
                    awaitWaiting(all.size());
                }
                first.commit();
            }
        }
        List<Object> came = new ArrayList<>();
        for (Future<Object> one : all) {
            came.add(one.get());
        }
        return came;
    }

    public Connection hold(String sql) throws SQLException {
        Connection connection = data.getConnection();
        connection.setAutoCommit(false);
        connection.createStatement().execute(sql);
        return connection;
    }

    public void awaitWaiting(int sessions) throws InterruptedException {
        for (int i = 0; i < 6_000; i++) { // a minute: the others may still have to start a process
            if (jdbc.sql("select count(*) from information_schema.sessions where blocker_id is not null")
                    .query(Integer.class).single() == sessions) {
                return;
            }
            Thread.sleep(10);
        }
        throw new IllegalStateException("they never collided: " + sessions + " should wait for the row");
    }

    @Override
    public void close() {
        data.close();
    }
}
