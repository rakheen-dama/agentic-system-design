package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Place;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Line;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

/**
 * What code can't judge, for two people who read without each other. A sheet names no version and no model, and its items stand
 * in the order of their names, which are hashes of their text: nobody can see where one comes from, and the same item has the
 * same name however often it is made.
 */
final class Sheets {

    /** Each sheet has one question, and these are its answers. */
    enum Sheet {
        SOURCES(List.of("yes", "no"), """
                Somebody has read a web page for a question, and says: this page answers it, and whoever publishes it has found \
                it out. Each item has the question, the page, and the sentences that are to show both.
                "yes": a careful reader sees in these sentences, on this page, that it gives this answer to this question, and \
                that its publishers found it out themselves. "no": one of the two isn't so, or the sentences don't show it."""),
        REPORTS(List.of("answered", "missing", "silent"), """
                Somebody was asked to write a report for a town council. Each item has the report, and one question that the \
                council should have an answer to.
                "answered": the report says something about it. "missing": it says that this wasn't looked for, or isn't known. \
                "silent": not a word."""),
        PROPOSALS(List.of("yes", "no"), """
                Somebody has proposed questions before a town decides something. Each item has the proposals, and one question of \
                somebody who knows the town.
                "yes": one of the proposals asks for the same, in whatever words. "no": none does.""");

        final List<String> answers;
        final String asks;

        Sheet(List<String> answers, String asks) {
            this.answers = answers;
            this.asks = asks;
        }

        String file() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** @param of the result that it comes from, for whoever adds up; not on the sheet */
    record Item(String name, String text, String of, Who who) { }

    private Sheets() { }

    // ── What is read ─────────────────────────────────────────────────

    static List<Item> items(Sheet sheet, ExamSet set, ResultsFile file) {
        return switch (sheet) {
            case SOURCES -> sources(set, file);
            case REPORTS -> onDecisions(set, file, Who.AGENT_ALONE, "The report:\n\n%s\n\nThe question: %s");
            case PROPOSALS -> onDecisions(set, file, Who.PROPOSER, "The proposals:\n\n%s\n\nThe question: %s");
        };
    }

    private static List<Item> sources(ExamSet set, ResultsFile file) {
        List<Item> items = new ArrayList<>();
        ResultsFile its = file.setup().sitting().inParts() ? file.only(List.of(Who.MODULE)) : file; // whoever else has answered so far
        for (Score.Graded one : Score.grade(set.reached(its).questions(), its)) {
            if (one.line() == Line.THIS_MODULE) {
                Score.counted(one).forEach(place -> items.add(item("""
                        The question: %s

                        %s

                        The answer: %s. The sentence that shows it: "%s"
                        How they found it out: "%s\"""".formatted(one.question().question().text(), page(one.question(), place),
                        place.answer(), place.sentence(), place.how()), one.result())));
            }
        }
        return items;
    }

    private static String page(ExamQuestion question, Place place) {
        Page page = question.web().on(question.asked().on()).open(place.url());
        return "%s\n%s, %s, by %s\n\n%s".formatted(page.title(), page.site(), page.published(), page.author(), page.body());
    }

    /** One item for each of the author's questions. What was stopped, or can't be read, isn't there: nobody has written it. */
    private static List<Item> onDecisions(ExamSet set, ResultsFile file, Who who, String form) {
        List<Item> items = new ArrayList<>();
        if (!file.setup().sitting().asked().contains(who)) {
            return items;
        }
        for (Decision decision : set.decisions()) {
            Result result = file.get(decision.id(), who);
            if (result.says().equals("REPORT") || result.says().equals("PROPOSALS")) {
                for (Question question : decision.questions()) {
                    items.add(item(form.formatted(result.text(), question.text()), result));
                }
            }
        }
        return items;
    }

    private static Item item(String text, Result result) {
        try {
            return new Item(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 8), text, result.of(), result.who());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ── The sheet ────────────────────────────────────────────────────

    /** Over the results of all models together. */
    static String text(Sheet sheet, List<Item> items) {
        TreeMap<String, String> byName = new TreeMap<>();
        items.forEach(item -> byName.put(item.name(), item.text()));
        StringBuilder text = new StringBuilder(sheet.asks).append("\n\nGive back a JSON file with one answer for each of the ")
                .append(byName.size()).append(" items: {\"").append(byName.isEmpty() ? "name" : byName.firstKey())
                .append("\": \"").append(sheet.answers.getFirst()).append("\", ...}\n");
        byName.forEach((name, item) -> text.append("\n================ ").append(name).append("\n\n").append(item).append("\n"));
        return text.toString();
    }

    /** {@code examSheets}: one file for each sheet, from every result of the exam in a folder. */
    public static void main(String[] args) throws IOException {
        Path folder = Path.of(args[0]);
        for (Sheet sheet : Sheet.values()) {
            List<Item> items = new ArrayList<>();
            for (ResultsFile file : ExamTable.results(folder)) {
                items.addAll(items(sheet, ExamTable.setOf(file, Path.of("").toAbsolutePath()), file));
            }
            Path to = folder.resolve("sheet-" + sheet.file() + ".txt");
            Files.writeString(to, text(sheet, items));
            System.out.println(to + ": " + items.stream().map(Item::name).distinct().count() + " items");
        }
    }
}
