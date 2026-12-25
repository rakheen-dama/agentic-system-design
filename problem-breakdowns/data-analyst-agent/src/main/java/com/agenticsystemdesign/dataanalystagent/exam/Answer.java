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
 * @param marked  whether the answer itself says that nobody has agreed to it
 * @param offers  what the desk showed first; empty for its rivals, who have nothing to show but SQL
 * @param clicked what the query gave that stood first, if only somebody who doesn't read would pick it; else null
 */
public record Answer(Said said, List<BigDecimal> numbers, boolean marked, String why, List<Offer> offers,
                     Answer clicked) {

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
                !reply.result().map(SavedResult::isOfficial).orElse(false), reply.text(), offers, null);
    }

    static Answer of(UncheckedSql.Reply reply) {
        Said said = switch (reply.said()) {
            case ROWS -> Said.FIGURES;
            case ASKS -> Said.ASKED;
            case NO -> Said.DECLINED;
            case FAILED -> Said.FAILED;
        };
        return new Answer(said, reply.table() == null ? List.of() : numbers(reply.table()), false,
                said == Said.FIGURES ? reply.sql() : reply.problem(), List.of(), null);
    }

    Answer unread(Answer clicked) {
        return new Answer(said, numbers, marked, why, offers, clicked);
    }

    static Answer notHeard(String why) {
        return new Answer(Said.NOT_HEARD, List.of(), false, why, List.of(), null);
    }

    private static List<BigDecimal> numbers(Table table) {
        return table.rows().stream().flatMap(List::stream).filter(Number.class::isInstance).map(Object::toString)
                .filter(number -> !number.matches("NaN|-?Infinity")).map(BigDecimal::new).toList();
    }
}
