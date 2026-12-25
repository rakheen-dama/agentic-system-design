package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.desk.Reply;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * What a candidate said to a question, as the grader sees it.
 *
 * @param reply the desk's own reply, if it was the desk
 */
public record Answer(Said said, List<BigDecimal> numbers, boolean official, String why, Optional<Reply> reply) {

    public enum Said {
        FIGURES, ASKED, DECLINED,
        /** No query that runs, or none that holds. */
        FAILED,
        /** No model, no database, or a limit: the candidate wasn't heard, and there is nothing to grade. */
        NOT_HEARD
    }

    static Answer of(Reply reply) {
        Said said = switch (reply.status()) {
            case ANSWERED -> Said.FIGURES;
            case ASKED -> Said.ASKED;
            case DECLINED -> Said.DECLINED;
            case STOPPED -> Said.FAILED;
            case OUT_OF_BUDGET -> Said.NOT_HEARD;
        };
        return new Answer(said, reply.result().map(result -> numbers(result.table())).orElse(List.of()),
                reply.result().filter(result -> result.isOfficial()).isPresent(), reply.text(), Optional.of(reply));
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
        return new Answer(said, numbers, false, why, Optional.empty());
    }

    private static List<BigDecimal> numbers(Table table) {
        return table.rows().stream().flatMap(List::stream).filter(Number.class::isInstance).map(Object::toString)
                .filter(number -> !number.matches("NaN|-?Infinity")).map(BigDecimal::new).toList();
    }
}
