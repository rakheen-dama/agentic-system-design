package com.agenticsystemdesign.memory.tidy;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Remark;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Sentence;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What waits for a person: every fact that ended something, until somebody has seen it, every open remark, and every
 * key of a house whose address was struck.
 */
@Component
public class DeskList {

    /** @param ended what it ended, on its own subject and, for an address, at the old house */
    public record Ending(Fact fact, List<Fact> ended) { }

    /** @param facts what the subject says now, and what is announced for it */
    public record Open(Remark remark, List<Fact> facts) { }

    /** A house. One whose address was struck keeps its number, and its keys come back with a new address for it. */
    public record Place(int number, LocalDate startsOn, String address, boolean struck) { }

    /** A key or a parking space that is of no use, because no address tells its house. */
    public record Stranded(long fact, Subject subject, int place, Sentence sentence) { }

    public record Waiting(String customer, List<Ending> endings, List<Open> remarks, List<Place> places,
                          List<Stranded> stranded) { }

    private final JdbcClient assistant;
    private final FileQueries files;

    public DeskList(JdbcClient assistant, FileQueries files) {
        this.assistant = assistant;
        this.files = files;
    }

    public List<Waiting> waiting() {
        return assistant.sql("select customer_id from customer order by customer_id").query(String.class).list()
                .stream().map(customer -> waiting(files.today(customer)))
                .filter(waiting -> !waiting.endings().isEmpty() || !waiting.remarks().isEmpty()
                        || !waiting.stranded().isEmpty()).toList();
    }

    private Waiting waiting(CustomerFile file) {
        List<Ending> endings = file.facts().stream().filter(fact -> fact.hasWords() && !fact.seen())
                .map(fact -> new Ending(fact, file.facts().stream()
                        .filter(ended -> ended.endedBy() != null && ended.endedBy() == fact.id()).toList()))
                .filter(ending -> !ending.ended().isEmpty()).toList();
        List<Open> remarks = file.remarks().stream().map(remark -> new Open(remark, Stream.of(
                file.known(remark.subject()), file.announced(remark.subject())).flatMap(Optional::stream).toList()))
                .toList();
        return new Waiting(file.customerId(), endings, remarks, places(file.customerId()),
                stranded(file.customerId()));
    }

    private List<Stranded> stranded(String customer) {
        return assistant.sql("""
                select fact_id, subject, place, sentence_id, said_on, text
                from fact f join sentence s using (sentence_id, customer_id) join message m using (message_id)
                where f.customer_id = :customer and struck_at is null and place > 1
                  and not exists (select from place p where p.customer_id = f.customer_id and p.place = f.place)
                order by fact_id""").param("customer", customer).query((row, n) -> new Stranded(
                        row.getLong("fact_id"), Subject.valueOf(row.getString("subject")), row.getInt("place"),
                        FileQueries.sentence(row, n))).list();
    }

    private List<Place> places(String customer) {
        return assistant.sql("""
                select place, starts_on, coalesce(text, '(forgotten)') as address, struck_at is not null as struck
                from fact left join sentence using (sentence_id, customer_id)
                where customer_id = :customer and subject = :address order by place, fact_id""")
                .param("customer", customer).param("address", Subject.ADDRESS.name())
                .query((row, n) -> new Place(row.getInt("place"), row.getObject("starts_on", LocalDate.class),
                        row.getString("address"), row.getBoolean("struck"))).list();
    }
}
