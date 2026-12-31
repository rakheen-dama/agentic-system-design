package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Approvals.Outcome;
import com.agenticsystemdesign.approvals.metered.*;
import com.zaxxer.hikari.HikariDataSource;
import dev.langchain4j.model.chat.ChatModel;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A box office of its own for each case, in memory or in a file, through the pool that Spring Boot uses. */
public class World implements AutoCloseable {
    static final String ORDER = "BW-3107", OTHER = "BW-1";
    /** The module's URL. Without the setting H2 writes a commit to the disk up to half a second later. */
    static String file(java.nio.file.Path dir) { return "jdbc:h2:file:" + dir + "/box;WRITE_DELAY=0"; }
    static int n;
    public final DataSource data; public final JdbcClient jdbc; public final TransactionTemplate tx; public final Cards cards; public final Letters letters; public final Conversations talk; public BoxOffice office;
    public World() { this("jdbc:h2:mem:w" + ++n + ";LOCK_TIMEOUT=300"); }
    public World(String url) {
        var pool = new HikariDataSource(); pool.setJdbcUrl(url); pool.setMinimumIdle(1); data = pool; jdbc = JdbcClient.create(data); tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        try { for (String s : new String(World.class.getResourceAsStream("/schema.sql").readAllBytes()).replaceAll("--.*", "").split(";")) if (!s.isBlank()) jdbc.sql(s).update(); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        if (jdbc.sql("select count(*) from orders").query(Integer.class).single() == 0) jdbc.sql("insert into orders (id, customer, seats, paid) values ('BW-3107', 'Imogen Hale', 6, 192), ('BW-1', 'Someone Else', 6, 192)").update();
        cards = new Cards(jdbc); letters = new Letters(jdbc); talk = new Conversations(jdbc); office = new BoxOffice(jdbc, tx, cards);
    }
    @Override public void close() { ((HikariDataSource) data).close(); }

    Map<String, Approvals> forms() { return Map.of("page", new Page(jdbc, office, letters, cards, talk), "ours", new Desk(office, letters, cards, talk), "by-hand", new ByHand(office, letters, cards, tx)); }
    /** As the controller: the caller names the form for a letter; for a card the letter's row does. */
    Outcome write(String form, String order, String message, MeteredModel model) { return forms().get(form).answer(order, message, model); }
    Outcome click(Decision said, MeteredModel model) { return forms().get(letters.find(cards.find(said.card()).letter()).form()).decide(said, model); }

    /** What GET /cards shows. */
    record Shown(String card, String asks, String said, Order order, int version, String letter) { }
    List<Shown> screen() { return cards.waiting().stream().map(c -> { var l = letters.find(c.letter()); Order o = office.order(l.orderId()); return new Shown(c.id(), c.asks(), c.said(), o, o.version(), l.message()); }).toList(); }
    public int refunded() { return office.order(ORDER).refunded(); }
    public int version() { return office.order(ORDER).version(); }

    static final AgentProperties.Model QWEN = new AgentProperties.Model("qwen3.5:4b", 8192, new AgentProperties.Price(0.10, 0.50));
    static ChatModel ollama; static Run run;
    public static MeteredModel live() { if (ollama == null) ollama = ModelConfig.ollama("http://localhost:11434", QWEN, Duration.ofMinutes(3)); return metered(ollama); }
    public static MeteredModel metered(ChatModel client) { run = new Run("run", new AgentProperties.Limits(0.02, 12, Duration.ofMinutes(3))); return new MeteredModel(client, run, QWEN.price(), Duration.ofSeconds(90)); }
}
