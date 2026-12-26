package com.agenticsystemdesign.memory.answer;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.log.Sentence;
import java.util.Comparator;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Finds sentences with the question's words, for what has no place in the file. One whose facts have all
 * ended stays out: without its dates it would look as good as new.
 */
@Component
public class Lookup {

    static final int MOST = 6;

    private static final String SQL = """
            with wanted as (
              select string_agg(quote_literal(word), ' | ')::tsquery as words
              from unnest(tsvector_to_array(to_tsvector('english', :question))) word
              where not to_tsvector('english', :name) @@ quote_literal(word)::tsquery)
            select s.sentence_id, said_on, text from wanted, sentence s join message m using (message_id)
            where s.customer_id = :customer and said_on <= :day and search @@ words
              and s.sentence_id <> all(:shown)
              and not coalesce((select bool_and(p.ends is not null and p.ends <= :day)
                                from period p where p.sentence_id = s.sentence_id), false)
            order by ts_rank(search, words) desc, s.sentence_id desc limit :most""";

    private final JdbcClient assistant;

    public Lookup(JdbcClient assistant) {
        this.assistant = assistant;
    }

    /** The best matches, oldest first, without those that the file shows already. */
    public List<Sentence> find(CustomerFile file, String question) {
        return assistant.sql(SQL).param("question", question).param("name", file.name())
                .param("customer", file.customerId()).param("day", file.day()).param("most", MOST)
                .param("shown", file.sentences().stream().mapToLong(Sentence::id).toArray())
                .query(FileQueries::sentence).list().stream()
                .sorted(Comparator.comparing(Sentence::on).thenComparing(Sentence::id)).toList();
    }
}
