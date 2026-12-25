package com.agenticsystemdesign.memory.tidy;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Remark;
import com.agenticsystemdesign.memory.file.Subject;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What waits for a person: every fact that ended something, until somebody has seen it, and every open remark. */
@Component
public class DeskList {

    /** @param ended what it ended, on its own subject and, for an address, the keys and parking spaces of the old one */
    public record Ending(Fact fact, List<Fact> ended) { }

    /** @param facts what the subject says now, and what is announced for it */
    public record Open(Remark remark, List<Fact> facts) { }

    /** A house. One whose address was struck still has its number, and its keys come back with a new address for it. */
    public record Place(int number, LocalDate startsOn, String address, boolean struck) { }

    public record Waiting(String customer, List<Ending> endings, List<Open> remarks, List<Place> places) { }

    private final JdbcClient assistant;
    private final FileQueries files;

    public DeskList(JdbcClient assistant, FileQueries files) {
        this.assistant = assistant;
        this.files = files;
    }

    public List<Waiting> waiting() {
        return assistant.sql("select customer_id from customer order by customer_id").query(String.class).list().stream()
                .map(customer -> waiting(files.today(customer)))
                .filter(waiting -> !waiting.endings().isEmpty() || !waiting.remarks().isEmpty()).toList();
    }

    private Waiting waiting(CustomerFile file) {
        List<Ending> endings = file.facts().stream().filter(fact -> fact.hasWords() && !fact.seen())
                .map(fact -> new Ending(fact, file.facts().stream()
                        .filter(ended -> ended.endedBy() != null && ended.endedBy() == fact.id()).toList()))
                .filter(ending -> !ending.ended().isEmpty()).toList();
        List<Open> remarks = file.remarks().stream().map(remark -> new Open(remark, Stream.of(
                file.known(remark.subject()), file.announced(remark.subject())).flatMap(fact -> fact.stream()).toList()))
                .toList();
        return new Waiting(file.customerId(), endings, remarks, places(file.customerId()));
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
