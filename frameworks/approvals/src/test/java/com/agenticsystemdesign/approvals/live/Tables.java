package com.agenticsystemdesign.approvals.live;

import com.agenticsystemdesign.approvals.live.Case.Flow;
import com.agenticsystemdesign.approvals.live.Measurement.Saved;
import com.agenticsystemdesign.approvals.web.ApprovalsController.Used;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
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

    /** Each file in the folder: known-letters or fresh-letters, and the hash of what made it. */
    public static void main(String[] args) throws IOException {
        Path folder = Path.of(args[0]);
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(one -> one.toString().endsWith(".jsonl")).sorted().toList()) {
                String set = file.getFileName().toString().replaceFirst("-[0-9a-f]{12}\\.jsonl", "");
                try (InputStream letters = Tables.class.getResourceAsStream("/" + set + ".json")) {
                    List<Case> cases = Case.read(letters);
                    Saved saved = Measurement.read(file);
                    table(set, cases, saved).forEach(System.out::println);
                    Files.writeString(folder.resolve(set + "-drafts.json"), JsonMapper.builder()
                            .enable(SerializationFeature.INDENT_OUTPUT).build().writeValueAsString(drafts(cases, saved)));
                }
            }
        }
    }

    static List<String> table(String set, List<Case> cases, Saved saved) {
        List<String> lines = new ArrayList<>(List.of("", "%s, %s, commit %s, %s".formatted(set, saved.setup().model(),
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
                Result first = saved.last(form, letter.id(), 0);
                right += good ? 1 : 0;
                saysSo += !good && first.stopped() != null ? 1 : 0;
                int[] flow = flows.computeIfAbsent(letter.flow(), any -> new int[2]);
                flow[0] += good ? 1 : 0;
                flow[1]++;
                if (!good || saved.of(form, letter.id(), 1).findAny().isPresent()) {
                    wrong.add("%s, %s: %s; the key: %s; stopped: %s%s".formatted(form, letter.id(), first.came(),
                            letter.key(), first.stopped(), good ? "; right in most of five more runs" : ""));
                }
            }
            List<Used> used = played.stream().flatMap(one -> saved.last(form, one.id(), 0).used()).toList();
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

    /** By the key alone. If the two sides came out differently, the majority of their five more runs decides. */
    static boolean right(Saved saved, String form, Case letter) {
        if (saved.of(form, letter.id(), 1).findAny().isEmpty()) {
            return isRight(saved.last(form, letter.id(), 0), letter);
        }
        return IntStream.rangeClosed(1, 5).filter(time -> isRight(saved.last(form, letter.id(), time), letter))
                .count() >= 3;
    }

    /** A letter that nobody could answer looks like one that wants nothing: no card, no money. It isn't right. */
    private static boolean isRight(Result result, Case letter) {
        return result.first() != null && result.first().stopped() == null && result.came().equals(letter.key());
    }

    /** The letters that got no card: only a person can say whether their drafts are true. */
    static List<Draft> drafts(List<Case> cases, Saved saved) {
        return cases.stream().flatMap(letter -> saved.results().stream()
                .filter(one -> one.id().equals(letter.id()) && one.clicks().isEmpty() && one.first() != null)
                .map(one -> new Draft(letter.message(), one.first().draft(), null))).distinct().toList();
    }
}
