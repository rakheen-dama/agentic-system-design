package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.answer.SavedResult;
import com.agenticsystemdesign.dataanalystagent.desk.Reply;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql;
import com.agenticsystemdesign.dataanalystagent.read.Offer;
import java.math.BigDecimal;
import java.util.List;

/**
 * What a candidate said to a question, as the grader sees it.
 *
 * @param marked whether the answer itself says that nobody has agreed to it
 * @param offers what the desk showed first; empty for its rivals, who have nothing to show but SQL
 */
public record Answer(Said said, List<BigDecimal> numbers, boolean marked, String why, List<Offer> offers) {

    public enum Said {
        FIGURES, ASKED, DECLINED,
        /** No query that runs, or none that holds. */
        FAILED,
        /** No model, no database, a limit or a mistake of ours: the candidate wasn't heard. */
        NOT_HEARD
    }

    static Answer of(Reply reply, List<Offer> offers) {
        Said said = switch (reply.status()) {
            case ANSWERED -> Said.FIGURES;
            case OFFERED -> Said.ASKED;
            case DECLINED -> Said.DECLINED;
            case STOPPED -> Said.FAILED;
            case BROKEN_OFF -> Said.NOT_HEARD;
        };
        return new Answer(said, reply.result().map(result -> numbers(result.table())).orElse(List.of()),
                !reply.result().map(SavedResult::isOfficial).orElse(false), reply.text(), offers);
    }

    static Answer of(UncheckedSql.Reply reply) {
        return switch (reply) {
            case UncheckedSql.Reply.Rows(String sql, Table table) -> plain(Said.FIGURES, numbers(table), sql);
            case UncheckedSql.Reply.Asks() -> plain(Said.ASKED, List.of(), "");
            case UncheckedSql.Reply.No() -> plain(Said.DECLINED, List.of(), "");
            case UncheckedSql.Reply.Failed(String problem) -> plain(Said.FAILED, List.of(), problem);
        };
    }

    static Answer notHeard(String why) {
        return plain(Said.NOT_HEARD, List.of(), why);
    }

    private static Answer plain(Said said, List<BigDecimal> numbers, String why) {
        return new Answer(said, numbers, false, why, List.of());
    }

    private static List<BigDecimal> numbers(Table table) {
        return table.rows().stream().flatMap(List::stream).filter(Number.class::isInstance).map(Object::toString)
                .filter(number -> !number.matches("NaN|-?Infinity")).map(BigDecimal::new).toList();
    }
}
