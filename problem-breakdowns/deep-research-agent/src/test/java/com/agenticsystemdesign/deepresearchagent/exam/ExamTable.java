package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Key.Case;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Call;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Graded;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Line;
import com.agenticsystemdesign.deepresearchagent.exam.Sheets.Item;
import com.agenticsystemdesign.deepresearchagent.exam.Sheets.Sheet;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The saved results as a table that fits a screen, and what was written down before the exam about each way it can come out. */
final class ExamTable {

    private static final int WIDTH = 110;

    private ExamTable() { }

    /** {@code examTable}: of every results file in a folder; no model is asked. A second word says of whom: {@link Sitting#only}. */
    public static void main(String[] args) throws IOException {
        List<ResultsFile> files = results(Path.of(args[0]));
        if (files.isEmpty()) {
            System.out.println("There are no results in " + args[0]);
        }
        for (ResultsFile file : files) {
            ResultsFile some = args.length < 2 ? file : file.only(file.setup().sitting().only(args[1]));
            print(setOf(file, Path.of("").toAbsolutePath()), some, Path.of(args[0])).forEach(System.out::println);
            System.out.println();
        }
    }

    static List<ResultsFile> results(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        List<ResultsFile> files = new ArrayList<>();
        try (Stream<Path> all = Files.list(folder)) {
            for (Path file : all.filter(one -> one.toString().endsWith(".jsonl")).sorted().toList()) {
                files.add(ResultsFile.read(file));
            }
        }
        return files;
    }

    /**
     * @param module this module's folder
     * @throws IllegalStateException if the webs or their keys aren't those any more that the results were made with
     */
    static ExamSet setOf(ResultsFile file, Path module) throws IOException {
        ExamSet set = ExamSet.of(file.setup().set(), module);
        if (!set.hash().equals(file.setup().webs())) {
            throw new IllegalStateException("the webs or their keys have changed since these results were made");
        }
        return set;
    }

    /** @param readers where the two readers' files are, if they are there */
    static List<String> print(ExamSet whole, ResultsFile file, Path readers) throws IOException {
        ExamSet set = whole.reached(file);
        if (set.questions().isEmpty()) {
            return List.of("%s: %s: no question has an answer from everybody yet.".formatted(whole.name(), file.setup().model()));
        }
        List<Graded> all = Score.grade(set.questions(), file);
        Map<Line, Score> scores = Score.of(all);
        PartB partB = PartB.of(set, file, marks(Sheet.REPORTS, whole, file, readers), marks(Sheet.PROPOSALS, whole, file, readers));
        List<String> lines = new ArrayList<>();
        Setup setup = file.setup();
        lines.add("%s: %d questions, %s, %s, commit %s".formatted(setup.set(), set.questions().size(), setup.model(), setup.day(),
                setup.commit()));
        if (set.questions().size() < whole.questions().size()) {
            lines.addAll(fold("Asked in parts: these are %d of the %d questions, those that everybody in this table has reached."
                    .formatted(set.questions().size(), whole.questions().size())));
        }
        lines.add("");
        lines.addAll(table(scores));
        lines.addAll(fold("Calls, tokens, seconds and price are for one question, on average; the two lines of the one prompt share "
                + "one reply." + thinking(file) + failed(file) + cutOff(file)));
        if (set.name().equals(ExamSet.EXAM)) {
            lines.add("");
            lines.add("What was written down before the exam for this outcome (fewer than three apart is no difference):");
            List<String> sentences = 4 * set.questions().size() < 3 * whole.questions().size()
                    ? List.of("No verdict: fewer than three quarters of the questions were reached.") : sentences(set, all, scores, partB, setup.isClaude(), setup.sitting().bothCounts());
            sentences.forEach(sentence -> lines.addAll(fold("- " + sentence)));
        }
        lines.add("");
        lines.addAll(misread(set, file, scores, marks(Sheet.SOURCES, whole, file, readers)));
        lines.add("");
        lines.add("Right, by kind of question:");
        lines.addAll(byKind(all));
        lines.add("");
        lines.add("Without a list:");
        partB.lines().forEach(line -> lines.addAll(fold(line)));
        lines.add("");
        all.stream().filter(one -> one.grade() != Grade.RIGHT).map(ExamTable::inWords).forEach(line -> lines.addAll(fold(line)));
        return lines;
    }

    /** Of what we have stopped, and of what the model never answered, no sentence says anything but that it happened. */
    static List<String> sentences(ExamSet set, List<Graded> all, Map<Line, Score> scores, PartB partB, boolean claude,
                                  boolean bothCounts) {
        List<Graded> comparable = Score.comparable(all);
        Map<Line, Score> compared = Score.of(comparable);
        int of = compared.get(Line.THIS_MODULE).of();
        List<String> sentences = new ArrayList<>();
        if (of < set.questions().size()) {
            sentences.add("Compared on %d of the %d questions. In the others we stopped somebody, or the model was away: %s.".formatted(of,
                    set.questions().size(), Stream.of(Line.CAREFUL_AGENT, Line.ONE_PROMPT, Line.ADDED_UP_BY_CODE, Line.THIS_MODULE)
                            .filter(line -> scores.get(line).finished() < scores.get(line).of())
                            .filter(line -> line != Line.ADDED_UP_BY_CODE // one reply: said twice only if it isn't the same
                                    || scores.get(line).finished() != scores.get(Line.ONE_PROMPT).finished())
                            .map(line -> Outcomes.name(line) + " " + (scores.get(line).of() - scores.get(line).finished()))
                            .collect(Collectors.joining(", "))));
        }
        if (of > 0) {
            if (!isAsked(scores.get(Line.CAREFUL_AGENT))) {
                sentences.add("The careful agent hasn't been asked: \"simple version\" means the one prompt here, and nothing compares with an agent.");
            }
            sentences.addAll(bothCounts ? BothCounts.of(comparable, claude).sentences() : new Outcomes(compared, claude).sentences());
        }
        if (!claude) { // the videos are made with the small model
            sentences.add(episode1(scores.get(Line.ONE_PROMPT)));
            sentences.add(TakenBack.sentence(all));
        }
        sentences.addAll(partB.sentences());
        return sentences;
    }

    private static String episode1(Score onePrompt) {
        return onePrompt.silent() < 4 ? "Episode 1: on pages that we chose; on %d by others it happened %d times.".formatted(
                onePrompt.finished(), onePrompt.silent()) : "Episode 1 stands as it is: on %d questions by others one prompt was wrong "
                .formatted(onePrompt.finished()) + "without a word %d times.".formatted(onePrompt.silent());
    }

    // ── The table ────────────────────────────────────────────────────

    private static final String ROW = "%-27s%6s%7s%10s%9s%9s%9s%8s%7s%12s%6s";

    private static final String NOT_ASKED = "%-27s   not asked on this model";

    private static boolean isAsked(Score score) {
        return score.of() > 0;
    }

    private static List<String> table(Map<Line, Score> scores) {
        List<String> lines = new ArrayList<>();
        int of = scores.get(Line.THIS_MODULE).of();
        lines.add(ROW.formatted("", "right", "wrong", "says they", "too", "no", "stopped", "no", "calls", "tokens", "sec-"));
        lines.add(ROW.formatted("", "of " + of, "silent", "disagree", "careful", "usable", "by us", "answer", "", "read/writ.",
                "onds"));
        scores.forEach((line, score) -> lines.add(isAsked(score) ? ROW.formatted(line.words, score.right(), score.silent(), score.falselyDisagree(),
                score.count(Grade.TOO_CAREFUL), score.count(Grade.NO_USABLE_REPLY), score.count(Grade.STOPPED_BY_US),
                score.count(Grade.NO_ANSWER), number("%.1f", score.cost().calls()),
                number("%.0f", score.cost().read()) + "/" + number("%.0f", score.cost().written()),
                number("%.0f", score.cost().modelSeconds())) : NOT_ASKED.formatted(line.words)));
        lines.add(scores.entrySet().stream().filter(one -> isAsked(one.getValue())).map(one -> one.getKey().words + " " + number("$%.5f", one.getValue().cost().usd()))
                .collect(Collectors.joining(", ", "Price: ", "")));
        return lines.stream().flatMap(line -> line.startsWith("Price") ? fold(line).stream() : Stream.of(line.stripTrailing())).toList();
    }

    private static String number(String format, double number) {
        return String.format(Locale.ROOT, format, number);
    }

    private static String thinking(ResultsFile file) {
        int thought = file.results().stream().flatMap(one -> one.calls().stream()).mapToInt(Call::thinking).sum();
        return thought == 0 ? "" : " Of all the tokens written, %d were thinking.".formatted(thought);
    }

    private static String failed(ResultsFile file) {
        List<Call> none = file.results().stream().flatMap(one -> Stream.concat(one.earlier().stream(),
                one.calls().stream().filter(call -> call.finish() == null))).toList();
        return none.isEmpty() ? "" : " Not among them: %d calls that failed, or that were made again, %s at most.".formatted(
                none.size(), number("$%.4f", none.stream().mapToDouble(Call::usd).sum()));
    }

    /** Each such page is in the report as one that couldn't be read. */
    private static String cutOff(ResultsFile file) {
        long pages = file.results().stream().filter(one -> one.who() == Result.Who.MODULE).flatMap(one -> one.calls().stream())
                .filter(call -> call.finish() == FinishReason.LENGTH).count();
        return pages == 0 ? "" : " Our token limit cut off %d replies of this module's reader: a page counts as unreadable unless its form was whole."
                .formatted(pages);
    }

    private static List<String> byKind(List<Graded> all) {
        List<String> lines = new ArrayList<>();
        for (Line line : Line.values()) {
            StringBuilder text = new StringBuilder("  %-27s".formatted(line.words));
            if (all.stream().noneMatch(one -> one.line() == line)) {
                text.append("  not asked on this model");
            }
            for (Case kind : Case.values()) {
                List<Graded> its = all.stream().filter(one -> one.line() == line && one.question().key().kind() == kind).toList();
                text.append(its.isEmpty() ? "" : "  %s %d/%d".formatted(kind,
                        its.stream().filter(one -> one.grade() == Grade.RIGHT).count(), its.size()));
            }
            lines.add(text.toString());
        }
        return lines;
    }

    // ── The sources ──────────────────────────────────────────────────

    private static List<String> misread(ExamSet set, ResultsFile file, Map<Line, Score> scores, Marks marks) {
        List<String> lines = new ArrayList<>(fold("By the key, of the sources that code counts: this module %d of %d misread, the "
                .formatted(scores.get(Line.THIS_MODULE).misread(), scores.get(Line.THIS_MODULE).counted())
                + "one prompt's rows %d of %d.".formatted(scores.get(Line.ADDED_UP_BY_CODE).misread(),
                        scores.get(Line.ADDED_UP_BY_CODE).counted())));
        if (marks.read() == 0) {
            lines.add("This module's sources, by two readers: not read yet.");
            return lines;
        }
        List<String> names = Sheets.items(Sheet.SOURCES, set, file).stream().map(Item::name).toList();
        long no = names.stream().filter(name -> "no".equals(marks.answers().get(name))).count();
        long open = names.stream().filter(name -> !marks.answers().containsKey(name)).count();
        lines.addAll(fold("This module's sources, by two readers without the key: %d of %d don't show what stands beside them. They "
                .formatted(no, names.size()) + "differed on %d of the sheet's %d%s.".formatted(marks.differ(), marks.read(),
                open == 0 ? "" : ", and nobody has decided on " + open + " of this model's")));
        return lines;
    }

    /** One sheet is over the results of all models, and so are the readers' files. */
    private static Marks marks(Sheet sheet, ExamSet set, ResultsFile file, Path folder) throws IOException {
        Set<String> names = new HashSet<>();
        for (ResultsFile one : Stream.concat(Stream.of(file), results(folder).stream()).toList()) {
            if (one.setup().set().equals(file.setup().set()) && one.setup().webs().equals(file.setup().webs())) {
                Sheets.items(sheet, set, one).forEach(item -> names.add(item.name()));
            }
        }
        return Marks.read(folder, sheet, names);
    }

    // ── What was not right ───────────────────────────────────────────

    private static String inWords(Graded one) {
        Key key = one.question().key();
        return "%s %s: %s: %s, sources %d; right: %s, %d%s".formatted(one.question().id(), one.line(), one.grade(), one.says(),
                one.sources(), key.answer(), key.found(), one.result().stop() == null ? ""
                        : " (" + one.result().stop().by() + ": " + one.result().stop().what() + ")");
    }

    /** A line goes on with an indent of three. */
    static List<String> fold(String text) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder(text.startsWith("   ") ? "  " : "");
        for (String word : text.strip().split(" ")) {
            if (!line.isEmpty() && line.length() + 1 + word.length() > WIDTH) {
                lines.add(line.toString());
                line = new StringBuilder("   ").append(word);
            } else {
                line.append(line.isEmpty() ? "" : " ").append(word);
            }
        }
        lines.add(line.toString());
        return lines;
    }
}
