package com.agenticsystemdesign.deepresearchagent.report;

import com.agenticsystemdesign.deepresearchagent.ledger.Ledger.Written;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The report. It begins with the list that a person settled and says for each question how far somebody
 * looked; then comes what was found. Code writes every line, from the ledger alone.
 */
public final class Report {

    /** The last line while there is more to come. */
    public static final String WORKING = "still working";

    private Report() { }

    /** @param working is somebody working on it? If not, a question without a result was broken off */
    public static String of(Written report, boolean working) {
        String found = IntStream.rangeClosed(1, report.list().size()).filter(report.results()::containsKey)
                .filter(nr -> !report.results().get(nr).searches().isEmpty())
                .mapToObj(nr -> "\n\n" + Section.of(nr, report.asked(), report.list().get(nr - 1),
                        report.results().get(nr)))
                .collect(Collectors.joining());
        return list(report, working) + found + (working ? "\n\n" + WORKING : "") + "\n";
    }

    private static String list(Written report, boolean working) {
        Lines lines = new Lines();
        lines.wrap(report.asked().asks(), "");
        for (int nr = 1; nr <= report.list().size(); nr++) {
            Question question = report.list().get(nr - 1);
            Result result = report.results().get(nr);
            String howFar = result != null ? Section.inShort(result) : !working ? "BROKEN OFF: start it anew"
                    : nr == report.results().size() + 1 ? "being looked at" : "waiting";
            lines.add("  %2d  %-48s  %s".formatted(nr, Lines.shortened(question.text(), 48), howFar));
        }
        lines.add("This report looked for nothing else.");
        return lines.toString();
    }
}
