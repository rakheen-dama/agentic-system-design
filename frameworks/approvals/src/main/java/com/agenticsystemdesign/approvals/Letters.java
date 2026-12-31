package com.agenticsystemdesign.approvals;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The customers' letters. */
@Component
public class Letters {

    /** @param form who answers it: page, ours or by-hand */
    public record Letter(String id, String form, String orderId, String message) { }

    private final JdbcClient jdbc;

    public Letters(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Letter add(String form, String orderId, String message) {
        Letter letter = new Letter("letter-" + UUID.randomUUID(), form, orderId, message);
        jdbc.sql("insert into letters (id, form, order_id, message) values (?, ?, ?, ?)")
                .params(letter.id(), form, orderId, message).update();
        return letter;
    }

    public Letter find(String id) {
        return jdbc.sql("select id, form, order_id, message from letters where id = ?").param(id)
                .query(Letter.class).single();
    }
}
