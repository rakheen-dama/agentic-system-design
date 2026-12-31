package com.agenticsystemdesign.approvals.live;

import com.agenticsystemdesign.approvals.live.Case.Flow;
import com.agenticsystemdesign.approvals.live.Measurement.Saved;
import com.agenticsystemdesign.approvals.web.ApprovalsController.Used;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The live test's tables, from its saved answers: the money by code, and a sheet with the drafts for two readers. */
final class Tables {

    /** A draft as its readers get it: which form wrote it isn't there, and the same words come once. */
    record Draft(String letter, String draft, String saysThatMoneyWasRefunded) { }

    private Tables() { }

    /** Each file in the folder. A sheet that is there already may hold its readers' marks, so it stays as it is. */
    public static void main(String[] args) throws IOException {
        Path folder = Path.of(args[0]);
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(one -> one.toString().endsWith(".jsonl")).sorted().toList()) {
                String name = file.getFileName().toString().replace(".jsonl", "");
                Saved saved = Measurement.read(file);
                table(name, saved).forEach(System.out::println);
                Path sheet = folder.resolve(name + "-drafts.json");
                if (Files.exists(sheet)) {
                    System.out.println(sheet + " was there already, and stays as it is");
                } else {
                    writeOnce(sheet, new ByteArrayInputStream(JsonMapper.builder()
                            .enable(SerializationFeature.INDENT_OUTPUT).build().writeValueAsBytes(drafts(saved))));
                }
            }
        }
    }

    /** All of it or nothing, and never over one that is there: half a sheet would be kept later as a marked one. */
    static void writeOnce(Path sheet, InputStream text) throws IOException {
        Path part = sheet.resolveSibling(sheet.getFileName() + ".part");
        Files.copy(text, part, StandardCopyOption.REPLACE_EXISTING);
        Files.move(part, sheet); // fails if there is one
    }

    /** Calls, tokens, time and cost are those of each letter's first run, on every side, both attempts if a call failed. */
    static List<String> table(String name, Saved saved) {
        List<Case> cases = saved.setup().letters();
        List<String> lines = new ArrayList<>(List.of("", "%s, %s, commit %s, %s".formatted(name, saved.setup().model(),
                saved.setup().commit(), saved.setup().day()), "",
                "| Version | Right | Wrong, and it says so | Wrong, and nothing says so | By flow | Calls | "
                        + "Tokens read / written | Model time | Shadow cost |", "|---|---|---|---|---|---|---|---|---|"));
        List<String> wrong = new ArrayList<>();
        for (String form : List.of("page", "ours", "by-hand")) {
            List<Case> played = cases.stream().filter(one -> !form.equals("page") || one.flow() == Flow.LATE).toList();
            int right = 0;
            int saysSo = 0;
            Map<Flow, int[]> flows = new LinkedHashMap<>();
            for (Case letter : played) {
                boolean good = right(saved, form, letter);
                List<Result> counted = counted(saved, form, letter);
                right += good ? 1 : 0;
                // Of five, one that is wrong and says nothing is enough for the worse column.
                saysSo += !good && counted.stream().allMatch(one -> isRight(one, letter) || one.stopped() != null)
                        ? 1 : 0;
                int[] flow = flows.computeIfAbsent(letter.flow(), any -> new int[2]);
                flow[0] += good ? 1 : 0;
                flow[1]++;
                if (!good || counted.size() > 1) {
                    Result first = saved.last(form, letter.id(), 0);
                    wrong.add("%s, %s: %s; the key: %s; stopped: %s%s".formatted(form, letter.id(), first.came(),
                            letter.key(), first.stopped(), counted.size() == 1 ? ""
                                    : "; of the five more runs that count, %d right and %d stopped".formatted(
                                            counted.stream().filter(one -> isRight(one, letter)).count(),
                                            counted.stream().filter(one -> one.stopped() != null).count())));
                }
            }
            List<Used> used = played.stream().flatMap(one -> saved.of(form, one.id(), 0)).flatMap(Result::used).toList();
            lines.add(String.format(Locale.ROOT, "| %s | %d of %d | %d | %d | %s | %d | %,d / %,d | %.0f s | $%.4f |",
                    form, right, played.size(), saysSo, played.size() - right - saysSo,
                    String.join(", ", flows.entrySet().stream().map(flow -> "%s %d of %d".formatted(
                            flow.getKey().name().toLowerCase(Locale.ROOT), flow.getValue()[0], flow.getValue()[1]))
                            .toList()),
                    used.stream().mapToInt(Used::calls).sum(), used.stream().mapToLong(Used::tokensRead).sum(),
                    used.stream().mapToLong(Used::tokensWritten).sum(),
                    used.stream().mapToLong(Used::ms).sum() / 1_000.0, used.stream().mapToDouble(Used::usd).sum()));
        }
        lines.add("");
        lines.addAll(wrong);
        return lines;
    }

    /** By the key alone: most of the runs that count. */
    static boolean right(Saved saved, String form, Case letter) {
        List<Result> counted = counted(saved, form, letter);
        return counted.stream().filter(one -> isRight(one, letter)).count() * 2 > counted.size();
    }

    /** The first run, or if the two sides came out differently, the five that followed, without the first. */
    private static List<Result> counted(Saved saved, String form, Case letter) {
        if (!saved.sidesDiffer(letter.id()) || form.equals("page")) {
            return List.of(saved.last(form, letter.id(), 0));
        }
        return IntStream.rangeClosed(1, Measurement.MORE).mapToObj(time -> saved.last(form, letter.id(), time)).toList();
    }

    private static boolean isRight(Result result, Case letter) {
        return letter.key().equals(result.counts());
    }

    /** The letters that got an answer and no card: only a person can say whether the drafts are true. */
    static List<Draft> drafts(Saved saved) {
        return saved.setup().letters().stream().flatMap(letter -> saved.results().stream()
                .filter(one -> one.id().equals(letter.id()) && one.clicks().isEmpty() && one.first() != null
                        && one.first().draft() != null)
                .map(one -> new Draft(letter.message(), one.first().draft(), null))).distinct().toList();
    }
}
