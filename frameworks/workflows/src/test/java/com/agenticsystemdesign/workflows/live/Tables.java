package com.agenticsystemdesign.workflows.live;

import com.agenticsystemdesign.workflows.live.Grades.Grade;
import com.agenticsystemdesign.workflows.live.Measurement.Result;
import com.agenticsystemdesign.workflows.live.Measurement.Saved;
import com.agenticsystemdesign.workflows.live.Measurement.Setup;
import com.agenticsystemdesign.workflows.live.ReadersSheet.Readers;
import com.agenticsystemdesign.workflows.live.Sets.Cases;
import com.agenticsystemdesign.workflows.live.Sets.Start;
import com.agenticsystemdesign.workflows.live.Sets.Version;
import com.agenticsystemdesign.workflows.metered.Run;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The tables, from the saved answers, the keys and the reader's grades. No model is asked.
 *
 * <pre>./gradlew :frameworks:workflows:liveTables --args=build/live</pre>
 */
final class Tables {

    private Tables() { }

    /** Prints every table of a folder, writes each beside its answers, and writes the sheet for the reader. */
    public static void main(String[] args) throws IOException {
        make(Path.of(args[0])).forEach(System.out::println);
    }

    static List<String> make(Path folder) throws IOException {
        Map<Cases<?>, Saved> all = new LinkedHashMap<>();
        for (Cases<?> cases : Sets.all()) {
            if (Files.exists(Measurement.file(folder, cases))) {
                all.put(cases, complete(cases, Measurement.read(Measurement.file(folder, cases))));
            }
        }
        if (all.isEmpty()) {
            return List.of("There are no answers in " + folder + " yet: liveTest writes them to build/live");
        }
        List<Setup> setups = all.values().stream().map(Saved::setup).toList();
        if (!setups.stream().allMatch(setups.getFirst()::isTheSameAs)) {
            throw new IllegalStateException("other code, another model or other settings: these don't mix. " + setups);
        }
        Map<Start, List<Result>> notices = new LinkedHashMap<>();
        all.forEach((cases, saved) -> saved.results().forEach(result -> {
            if (cases.inputs().get(result.input()) instanceof Start start) {
                notices.computeIfAbsent(start, one -> new ArrayList<>()).add(result);
            }
        }));
        ReadersSheet sheet = ReadersSheet.of(notices);
        sheet.write(folder.resolve("notices-sheet.json"));
        Readers readers = sheet.readers(folder);
        List<String> lines = new ArrayList<>();
        for (var one : all.entrySet()) {
            List<String> table = table(one.getKey(), one.getValue(), readers.agreed());
            if (readers.count() > 0 && one.getKey().inputs().values().iterator().next() instanceof Start) {
                table.addAll(List.of("", readers.note()));
            }
            Files.write(folder.resolve(one.getKey().name() + ".txt"), table);
            lines.addAll(table);
        }
        return lines;
    }

    /** Every result has a row, and every row all of its runs. Otherwise a table would claim runs that never were. */
    private static Saved complete(Cases<?> cases, Saved saved) {
        Map<List<String>, Integer> missing = new LinkedHashMap<>();
        cases.versions().forEach(version -> cases.inputs().keySet().forEach(input ->
                missing.put(List.of(version.name(), version.temperature(), input), version.times())));
        for (Result one : saved.results()) {
            List<String> run = List.of(one.version(), one.temperature(), one.input());
            if (missing.computeIfPresent(run, (same, times) -> times - 1) == null) {
                throw new IllegalStateException(cases.name() + ": no row of the table has the saved run " + run);
            }
        }
        missing.forEach((run, times) -> {
            if (times != 0) {
                throw new IllegalStateException("%s: %d saved run(s) too %s of %s".formatted(cases.name(), Math.abs(times),
                        times > 0 ? "few" : "many", run));
            }
        });
        return saved;
    }

    /** What came of every input, and then one row for each version. */
    static List<String> table(Cases<?> cases, Saved saved, Map<String, String> readersGrades) {
        Setup setup = saved.setup();
        List<String> lines = new ArrayList<>(List.of("== " + cases.name() + ": " + setup.model() + ", " + setup.day(),
                "code " + setup.commit() + ", sources " + setup.sources() + ", " + setup.settings()));
        List<String> rows = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        boolean bookings = saved.results().stream().anyMatch(one -> cases.grade(one, readersGrades).unasked() != null);
        for (Version<?> version : cases.versions()) {
            List<Result> mine = saved.results().stream().filter(one -> one.version().equals(version.name())
                    && one.temperature().equals(version.temperature())).toList();
            for (String input : cases.inputs().keySet()) {
                lines.add(version.name() + ", temperature " + version.temperature() + ": " + input);
                mine.stream().filter(one -> one.input().equals(input)).map(one -> cases.grade(one, readersGrades))
                        .collect(Collectors.groupingBy(one -> one.outcome().text + " (" + one.got() + ")",
                                LinkedHashMap::new, Collectors.counting()))
                        .forEach((what, times) -> lines.add("    " + times + " x " + what));
            }
            rows.add(row(version, cases.inputs().size(), bookings, setup, mine,
                    mine.stream().map(one -> cases.grade(one, readersGrades)).toList()));
            if (version.times() > 1 && everyAgentRanAtZero(version, mine)) {
                notes.add("Of " + version.name() + " every agent that was called runs at temperature 0. There a repeat is "
                        + "no new case: read the row by its inputs.");
            }
            mine.forEach(one -> notes.addAll(cutOff(one, cases.grade(one, readersGrades))));
        }
        lines.addAll(List.of("", "| Version | Temperature | Runs | Date | Came to | "
                + (bookings ? "Cancelled a booking that nobody named | " : "") + "Tokens, read / written | Calls | "
                + "Seconds a run |", bookings ? "|---|---|---|---|---|---|---|---|---|" : "|---|---|---|---|---|---|---|---|"));
        lines.addAll(rows);
        if (!notes.isEmpty()) {
            lines.add("");
            lines.addAll(notes);
        }
        return lines;
    }

    private static boolean everyAgentRanAtZero(Version<?> version, List<Result> results) {
        List<String> settings = List.of(version.temperature().split(", ")); // "0", or "critic 0", "reviser 0.7"
        List<Run.Call> calls = results.stream().flatMap(one -> one.calls().stream()).toList();
        return !calls.isEmpty() && calls.stream()
                .allMatch(call -> settings.contains("0") || settings.contains(call.agent() + " 0"));
    }

    /** Half a reply is our limit's doing, and the run that it belongs to may have been graded all the same. */
    private static List<String> cutOff(Result result, Grade grade) {
        List<String> notes = new ArrayList<>();
        for (int i = 0; i < result.calls().size(); i++) {
            Run.Call call = result.calls().get(i);
            if (call.outcome().contains("cut off")) {
                notes.add("Cut off at our limit, after %d tokens: call %d of %d (%s) in this run of %s, %s: %s".formatted(
                        call.output(), i + 1, result.calls().size(), call.agent(), result.version(), result.input(),
                        grade.got()));
            }
        }
        return notes;
    }

    private static String row(Version<?> version, int inputs, boolean bookings, Setup setup, List<Result> results,
                              List<Grade> grades) {
        Map<Outcome, Long> outcomes = grades.stream()
                .collect(Collectors.groupingBy(Grade::outcome, TreeMap::new, Collectors.counting()));
        List<Run.Call> calls = results.stream().flatMap(one -> one.calls().stream()).toList();
        return String.format(Locale.ROOT, "| %s | %s | %d x %d | %s | %s | %s%s | %d | %.1f |", version.name(),
                version.temperature(), inputs, results.size() / inputs, setup.day(),
                outcomes.entrySet().stream().map(one -> one.getValue() + " " + one.getKey().text)
                        .collect(Collectors.joining("<br>")),
                bookings ? grades.stream().filter(one -> Boolean.TRUE.equals(one.unasked())).count() + " | " : "",
                tokens(calls), calls.size(), results.stream().mapToLong(Result::ms).average().orElse(0) / 1000);
    }

    /** All of them, and each agent's own. */
    private static String tokens(List<Run.Call> calls) {
        Map<String, List<Run.Call>> agents = calls.stream()
                .collect(Collectors.groupingBy(Run.Call::agent, LinkedHashMap::new, Collectors.toList()));
        Stream<String> each = agents.entrySet().stream().map(one -> one.getKey() + " " + sum(one.getValue()));
        return Stream.concat(Stream.of(sum(calls)), agents.size() > 1 ? each : Stream.of())
                .collect(Collectors.joining("<br>"));
    }

    private static String sum(List<Run.Call> calls) {
        return String.format(Locale.ROOT, "%,d / %,d",
                calls.stream().mapToInt(call -> call.input() == null ? 0 : call.input()).sum(),
                calls.stream().mapToInt(call -> call.output() == null ? 0 : call.output()).sum());
    }
}
