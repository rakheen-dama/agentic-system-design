package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.metered.*;
import dev.langchain4j.model.chat.ChatModel;
import java.nio.file.*;
import java.time.Duration;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A box office of its own for each case, in memory or in a file. */
public class World {
    static int n;
    public final JdbcClient jdbc; public final TransactionTemplate tx; public final BoxOffice office; public final Letters letters; public final Desk desk; public final ByHand byHand;
    public World() { this("jdbc:h2:mem:w" + ++n + ";DB_CLOSE_DELAY=-1"); }
    public World(String url) {
        var data = new JdbcDataSource(); data.setURL(url); jdbc = JdbcClient.create(data); tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        try { for (String s : new String(World.class.getResourceAsStream("/schema.sql").readAllBytes()).replaceAll("--.*", "").split(";")) if (!s.isBlank()) jdbc.sql(s).update(); } catch (Exception e) { throw new RuntimeException(e); }
        if (jdbc.sql("select count(*) from orders").query(Integer.class).single() == 0) jdbc.sql("insert into orders (id, customer, seats, paid) values ('BW-3107', 'Imogen Hale', 6, 192)").update();
        office = new BoxOffice(jdbc, tx); letters = new Letters(jdbc); desk = new Desk(office, letters, jdbc); byHand = new ByHand(office, letters, jdbc, tx);
    }
    public int refunded() { return office.order("BW-3107").refunded(); }
    /** A colleague at the counter. */
    public void counter(int pounds) { jdbc.sql("update orders set refunded = refunded + ?, version = version + 1").param(pounds).update(); }

    static final AgentProperties.Model QWEN = new AgentProperties.Model("qwen3.5:4b", 8192, new AgentProperties.Price(0.10, 0.50));
    static ChatModel ollama;
    static Run run;
    public static MeteredModel live() { if (ollama == null) ollama = ModelConfig.ollama("http://localhost:11434", QWEN, Duration.ofMinutes(3)); return metered(ollama); }
    public static MeteredModel metered(ChatModel client) { run = new Run("run", new AgentProperties.Limits(0.02, 12, Duration.ofMinutes(3))); return new MeteredModel(client, run, QWEN.price(), Duration.ofSeconds(90)); }
}
