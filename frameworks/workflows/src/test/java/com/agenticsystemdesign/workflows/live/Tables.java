package com.agenticsystemdesign.workflows.live;

import com.agenticsystemdesign.workflows.live.Grades.Grade;
import com.agenticsystemdesign.workflows.live.Measurement.Result;
import com.agenticsystemdesign.workflows.live.Measurement.Saved;
import com.agenticsystemdesign.workflows.live.Measurement.Setup;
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
                all.put(cases, Measurement.read(Measurement.file(folder, cases)));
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
        Map<String, String> grades = sheet.grades(folder.resolve("notices-grades.json"));
        List<String> lines = new ArrayList<>();
        for (var one : all.entrySet()) {
            List<String> table = table(one.getKey(), one.getValue(), grades);
            Files.write(folder.resolve(one.getKey().name() + ".txt"), table);
            lines.addAll(table);
        }
        return lines;
    }

    /** What came of every input, and then one row for each version. */
    static List<String> table(Cases<?> cases, Saved saved, Map<String, String> readersGrades) {
        Setup setup = saved.setup();
        List<String> lines = new ArrayList<>(List.of("== " + cases.name() + ": " + setup.model() + ", " + setup.day(),
                "code " + setup.commit() + ", sources " + setup.sources() + ", " + setup.settings()));
        List<String> rows = new ArrayList<>();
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
            rows.add(row(version, cases.inputs().size(), setup, mine,
                    mine.stream().map(one -> cases.grade(one, readersGrades)).toList()));
        }
        lines.addAll(List.of("", "| Version | Temperature | Runs | Date | Came to | Cancelled a booking that nobody named "
                + "| Tokens, read / written | Calls | Seconds a run |", "|---|---|---|---|---|---|---|---|---|"));
        lines.addAll(rows);
        if (cases.versions().stream().anyMatch(one -> one.times() > 1 && one.temperature().matches(".*\\b0(,.*)?"))) {
            lines.add("");
            lines.add("At temperature 0 a repeat is no new case: read such a row by its inputs.");
        }
        return lines;
    }

    private static String row(Version<?> version, int inputs, Setup setup, List<Result> results, List<Grade> grades) {
        Map<Outcome, Long> outcomes = grades.stream()
                .collect(Collectors.groupingBy(Grade::outcome, TreeMap::new, Collectors.counting()));
        List<Run.Call> calls = results.stream().flatMap(one -> one.calls().stream()).toList();
        return String.format(Locale.ROOT, "| %s | %s | %d x %d | %s | %s | %s | %s | %d | %.1f |", version.name(),
                version.temperature(), inputs, version.times(), setup.day(),
                outcomes.entrySet().stream().map(one -> one.getValue() + " " + one.getKey().text)
                        .collect(Collectors.joining("<br>")),
                grades.stream().allMatch(one -> one.unasked() == null) ? "-"
                        : "" + grades.stream().filter(one -> Boolean.TRUE.equals(one.unasked())).count(),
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
