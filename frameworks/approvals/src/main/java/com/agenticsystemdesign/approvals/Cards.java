package com.agenticsystemdesign.approvals;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The questions to a person, and what came of them. */
@Component
public class Cards {

    /** The columns are explained in schema.sql. */
    public record Card(String id, String letter, String asks, String request, String said, String result) { }

    private final JdbcClient jdbc;

    public Cards(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public String add(String letter, String asks, String request) {
        String id = "card-" + UUID.randomUUID();
        jdbc.sql("insert into cards (id, letter, asks, request) values (?, ?, ?, ?)")
                .params(id, letter, asks, request).update();
        return id;
    }

    /** Writes the click down. One click counts, whoever else clicks at the same time, in any process. */
    public Card answer(Decision said) {
        int rows = jdbc.sql("update cards set said = ?, result = ? where id = ? and said is null")
                .params(said.yes() ? "YES" : "NO",
                        said.yes() ? null : "Nothing was refunded now: " + said.reason(),
                        said.card()).update();
        if (rows == 0) {
            throw new Conflict("this card was answered before: look at the order");
        }
        return find(said.card());
    }

    /** What the till did. Added to what is there: a card can hold two calls. */
    public void result(String id, String result) {
        int rows = jdbc.sql("update cards set result = concat_ws(' ', result, ?) where id = ?")
                .params(result, id).update();
        if (rows == 0) { // money without a card: the payment is undone
            throw new IllegalStateException("no such card");
        }
    }

    public Card find(String id) {
        return jdbc.sql("select * from cards where id = ?").param(id).query(Card.class).optional()
                .orElseThrow(() -> new Conflict("there is no such card"));
    }

    /** The open cards, and every yes that nothing came of (yet). */
    public List<Card> waiting() {
        return jdbc.sql("select * from cards where said is null or said = 'YES' and result is null")
                .query(Card.class).list();
    }
}
