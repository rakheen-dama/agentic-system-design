package com.agenticsystemdesign.memory;

import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.MessageLog;
import com.agenticsystemdesign.memory.log.Tx;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The workshop's six customers and what they wrote in 2026, from {@code customers.yaml}. */
@Component
@DependsOnDatabaseInitialization
public class Customers implements InitializingBean {

    private record Customer(String id, String name, List<Letter> messages) { }

    private record Letter(String on, String text) { }

    private final Tx writer;
    private final JdbcClient assistant;
    private final MessageLog log;
    private final Flyway owner;

    Customers(@Qualifier("writer") Tx writer, JdbcClient assistant, MessageLog log, Flyway owner) {
        this.writer = writer;
        this.assistant = assistant;
        this.log = log;
        this.owner = owner;
    }

    /** Before the first request, an empty database gets the demo's customers. Any other stays as it is. */
    @Override
    public void afterPropertiesSet() throws IOException {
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

    /** All of them or none, so that an app killed meanwhile finds an empty database: the calls join one transaction. */
    private void load() throws IOException {
        try (InputStream file = Customers.class.getResourceAsStream("/customers.yaml")) {
            Customer[] all = YAMLMapper.builder().build().readValue(file, Customer[].class);
            writer.inTransaction("everybody", db -> {
                for (Customer customer : all) {
                    add(customer.id(), customer.name());
                    customer.messages().forEach(letter ->
                            log.post(customer.id(), log.time(letter.on()), letter.text()));
                }
                return all.length;
            });
        }
    }

    public void add(String id, String name) {
        writer.inTransaction(id, db -> {
            db.sql("insert into customer values (:id, :name)").param("id", id).param("name", name).update();
            return Stream.of(Subject.values()).mapToInt(subject -> db.sql("insert into subject values (:id, :subject)")
                    .param("id", id).param("subject", subject.name()).update()).sum();
        });
    }
}
