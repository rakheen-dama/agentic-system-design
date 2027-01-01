package com.agenticsystemdesign.deepresearchagent.rivals;

import com.agenticsystemdesign.deepresearchagent.gateway.Form;
import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.research.TwoSearches;
import com.agenticsystemdesign.deepresearchagent.rivals.AnswerForm.Filled;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import com.agenticsystemdesign.deepresearchagent.search.OneLine;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.sources.Found;
import com.agenticsystemdesign.deepresearchagent.sources.Judged;
import com.agenticsystemdesign.deepresearchagent.sources.Reading;
import com.agenticsystemdesign.deepresearchagent.sources.Sources;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * One prompt with every page that this module reads, and all its rules. The model fills in a row for each page, and then
 * it adds them up. Code adds the same rows up once more, with this module's own {@link Sources}.
 */
public final class OnePrompt implements Rival {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FrozenWeb web;
    private final ModelGateway gateway;

    public OnePrompt(FrozenWeb web, ModelGateway gateway) {
        this.web = web;
        this.gateway = gateway;
    }

    /**
     * One reply, added up twice.
     *
     * @param model what the model makes of its rows
     * @param code  what {@link Sources} makes of them
     * @param rows  each row with its standing; none if the reply can't be read
     */
    public record Twice(Answer model, Answer code, List<Judged> rows) { }

    @Override
    public Version version() {
        return Version.ONE_PROMPT;
    }

    @Override
    public Answer answer(Question question, Asked asked, Run run) {
        return ask(question, asked, run).model();
    }

    public Twice ask(Question question, Asked asked, Run run) {
        Map<String, Page> pages = new LinkedHashMap<>();
        for (var brought : TwoSearches.bring(question, asked.since(), web.on(asked.on()))) {
            if (brought.unread().isEmpty()) {
                pages.put("S" + (pages.size() + 1), brought.page());
            }
        }
        run.record("PAGES", Map.of("searches", TwoSearches.words(question), "read",
                pages.values().stream().map(Page::url).toList()));
        if (pages.isEmpty()) { // nothing to fill in, as in the module: no row, and nobody who found it out
            Filled nobody = new Filled("NOT_KNOWN", 0, "");
            return twice(pages, List.of(), nobody, nobody);
        }
        ModelResponse reply = gateway.complete(run, new ModelRequest("one prompt", List.of(
                Message.system("Use the pages below only. Today is " + Told.day(asked.on()) + ".\n"
                        + rowsFirst(question.kind(), asked.sold()) + AnswerForm.asked(question.kind(),
                                Told.whoCounts(asked.since()) + Told.whenTheyAgree())),
                Message.user(Told.pages(pages) + "\n\nQuestion: " + question.text())),
                1500, form(question.kind(), List.copyOf(pages.keySet()))));
        Filled byModel = AnswerForm.read(reply, question.kind());
        List<Reading> readings;
        try {
            readings = rows(reply, question.kind(), pages);
        } catch (JacksonException | IllegalArgumentException e) {
            return twice(pages, List.of(), byModel, AnswerForm.unusable(reply));
        }
        List<Judged> rows = new Sources(question.text(), readings).judge();
        return twice(pages, rows, byModel, addedUp(rows));
    }

    /** What code makes of the rows: the same two lines as in the module. */
    private static Filled addedUp(List<Judged> rows) {
        List<String> counted = rows.stream().filter(row -> row.standing() == Standing.COUNTS)
                .map(row -> row.reading().answer()).toList();
        return new Filled(Sources.together(counted), counted.size(), "");
    }

    // ── The rows ─────────────────────────────────────────────────────

    private static String rowsFirst(Kind kind, String sold) {
        return """
                First go through the pages, one row for each page that says something to the question:
                page: its name.
                says: what this page says to the question: %s. The publishers' own result, not somebody else's that \
                they mention.
                who_found_out: THIS_PAGE if whoever publishes it measured, counted or asked people themselves, or it \
                comes from records that they keep; SOMEBODY_ELSE if it passes on what others found out; NOT_SAID if it \
                doesn't tell how anybody knows.
                publisher_sells: YES if whoever publishes it sells %s, else NO.
                taken_back: YES if the same people take it back on another page, else NO.
                Then fill in the rest from your rows.
                """.formatted(kind == Kind.PERCENT ? "the number of percent" : "YES or NO (NO also for no effect)", sold);
    }

    private static ObjectNode form(Kind kind, List<String> names) {
        ObjectNode row = Form.object("page", Form.oneOf(names),
                "says", kind == Kind.PERCENT ? Form.number() : Form.oneOf("YES", "NO"),
                "who_found_out", Form.oneOf("THIS_PAGE", "SOMEBODY_ELSE", "NOT_SAID"),
                "publisher_sells", Form.oneOf("YES", "NO"), "taken_back", Form.oneOf("YES", "NO"));
        return AnswerForm.of(kind, "rows", Form.list(names.size(), row));
    }

    /**
     * A row is a {@link Reading} without sentences, so of two pages only their words can be compared. The first row of a
     * page stands.
     *
     * @throws IllegalArgumentException if a row isn't as the form asks for it
     */
    private static List<Reading> rows(ModelResponse reply, Kind kind, Map<String, Page> pages) {
        JsonNode rows = JSON.readTree(reply.content()).path("rows");
        if (!rows.isArray()) {
            throw new IllegalArgumentException("no rows");
        }
        Map<String, Reading> byPage = new LinkedHashMap<>();
        for (JsonNode row : rows) {
            String name = oneOf(row, "page", pages.keySet());
            String says = kind == Kind.YES_NO ? oneOf(row, "says", Set.of("YES", "NO")) : number(row.path("says"));
            Found found = Found.valueOf(oneOf(row, "who_found_out", Set.of("THIS_PAGE", "SOMEBODY_ELSE", "NOT_SAID")));
            boolean sells = oneOf(row, "publisher_sells", Set.of("YES", "NO")).equals("YES");
            boolean takenBack = oneOf(row, "taken_back", Set.of("YES", "NO")).equals("YES");
            if (!says.isEmpty()) {
                byPage.putIfAbsent(name, new Reading(pages.get(name), says, "", found == Found.NOT_SAID ? "" : "we",
                        found, sells, takenBack));
            }
        }
        return List.copyOf(byPage.values());
    }

    private static String oneOf(JsonNode row, String field, Set<String> values) {
        String value = row.path(field).asString("");
        if (!values.contains(value)) {
            throw new IllegalArgumentException("no " + field);
        }
        return value;
    }

    /** What is no percentage is how the model says that a page doesn't answer: -1 and -2 stand in its form below. */
    private static String number(JsonNode says) {
        if (!says.isIntegralNumber()) {
            throw new IllegalArgumentException("no number");
        }
        return says.canConvertToInt() && says.asInt() >= 0 && says.asInt() <= 100 ? "" + says.asInt() : "";
    }

    // ── The screen ───────────────────────────────────────────────────

    private static Twice twice(Map<String, Page> pages, List<Judged> rows, Filled byModel, Filled byCode) {
        List<String> lines = new ArrayList<>();
        lines.add("One prompt with the " + pages.size() + " pages of two searches that hold one of the question's words."
                + " Its rows:");
        rows.forEach(row -> lines.add(Screen.cut(inWords(row.reading()))));
        lines.add("It adds them up:");
        lines.addAll(byModel.lines());
        lines.add("Code adds up the same rows:");
        lines.addAll(byCode.lines());
        return new Twice(answer(byModel, lines), answer(byCode, lines), rows);
    }

    private static String inWords(Reading row) {
        return "  %-11s %-13s %-9s %-10s %s \"%s\"".formatted(Filled.inWords(row.answer()), row.found(),
                row.sells() ? "sells it" : "", row.takenBack() ? "taken back" : "", row.page().site(),
                OneLine.of(row.page().title()));
    }

    private static Answer answer(Filled filled, List<String> lines) {
        return new Answer(filled.says(), filled.sources(), filled.why(), lines);
    }
}
