package com.agenticsystemdesign.codereviewbot.tools;

import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Which lines of code each author was shown, written by the harness as it shows them. A finding or a verdict may cite
 * only these: a model can't point at code it never read.
 */
@Component
public class ShownCode {

    private final JdbcClient jdbc;

    ShownCode(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void record(String reviewId, String author, Side side, String path, int startLine, int endLine) {
        jdbc.sql("insert into shown_code values (:r, :a, :side, :p, :s, :e) on conflict do nothing")
                .param("r", reviewId).param("a", author).param("side", side.name()).param("p", path)
                .param("s", startLine).param("e", endLine).update();
    }

    /** Whether every line of the range was shown to this author, in one piece or several. */
    public boolean covers(String reviewId, String author, Side side, String path, int startLine, int endLine) {
        return startLine >= 1 && endLine >= startLine && jdbc.sql("""
                        select int8range(:s, :e, '[]') <@ range_agg(int8range(start_line, end_line, '[]'))
                        from shown_code where review_id = :r and author = :a and side = :side and path = :p""")
                .param("s", (long) startLine).param("e", (long) endLine).param("r", reviewId).param("a", author)
                .param("side", side.name()).param("p", path)
                .query((rs, n) -> rs.getBoolean(1)).single();   // no rows: null, read as false
    }
}
