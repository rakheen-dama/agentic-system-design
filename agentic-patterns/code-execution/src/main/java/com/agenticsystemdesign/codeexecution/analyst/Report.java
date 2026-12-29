package com.agenticsystemdesign.codeexecution.analyst;

import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import com.agenticsystemdesign.codeexecution.tools.Reads;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * What Ines sees. Our sentences start at the margin and hold only what our code knows; a program's, a query's or a
 * model's text stands behind the mark of {@link Outside}.
 */
public final class Report {

    private final int allDeliveries;
    private final int allCustomers;

    public Report(int allDeliveries, int allCustomers) {
        this.allDeliveries = allDeliveries;
        this.allCustomers = allCustomers;
    }

    public String write(Run run, Answer answer) {
        List<String> out = new ArrayList<>();
        List<Attempt> tries = answer.tries();
        tries.stream().filter(attempt -> !attempt.finished()).forEach(stopped -> stop(out, answer.noun(), stopped));
        String noun = answer.noun();
        switch (answer.kind()) {
            case PRINTED -> finished(out, noun, tries.getLast());
            case SAID -> add(out, "The model says, not checked:", answer.text());
            case CANT_TELL -> add(out, "The model says, not checked; no " + noun + " ran for this answer:", answer.text());
            case NO_SANDBOX -> out.add("No answer: without a sandbox no program runs. Start Docker, and ask again.");
            case NONE -> out.add(tries.isEmpty() ? "No answer: the model's reply was empty or cut off."
                    : "No answer: " + tries.size() + " tries, and none came to its end.");
        }
        if (tries.isEmpty() && answer.reads().calls() > 0) {
            out.add("Counted by us: " + read(answer.reads()) + ", all of it into the model's context. "
                    + refused(answer.reads()));
        }
        out.add(String.format(Locale.ROOT, "The model was asked %d times, for %.1f seconds. Details: /runs/%s",
                run.totals().calls(), seconds(run), run.id()));
        return String.join("\n", out) + "\n";
    }

    /** For a program that no model wrote. */
    public String write(Attempt attempt) {
        List<String> out = new ArrayList<>();
        if (attempt.finished()) {
            printed(out, "program", attempt);
        } else {
            stop(out, "program", attempt);
        }
        return String.join("\n", out) + "\n";
    }

    private void finished(List<String> out, String noun, Attempt attempt) {
        printed(out, noun, attempt);
        add(out, "The " + noun + ", " + attempt.code().lines().count() + " lines:", attempt.code());
    }

    private void printed(List<String> out, String noun, Attempt attempt) {
        boolean isProgram = noun.equals("program");
        add(out, isProgram ? "Printed by the program, not checked:" : "Returned by the query, not checked:",
                attempt.printed());
        out.add("Counted by us: " + (isProgram ? "it " + read(attempt.reads()) + ". " + refused(attempt.reads())
                : "it ran on a copy of March's " + allDeliveries + " deliveries and " + allCustomers + " customers."));
        leftOver(out, attempt);
    }

    private static void stop(List<String> out, String noun, Attempt attempt) {
        if (attempt.ending() == Ending.NOTHING_WRITTEN) {
            out.add("The model's reply held no complete " + noun + ".");
            return;
        }
        String where = attempt.line() == 0 ? "" : " (line " + attempt.line() + " of the " + noun + ")";
        out.add("Stopped: " + (attempt.ending() == Ending.NO_SANDBOX ? "no sandbox" : attempt.stop() + where));
        String theirs = attempt.ending() == Ending.NO_SANDBOX ? attempt.stop() : attempt.lineOfCode();
        if (!theirs.isEmpty()) {
            out.add(Outside.show(theirs));
        }
        leftOver(out, attempt);
    }

    private static void leftOver(List<String> out, Attempt attempt) {
        if (attempt.leftOver() != null) {
            out.add("The container " + attempt.leftOver() + " may still be there. The app removes it when it starts again.");
        }
    }

    private String read(Reads reads) {
        return "read %d of March's %d deliveries and %d customers, in %d call%s".formatted(reads.deliveries(), allDeliveries,
                reads.customers(), reads.calls(), reads.calls() == 1 ? "" : "s");
    }

    private static String refused(Reads reads) {
        return reads.refusals().isEmpty() ? "Nothing was refused."
                : reads.refusals().size() + " refused, the last because: " + reads.refusals().getLast() + ".";
    }

    private static void add(List<String> out, String ours, String theirs) {
        out.add(ours);
        out.add(Outside.show(theirs));
    }

    private static double seconds(Run run) {
        return run.trace().stream().map(event -> event.data().get("latencyMs")).filter(Objects::nonNull)
                .mapToLong(ms -> ((Number) ms).longValue()).sum() / 1000.0;
    }
}
