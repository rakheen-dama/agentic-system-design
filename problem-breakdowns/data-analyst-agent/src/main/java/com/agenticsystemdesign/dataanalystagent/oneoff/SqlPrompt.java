package com.agenticsystemdesign.dataanalystagent.oneoff;

import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** What the model reads before it writes a query, and how its reply is read. */
@Component
public class SqlPrompt {

    private static final String SYSTEM = """
            You answer questions from the staff of Saltmarsh Cinemas, a group of eight cinemas, by writing one PostgreSQL \
            SELECT statement. Reply with the statement only.

            If the tables can't answer the question, reply with "NO:" and the reason. If it can mean two different things, \
            reply with "ASK:" and your question.""";

    private static final String CLEAN_TABLES = """
            Tables:
            CREATE TABLE order_facts (order_id int PRIMARY KEY, cinema text, region text /* 'Coast' or 'Inland' */, \
            business_day date /* runs from 06:00 to 06:00, so late shows count for the day before */, \
            channel text /* 'COUNTER' or 'ONLINE' */, tickets int /* number of tickets */, ticket_money numeric, \
            snack_money numeric, booking_fee numeric, refunded numeric, \
            takings numeric /* tickets + snacks + booking fee - refunds */);
            CREATE TABLE ticket_facts (ticket_id int PRIMARY KEY, order_id int REFERENCES order_facts, cinema text, \
            region text, business_day date, channel text, kind text /* 'ADULT', 'CHILD' or 'STUDENT' */, price numeric, \
            film text, screen int, starts_at timestamp);
            CREATE TABLE snack_facts (snack_id int PRIMARY KEY, order_id int REFERENCES order_facts, cinema text, \
            region text, business_day date, channel text, \
            product text /* 'Popcorn', 'Cola', 'Ice cream' or 'Nachos' */, quantity int, \
            amount numeric /* for the whole line */);

            Definitions:
            - Takings: tickets plus snacks plus booking fees, less refunds. Box office: ticket prices only, before refunds.""";

    private final Calendar calendar;

    public SqlPrompt(Calendar calendar) {
        this.calendar = calendar;
    }

    public List<Message> messages(String question) {
        return messages(CLEAN_TABLES, question);
    }

    /** @param tables the tables and definitions, for a prompt over other tables than the clean ones */
    public List<Message> messages(String tables, String question) {
        return List.of(Message.system(SYSTEM),
                Message.user(tables + "\n\n" + dates() + "\n\nQuestion: " + question));
    }

    public Message repair(String problem) {
        return Message.user(problem + "\nWrite the whole statement again, corrected.");
    }

    /** The statement in a reply, without the ``` fence that models like to put around it. */
    public String statement(String reply) {
        String[] parts = reply.split("```"); // what stands before the fence, in it and behind it
        String statement = parts.length > 1 ? parts[1].replaceFirst("(?i)^(postgre)?sql\\b", "") : reply;
        return statement.strip().replaceFirst("[;\\s]+$", "");
    }

    private String dates() {
        return """
                Today is %s. The data ends with %s.
                Last weekend: %s. Last week: %s. Last month: %s.""".formatted(
                day(calendar.today()), day(calendar.data().to()),
                days(calendar.lastWeekend(), " and "), days(calendar.lastWeek(), " to "),
                in("MMMM yyyy", calendar.lastMonth().from()));
    }

    private static String days(Period period, String joinedBy) {
        boolean oneMonth = period.from().getMonth() == period.to().getMonth();
        return in(oneMonth ? "EEEE d" : "EEEE d MMMM", period.from()) + joinedBy + day(period.to());
    }

    private static String day(LocalDate date) {
        return in("EEEE d MMMM yyyy", date);
    }

    private static String in(String pattern, LocalDate date) {
        return DateTimeFormatter.ofPattern(pattern, Locale.UK).format(date);
    }
}
