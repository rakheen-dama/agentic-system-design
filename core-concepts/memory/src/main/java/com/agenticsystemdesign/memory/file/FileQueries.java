package com.agenticsystemdesign.memory.file;

import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentence;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Loads a customer's file. The view {@code period} has worked out the ends. */
@Component
public class FileQueries {

    private static final String FACTS = """
            select fact_id, subject, place, begins, ends, ended_by, seen_at is not null as seen,
                   sentence_id, said_on, text
            from period p left join sentence s using (sentence_id, customer_id) left join message m using (message_id)
            where p.customer_id = :customer order by fact_id""";
    private static final String REMARKS = """
            select remark_id, subject, place, in_file, sentence_id, said_on, text
            from open_remark r join sentence s using (sentence_id, customer_id) join message m using (message_id)
            where r.customer_id = :customer order by said_at, remark_id""";
    private static final String CUSTOMER = """
            select name, count(*) filter (where state = 'UNREAD') as unread,
                   count(*) filter (where state = 'UNREADABLE') as unreadable
            from customer left join message using (customer_id) where customer_id = :customer group by name""";

    private final JdbcClient assistant;
    private final TransactionTemplate oneMoment;
    private final Clock clock;

    public FileQueries(JdbcClient assistant, TransactionTemplate oneMoment, Clock clock) {
        this.assistant = assistant;
        this.oneMoment = oneMoment;
        this.clock = clock;
    }

    /** @throws Refused if there is no such customer */
    public CustomerFile today(String customer) {
        return file(customer, LocalDate.now(clock));
    }

    public CustomerFile file(String customer, LocalDate day) {
        return oneMoment.execute(status -> file(assistant, customer, day));
    }

    /** The same inside a transaction, which has the customer's lock: nobody changes it meanwhile. */
    public static CustomerFile file(JdbcClient db, String customer, LocalDate day) {
        List<Fact> facts = db.sql(FACTS).param("customer", customer).query((row, n) -> new Fact(row.getLong("fact_id"),
                Subject.valueOf(row.getString("subject")), row.getObject("place", Integer.class), sentence(row, n),
                row.getObject("begins", LocalDate.class), row.getObject("ends", LocalDate.class),
                row.getObject("ended_by", Long.class), row.getBoolean("seen"))).list();
        List<Remark> remarks = db.sql(REMARKS).param("customer", customer).query((row, n) -> new Remark(
                row.getLong("remark_id"), Subject.valueOf(row.getString("subject")),
                row.getObject("place", Integer.class), sentence(row, n), row.getBoolean("in_file"))).list();
        return db.sql(CUSTOMER).param("customer", customer).query((row, n) -> new CustomerFile(customer,
                row.getString("name"), day, facts, remarks, row.getInt("unread"), row.getInt("unreadable"))).optional()
                .orElseThrow(() -> Refused.notFound("there is no customer " + customer));
    }

    /** From a row with sentence_id, said_on and text; null if it has none. */
    public static Sentence sentence(ResultSet row, int number) throws SQLException {
        return row.getObject("sentence_id") == null ? null : new Sentence(row.getLong("sentence_id"),
                row.getObject("said_on", LocalDate.class), row.getString("text"));
    }
}
