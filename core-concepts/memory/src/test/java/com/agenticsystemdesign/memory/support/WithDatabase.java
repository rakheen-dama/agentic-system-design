package com.agenticsystemdesign.memory.support;

import com.agenticsystemdesign.memory.Customers;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import com.agenticsystemdesign.memory.log.MessageLog;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.read.Reader;
import com.agenticsystemdesign.memory.run.Runs;
import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The whole app on the scripted model and a real Postgres, with compose.yaml's image and settings. There is one container
 * for all test classes of a JVM; every test makes customers of its own.
 */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms",
        "agent.retry.max-delay=1ms"})
@Import(TestClock.class)
public abstract class WithDatabase {

    private static final String OWNER = "dunmallow";
    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName(OWNER).withUsername(OWNER).withPassword(OWNER)
            .withCommand("postgres", "-c", "fsync=off", "-c", "log_error_verbosity=terse");
    private static JdbcClient superuser;
    private static final AtomicInteger CUSTOMERS = new AtomicInteger();

    /** Null in a live test: there the model is a real one. */
    @Autowired(required = false) protected ScriptedModel model;
    @Autowired protected TestClock clock;
    @Autowired protected Customers customers;
    @Autowired protected MessageLog log;
    @Autowired protected FileQueries files;
    @Autowired protected Reader reader;
    @Autowired protected Runs runs;

    @DynamicPropertySource
    static void useTheContainer(DynamicPropertyRegistry settings) {
        POSTGRES.start(); // does nothing if it runs already
        settings.add("workshop.database-url", POSTGRES::getJdbcUrl);
        settings.add("spring.flyway.password", () -> OWNER);
    }

    @BeforeEach
    void startAgain() {
        clock.set("2026-12-01T10:00:00Z");
        if (model != null) {
            model.reset();
        }
    }

    /** A new customer without a message. */
    protected String customer(String name) {
        String id = "c" + CUSTOMERS.incrementAndGet();
        customers.add(id, name);
        return id;
    }

    /** Posts a message and has it read. */
    protected void tell(String customer, String on, String text, ReadingModel reads) {
        log.post(customer, log.time(on), text);
        model.respondWith(reads);
        reader.readAll(runs.start(), customer);
    }

    protected CustomerFile file(String customer, String day) {
        return files.file(customer, LocalDate.parse(day));
    }

    /** What the file says about the subject on that day; null for "not known". */
    protected String now(String customer, Subject subject, String day) {
        return file(customer, day).known(subject).map(fact -> fact.sentence().text()).orElse(null);
    }

    /** The number of the fact that rests on the sentence with these words, struck ones left out. */
    protected long fact(String customer, Subject subject, String words) {
        return file(customer, "2026-12-01").facts().stream().filter(fact -> fact.subject() == subject && fact.hasWords()
                && fact.sentence().text().contains(words)).map(Fact::id).findFirst().orElseThrow();
    }

    protected long remark(String customer, Subject subject, String words) {
        return file(customer, "2026-12-01").remarks().stream().filter(remark -> remark.subject() == subject
                && remark.sentence().text().contains(words)).map(remark -> remark.id()).findFirst().orElseThrow();
    }

    /** The customer's sentence that has these words. */
    protected Sentence sentence(String customer, String words) {
        return log.all(customer, LocalDate.MAX.withYear(9999)).stream().flatMap(message -> message.sentences().stream())
                .filter(sentence -> sentence.text().contains(words)).findFirst().orElseThrow();
    }

    /** Past every right: for what a test has to know or to prepare, and no login of the app may do. */
    protected static synchronized JdbcClient superuser() {
        if (superuser == null) {
            superuser = JdbcClient.create(new SingleConnectionDataSource(POSTGRES.getJdbcUrl(), OWNER, OWNER, true));
        }
        return superuser;
    }

    protected static Instant at(String time) {
        return Instant.parse(time);
    }
}
