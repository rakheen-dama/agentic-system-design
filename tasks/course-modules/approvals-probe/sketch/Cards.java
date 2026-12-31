package com.agenticsystemdesign.approvals;

import com.agenticsystemdesign.approvals.Letters.Letter;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The questions to a person. A closed one stays, so that a letter remembers that somebody was asked. */
public class Cards {

    public record Card(String id, String letter, String orderId, int pounds, boolean open, String request) { }

    private final JdbcClient jdbc;

    public Cards(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    String add(Letter letter, int pounds, String request) {
        String id = "card-" + UUID.randomUUID();
        jdbc.sql("insert into cards (id, letter, order_id, pounds, request) values (?, ?, ?, ?, ?)")
                .params(id, letter.id(), letter.orderId(), pounds, request).update();
        return id;
    }

    Card open(String id) {
        return jdbc.sql("select * from cards where id = ? and open").param(id).query(Card.class).optional()
                .orElseThrow(() -> new Conflict("there is no open card " + id + ": look at the order"));
    }

    /** Holds the card until the transaction ends: a second click waits, and then there is no open card. */
    Card hold(String id) {
        jdbc.sql("select id from cards where id = ? for update").param(id).query(String.class).optional();
        return open(id);
    }

    String letterOf(String id) {
        return jdbc.sql("select letter from cards where id = ?").param(id).query(String.class).single();
    }

    /** Closes it. @return the card for the one caller who closed it, and null for everybody else */
    Card useUp(String id) {
        return jdbc.sql("update cards set open = false where id = ? and open").param(id).update() == 1
                ? jdbc.sql("select * from cards where id = ?").param(id).query(Card.class).single() : null;
    }

    boolean asked(String letter) {
        return jdbc.sql("select count(*) from cards where letter = ?").param(letter).query(Integer.class).single() > 0;
    }

    public List<Card> open() {
        return jdbc.sql("select * from cards where open").query(Card.class).list();
    }
}
