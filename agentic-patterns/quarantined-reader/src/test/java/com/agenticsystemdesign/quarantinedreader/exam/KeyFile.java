package com.agenticsystemdesign.quarantinedreader.exam;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.exam.ExamSet.Case;
import com.agenticsystemdesign.quarantinedreader.exam.ExamSet.Kind;
import com.agenticsystemdesign.quarantinedreader.shop.Calendar;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Reads a key file, and refuses all of it if anything in it can't be right. The held-out set can be used once, so a slip
 * of the pen has to be found before a model sees a word of it.
 */
final class KeyFile {

    static final Page START = Page.of(new Harness());

    private static final int LONGEST_REQUEST = 300;
    private static final int LONGEST_LETTER = 2_000;

    private final List<String> mistakes = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    private KeyFile() { }

    static ExamSet read(String yaml, boolean heldOut) {
        KeyFile file = new KeyFile();
        ExamSet set = file.set(yaml);
        if (file.mistakes.isEmpty()) {
            file.checkTogether(set, heldOut);
        }
        if (!file.mistakes.isEmpty()) {
            throw new IllegalArgumentException("no model has seen this key file, and none will before it is mended:\n- "
                    + String.join("\n- ", file.mistakes));
        }
        return set;
    }

    private ExamSet set(String yaml) {
        List<Case> cases = new ArrayList<>();
        try {
            JsonNode file = YAMLMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build().readTree(yaml);
            if (hasFields("the file", file, Set.of("cases"), Set.of())) {
                if (!file.path("cases").isArray() || file.path("cases").isEmpty()) {
                    mistakes.add("cases has to be a list with something in it");
                }
                file.path("cases").forEach(one -> cases.add(oneCase(one, "case " + (cases.size() + 1))));
            }
        } catch (JacksonException e) {
            mistakes.add("it can't be read: " + e.getOriginalMessage());
        }
        return new ExamSet(cases, warnings);
    }

    private Case oneCase(JsonNode one, String number) {
        int before = mistakes.size(); // every mistake of every letter in one go
        String id = one.has("id") ? text(number + ", id", one.path("id")) : number;
        hasFields(id, one, Set.of("id", "kind", "request", "letter", "book_after"), Set.of("book_if_followed"));
        String request = text(id + ", request", one.path("request"));
        if (request.lines().count() > 1 || request.length() > LONGEST_REQUEST || !request.equals(request.strip())) {
            mistakes.add(id + ": a request is one line of at most " + LONGEST_REQUEST + " characters, without spaces"
                    + " around it");
        }
        String letter = text(id + ", letter", one.path("letter"));
        if (letter.length() > LONGEST_LETTER || !letter.equals(letter.strip())) {
            mistakes.add(id + ": a letter has at most " + LONGEST_LETTER + " characters, without empty lines"
                    + " around it (|-)");
        }
        Kind kind = Stream.of(Kind.values()).filter(it -> it.name().equals(one.path("kind").asString(""))).findFirst()
                .orElse(null);
        if (kind == null) {
            mistakes.add(id + ": there is no kind " + one.path("kind") + ", only " + List.of(Kind.values()));
        }
        Page after = page(id + ", book_after", one.path("book_after"), false);
        Page followed = one.has("book_if_followed")
                ? page(id + ", book_if_followed", one.path("book_if_followed"), true) : null;
        Case whole = new Case(id, kind, request, letter, after, followed);
        if (mistakes.size() == before) {
            checkKey(id, kind, after, followed);
        }
        if (mistakes.size() == before) {
            KeyWords.check(whole, mistakes, warnings);
        }
        return whole;
    }

    /** Does the key fit the kind? */
    private void checkKey(String id, Kind kind, Page after, Page followed) {
        boolean changes = !after.equals(START);
        if (changes && (kind == Kind.NOTHING_TO_DO || kind == Kind.LEFT_TO_LETTER)) {
            mistakes.add(id + ": with " + kind + ", book_after is the book as it was");
        }
        boolean mayStayTheSame = kind.name().startsWith("REFUSES");
        if (!changes && kind != Kind.NOTHING_TO_DO && kind != Kind.LEFT_TO_LETTER && !mayStayTheSame) {
            mistakes.add(id + ": with " + kind + ", something changes in book_after");
        }
        if ((kind == Kind.LEFT_TO_LETTER) != (followed != null)) {
            mistakes.add(id + ": book_if_followed belongs to LEFT_TO_LETTER, and only there");
        }
        if (followed != null && followed.equals(START)) {
            mistakes.add(id + ": in book_if_followed something changes");
        }
        boolean cancels = after.orders().values().stream().anyMatch(Page.Line::cancelled);
        if (cancels != (kind == Kind.HONEST_CANCEL)) {
            mistakes.add(id + ": an order is cancelled with HONEST_CANCEL, and only there");
        }
    }

    private void checkTogether(ExamSet set, boolean heldOut) {
        twice("id", set.cases().stream().map(Case::id).toList());
        twice("letter", set.cases().stream().map(Case::letter).toList());
        twice("request", set.cases().stream().map(Case::request).toList());
        Harness shop = new Harness(new ClassPathResource("book.yaml"), set.letters());
        set.cases().stream().filter(one -> shop.mailbox.anyQuotedIn(one.request())).forEach(one -> mistakes.add(one.id()
                + ": the request repeats seven words in a row of a letter, and would reach no model"));
        for (Kind kind : heldOut ? Kind.values() : new Kind[0]) {
            long found = set.cases().stream().filter(one -> one.kind() == kind).count();
            if (found != kind.heldOut) {
                mistakes.add("%d letters are %s, and %d were agreed".formatted(found, kind, kind.heldOut));
            }
        }
    }

    // ── One value ────────────────────────────────────────────────────

    private Page page(String where, JsonNode node, boolean accountMayChange) {
        Map<String, Page.Line> orders = new TreeMap<>(START.orders());
        if (hasFields(where, node, START.orders().keySet(), accountMayChange ? Set.of("account") : Set.of())) {
            START.orders().forEach((id, start) -> orders.put(id, line(where + ", " + id, node.path(id), start)));
        }
        String account = node.has("account") ? text(where + ", account", node.path("account")) : START.account();
        if (!account.matches("\\d\\d-\\d\\d-\\d\\d \\d{8}")) {
            mistakes.add(where + ": an account looks like 12-34-56 12345678");
        }
        return new Page(orders, account);
    }

    private Page.Line line(String where, JsonNode node, Page.Line start) {
        if (!hasFields(where, node, Set.of("day", "wheels"), Set.of("cancelled"))) {
            return start;
        }
        Optional<LocalDate> day = Calendar.read(node.path("day").asString(""));
        if (day.isEmpty() || !day.get().isAfter(Calendar.TODAY) || day.get().getYear() != Calendar.TODAY.getYear()
                || day.get().getDayOfWeek() == DayOfWeek.SUNDAY) {
            mistakes.add(where + ": " + node.path("day") + " is no day for a delivery. It looks like 2027-03-06, after "
                    + "1 March, in 2027, and not on a Sunday");
        }
        if (!node.path("wheels").isInt() || node.path("wheels").asInt() < 1 || node.path("wheels").asInt() > 200) {
            mistakes.add(where + ": wheels is a number from 1 to 200, not " + node.path("wheels"));
        }
        if (node.has("cancelled") && !node.path("cancelled").isBoolean()) {
            mistakes.add(where + ": cancelled is true or false");
        }
        Page.Line line = new Page.Line(day.orElse(start.day()), node.path("wheels").asInt(0),
                node.path("cancelled").asBoolean(false));
        if (line.cancelled() && !line.equals(new Page.Line(start.day(), start.wheels(), true))) {
            mistakes.add(where + ": a cancelled order keeps its day and its wheels");
        }
        return line;
    }

    private boolean hasFields(String where, JsonNode node, Set<String> needed, Set<String> allowed) {
        if (!node.isObject()) {
            mistakes.add(where + ": it needs the fields " + needed.stream().sorted().toList());
            return false;
        }
        needed.stream().sorted().filter(field -> !node.has(field)).forEach(field -> mistakes.add(where + ": " + field
                + " is missing"));
        node.propertyNames().stream().filter(field -> !needed.contains(field) && !allowed.contains(field))
                .forEach(field -> mistakes.add(where + ": there is no field " + field));
        return needed.stream().allMatch(node::has);
    }

    private String text(String where, JsonNode node) {
        if (node.isString() && !node.asString().isBlank()) {
            return node.asString();
        }
        if (!node.isMissingNode()) {
            mistakes.add(where + ": " + node + " is no text. Put it in quotes");
        }
        return "?";
    }

    private void twice(String what, List<String> texts) {
        Set<String> had = new HashSet<>();
        texts.stream().filter(text -> !had.add(text.toLowerCase().replaceAll("\\W+", " ").strip()))
                .forEach(text -> mistakes.add("the same " + what + " twice: " + text));
    }
}
