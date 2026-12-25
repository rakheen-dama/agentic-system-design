package com.agenticsystemdesign.memory;

import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.MessageLog;
import com.agenticsystemdesign.memory.log.Tx;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The workshop's six customers and what they wrote in 2026, from {@code customers.yaml}. */
@Component
public class Customers implements ApplicationRunner {

    private record Customer(String id, String name, List<Letter> messages) { }

    private record Letter(String on, String text) { }

    private final Tx writer;
    private final JdbcClient assistant;
    private final MessageLog log;
    private final Flyway owner;

    Customers(Tx writer, JdbcClient assistant, MessageLog log, Flyway owner) {
        this.writer = writer;
        this.assistant = assistant;
        this.log = log;
        this.owner = owner;
    }

    /** An empty database gets the demo's customers. One that isn't stays as it is, forgotten subjects included. */
    @Override
    public void run(ApplicationArguments args) throws IOException {
        if (assistant.sql("select count(*) from customer").query(Long.class).single() == 0) {
            load();
        }
    }

    /** For the demo only: past every right and seal, and numbered from 1 again. */
    public void reset() throws IOException {
        JdbcClient.create(owner.getConfiguration().getDataSource())
                .sql("truncate customer restart identity cascade").update();
        load();
    }

    private void load() throws IOException {
        try (InputStream file = Customers.class.getResourceAsStream("/customers.yaml")) {
            for (Customer customer : YAMLMapper.builder().build().readValue(file, Customer[].class)) {
                add(customer.id(), customer.name());
                customer.messages().forEach(letter -> log.post(customer.id(), log.time(letter.on()), letter.text()));
            }
        }
    }

    public void add(String id, String name) {
        writer.of(id, db -> {
            db.sql("insert into customer values (:id, :name)").param("id", id).param("name", name).update();
            for (Subject subject : Subject.values()) {
                db.sql("insert into subject (customer_id, name) values (:id, :subject)").param("id", id)
                        .param("subject", subject.name()).update();
            }
            return id;
        });
    }
}
