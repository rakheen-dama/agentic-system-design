package com.agenticsystemdesign.dataanalystagent.gate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What a query returned. A cell is a number, a boolean, null or a text of one line, and so is a column's name: none of
 * them can look like another line of the answer.
 *
 * @param cutOff there were more rows than the gate reads
 */
public record Table(List<Column> columns, List<List<Object>> rows, boolean cutOff) {

    public Table {
        columns = columns.stream().map(column -> new Column(oneLine(column.name()), column.type())).toList();
        rows = rows.stream().map(Table::cleaned).toList();
    }

    private static List<Object> cleaned(List<Object> row) {
        List<Object> cells = new ArrayList<>(); // List.of takes no nulls
        for (Object cell : row) {
            cells.add(cell == null || cell instanceof Number || cell instanceof Boolean ? cell
                    : oneLine(cell.toString()));
        }
        return Collections.unmodifiableList(cells);
    }

    /** Control characters and Unicode's own line and paragraph separators become spaces. */
    private static String oneLine(String text) {
        return text.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", " ");
    }
}
