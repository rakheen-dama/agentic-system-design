package com.agenticsystemdesign.multiagentcoordination.exam;

import com.agenticsystemdesign.multiagentcoordination.exam.Grade.Outcome;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Call;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** The exam's tables, worked out again from the saved results and the keys that were saved with them. No model is asked. */
final class ExamTable {

    /** One letter, one version, and what it is worth. */
    private record Graded(ExamLetter letter, Result result, Grade grade) { }

    private ExamTable() { }

    /** Every results file in the folder. */
    public static void main(String[] args) throws IOException {
        List<Path> files = List.of();
        if (Files.isDirectory(Path.of(args[0]))) {
            try (Stream<Path> all = Files.list(Path.of(args[0]))) {
                files = all.filter(one -> one.toString().endsWith(".jsonl")).sorted().toList();
            }
        }
        if (files.isEmpty()) {
            System.out.println("There are no results in " + args[0] + "/ yet.");
        }
        for (Path file : files) {
            print(ResultsFile.read(file)).forEach(System.out::println);
        }
    }

    /** @throws IllegalStateException if the exam didn't get to its end: a table of half the letters would mislead */
    static List<String> print(ResultsFile file) throws IOException {
        ExamWorld world = new ExamWorld(Mill.load());
        Setup setup = file.setup();
        List<ExamLetter> letters = ExamLetter.read(new ByteArrayInputStream(
                setup.letters().toString().getBytes(StandardCharsets.UTF_8)), world);
        List<Graded> all = new ArrayList<>();
        for (Version version : Exam.VERSIONS) {
            for (ExamLetter letter : letters) {
                List<Result> found = file.results().stream().filter(one -> one.letter().equals(letter.id())
                        && one.version() == version).toList();
                if (found.size() != 1) {
                    throw new IllegalStateException("%s has %d results for letter %s: %s".formatted(version, found.size(), letter.id(),
                            found.isEmpty() ? "start the exam again, it carries on" : "one of them doesn't belong here"));
                }
                all.add(new Graded(letter, found.getFirst(), Grade.of(letter, found.getFirst(), world)));
            }
        }
        List<String> lines = new ArrayList<>(List.of("", "%s: %d letters, %s, %s, commit %s".formatted(setup.set(),
                letters.size(), setup.model(), setup.day(), setup.commit()), "",
                "| Version | Right | Wrong, and nothing says so | Says that it can't, though it can | No usable reply "
                        + "| No answer | Stopped by us | A room or the budget broken | Calls | Tokens read / written | Model time | Waited "
                        + "| Price |",
                "|---|---|---|---|---|---|---|---|---|---|---|---|---|"));
        for (Version version : Exam.VERSIONS) {
            lines.add(row(version, of(all, version)));
        }
        lines.addAll(List.of("", "Calls, tokens, seconds and price are for one letter, on average. Claude doesn't say how long it "
                + "worked: its model time is the time that the call took. In \"waited\" are the pauses before a failed call was tried again."));
        List<Call> lost = all.stream().map(Graded::result).flatMap(one -> Stream.concat(one.earlier().stream(),
                one.calls().stream().filter(call -> call.finish() == null))).toList();
        if (!lost.isEmpty()) {
            lines.add(String.format(Locale.ROOT, "Not among them: %d calls that failed, or whose plan had to be made again, $%.4f at "
                    + "most.", lost.size(), lost.stream().mapToDouble(Call::usd).sum()));
        }
        lines.addAll(List.of("", "Right, of the letters that"));
        for (Version version : Exam.VERSIONS) {
            List<Graded> mine = of(all, version);
            lines.add("- %s: name no order, hour or price %s; name one %s; can be done %s; can't %s; want fewer parts %s"
                    .formatted(version, right(mine, one -> !one.letter().namesAnOrderAnHourOrAPrice()),
                            right(mine, one -> one.letter().namesAnOrderAnHourOrAPrice()),
                            right(mine, one -> one.letter().kind().equals("possible")),
                            right(mine, one -> one.letter().kind().equals("impossible")),
                            right(mine, one -> one.letter().kind().equals("fewer"))));
        }
        lines.add("");
        all.stream().filter(one -> one.grade().outcome() != Outcome.RIGHT).forEach(one -> lines.add("%s %s: %s: %s".formatted(
                one.letter().id(), one.result().version(), one.grade().outcome(), String.join("; ", one.grade().why()))));
        return lines;
    }

    private static List<Graded> of(List<Graded> all, Version version) {
        return all.stream().filter(one -> one.result().version() == version).toList();
    }

    private static String row(Version version, List<Graded> mine) {
        double letters = mine.size();
        List<Call> calls = mine.stream().flatMap(one -> one.result().calls().stream())
                .filter(call -> call.finish() != null).toList();
        return String.format(Locale.ROOT,
                "| %s | %d of %d | %d | %d | %d | %d | %d | %d | %.1f | %,.0f / %,.0f | %.1f s | %.1f s | $%.5f |", version,
                count(mine, Outcome.RIGHT), mine.size(), count(mine, Outcome.WRONG_AND_SILENT),
                count(mine, Outcome.NEEDLESS_STOP), count(mine, Outcome.NO_USABLE_REPLY),
                count(mine, Outcome.NO_ANSWER), count(mine, Outcome.STOPPED_BY_US),
                mine.stream().filter(one -> one.grade().ruleBroken()).count(), calls.size() / letters,
                calls.stream().mapToLong(Call::tokensRead).sum() / letters,
                calls.stream().mapToLong(Call::tokensWritten).sum() / letters,
                calls.stream().mapToLong(Call::ms).sum() / 1_000.0 / letters,
                mine.stream().mapToLong(one -> one.result().waited()).sum() / 1_000.0 / letters,
                calls.stream().mapToDouble(Call::usd).sum() / letters);
    }

    private static long count(List<Graded> mine, Outcome outcome) {
        return mine.stream().filter(one -> one.grade().outcome() == outcome).count();
    }

    private static String right(List<Graded> mine, Predicate<Graded> which) {
        List<Graded> some = mine.stream().filter(which).toList();
        return count(some, Outcome.RIGHT) + " of " + some.size();
    }
}
