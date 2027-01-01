package com.agenticsystemdesign.deepresearchagent.research;

import com.agenticsystemdesign.deepresearchagent.reader.Note;
import com.agenticsystemdesign.deepresearchagent.sources.Sources;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.util.List;
import java.util.Optional;

/**
 * What came of one question.
 *
 * @param searches the words of each search: the two of the question, then one for each finding that was
 *                 followed up
 * @param rows     every page that they brought, read or not
 */
public record Result(Ended ended, List<String> searches, List<Row> rows) {

    public enum Ended {
        SEARCHED,
        /** The run's calls or its money were used up. */
        RUN_LIMIT,
        /** The model didn't answer. */
        NO_MODEL
    }

    public Result {
        searches = List.copyOf(searches);
        rows = List.copyOf(rows);
    }

    /** A number, YES, NO, THEY_DISAGREE or NOT_KNOWN: what the independent sources say together. */
    public String answer() {
        return Sources.together(counted().stream().flatMap(row -> row.note().stream()).map(Note::answer)
                .toList());
    }

    /** The independent sources. */
    public List<Row> counted() {
        return rows.stream().filter(row -> row.standing().equals(Optional.of(Standing.COUNTS))).toList();
    }
}
