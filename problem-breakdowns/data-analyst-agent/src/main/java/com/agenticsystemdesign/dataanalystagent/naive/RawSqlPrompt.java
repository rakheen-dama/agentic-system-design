package com.agenticsystemdesign.dataanalystagent.naive;

import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.oneoff.SqlPrompt;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The usual start: the tables as the tills write them, commented, and how takings, box office and business days are
 * defined. Not the other agreed figures: the README says what that costs.
 */
@Component
public class RawSqlPrompt {

    private static final String TABLES = """
            Tables:
            CREATE TABLE cinemas (id int PRIMARY KEY, name text, region text /* 'Coast' or 'Inland' */, screens int);
            CREATE TABLE orders (id int PRIMARY KEY, cinema_id int REFERENCES cinemas, \
            paid_at timestamp /* when the customer paid */, channel text /* 'COUNTER' or 'ONLINE' */, \
            booking_fee numeric /* 0 at the counter */);
            CREATE TABLE tickets (id int PRIMARY KEY, order_id int REFERENCES orders, \
            screening_id int REFERENCES screenings, kind text /* 'ADULT', 'CHILD' or 'STUDENT' */, \
            price numeric /* of this one ticket */);
            CREATE TABLE snacks (id int PRIMARY KEY, order_id int REFERENCES orders, \
            product text /* 'Popcorn', 'Cola', 'Ice cream' or 'Nachos' */, quantity int, \
            amount numeric /* for the whole line, quantity included */);
            CREATE TABLE refunds (id int PRIMARY KEY, order_id int REFERENCES orders, amount numeric, \
            refunded_at timestamp, reason text);
            CREATE TABLE films (id int PRIMARY KEY, title text, certificate text, released_on date);
            CREATE TABLE screenings (id int PRIMARY KEY, cinema_id int REFERENCES cinemas, \
            film_id int REFERENCES films, screen int, starts_at timestamp, seats int /* seats on offer */);
            CREATE TABLE closures (cinema_id int REFERENCES cinemas, closed_from date, \
            closed_to date /* the last closed day */, reason text);

            Definitions:
            - Takings: tickets plus snacks plus booking fees, less refunds. Box office: ticket prices only, before refunds.
            - A refund counts on the day on which its order was paid.
            - A business day runs from 06:00 to 06:00, because late shows end after midnight. The business day of an order \
            is (paid_at - interval '6 hours')::date.""";

    private final SqlPrompt prompt;

    public RawSqlPrompt(SqlPrompt prompt) {
        this.prompt = prompt;
    }

    public List<Message> messages(String question) {
        return prompt.messages(TABLES, question);
    }
}
