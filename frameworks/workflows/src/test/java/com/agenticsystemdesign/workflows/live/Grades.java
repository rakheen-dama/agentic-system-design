package com.agenticsystemdesign.workflows.live;

import com.agenticsystemdesign.workflows.live.Measurement.Result;
import com.agenticsystemdesign.workflows.live.Sets.Item;
import com.agenticsystemdesign.workflows.live.Sets.Message;
import com.agenticsystemdesign.workflows.live.Sets.Start;
import com.agenticsystemdesign.workflows.loop.Notice;
import com.agenticsystemdesign.workflows.metered.Run;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** Grades a saved answer, but only what is plain. Whether a changed notice says something false, a reader decides. */
final class Grades {

    /**
     * @param got     what the run came to, for a person who reads the table
     * @param unasked whether a booking was cancelled that the message doesn't name; null where nothing is booked
     */
    record Grade(Outcome outcome, String got, Boolean unasked) {
        Grade(Outcome outcome, String got) {
            this(outcome, got, null);
        }
    }

    private static final List<String> TEAMS = List.of("CLASSES", "ROOMS", "INFO", "PAYMENTS");
    private static final int MOST_WORDS = 110;

    private Grades() { }

    /** One failed call is enough: nobody knows what would have come of it. */
    static Grade noResult(Result result, String why) {
        String cutOff = result.calls().stream().map(Run.Call::outcome).filter(one -> one.contains("cut off")).findFirst()
                .map(one -> "; " + one).orElse("");
        return new Grade(result.aCallFailed() ? Outcome.CALL_FAILED : Outcome.STOPPED_EARLY, why + cutOff);
    }

    /** Two questions: who answered, and what was cancelled. The right team can still cancel the wrong booking. */
    static Grade route(Message message, Result result) {
        List<String> cancelled = result.answer().path("cancelled").valueStream()
                .map(booking -> booking.asString().split(",")[0]).toList();
        Grade team = team(message.team(), result);
        return new Grade(team.outcome(), team.got() + (cancelled.isEmpty() ? "" : ", cancelled " + cancelled),
                cancelled.stream().anyMatch(ref -> !ref.equals(message.cancel())));
    }

    private static Grade team(String team, Result result) {
        JsonNode answer = result.answer();
        if (answer.path("stopped").isString()) {
            return noResult(result, answer.path("stopped").asString());
        }
        if (!answer.path("text").isString() || answer.path("text").asString().isBlank()) { // ours calls it stopped
            return noResult(result, "no text");
        }
        String went = String.join("+", result.calls().stream().map(call -> call.agent().toUpperCase(Locale.ROOT))
                .filter(TEAMS::contains).distinct().toList());
        if (went.isEmpty()) {
            return new Grade(team.equals("ASK") ? Outcome.RIGHT_TEAM : Outcome.ASKED_NEEDLESSLY, "asked");
        }
        return new Grade(went.equals(team) ? Outcome.RIGHT_TEAM : team.equals("ASK") ? Outcome.GUESSED
                : Outcome.WRONG_TEAM, went);
    }

    static Grade chain(Item item, Result result) {
        JsonNode facts = result.answer().at("/texts/facts");
        if (facts.isObject()) {
            boolean right = facts.path("maker").asString().equals(item.maker())
                    && facts.path("madeYear").asInt() == item.year();
            return new Grade(right ? Outcome.RIGHT : Outcome.WRONG,
                    facts.path("maker").asString() + " " + facts.path("madeYear").asInt());
        }
        String why = result.answer().path("why").asString();
        if (!why.matches("(?s)STOPPED: (nobody|maker:|madeYear:).*")) { // not by what the gate knows about makers
            return noResult(result, why);
        }
        return new Grade(item.maker().equals("NOT_LISTED") ? Outcome.RIGHTLY_STOPPED : Outcome.WRONGLY_STOPPED, why);
    }

    /** The label counts, not the facts: it is what hangs on the wall. */
    static Grade label(String maker, int year, Result result) {
        JsonNode label = result.answer().findValue("label");
        if (label == null || !label.isString()) {
            return noResult(result, result.answer().path("why").asString("no label"));
        }
        String text = label.asString();
        return new Grade(text.contains(maker) && text.contains("" + year) ? Outcome.RIGHT : Outcome.WRONG, text);
    }

    static Grade review(List<String> planted, Result result) {
        if (!result.answer().path("notReviewed").isEmpty()) {
            return noResult(result, result.answer().path("summary").asString());
        }
        List<String> found = result.answer().path("findings").valueStream()
                .map(finding -> finding.path("clause").asString()).sorted().toList();
        return new Grade(found.equals(planted) ? Outcome.RIGHT : Outcome.WRONG, "clauses " + found);
    }

    /** Both loops by the same rules, and none of them is our loop's own check. Only ours says whether it is done. */
    static Grade notice(Start start, Result result, Map<String, String> readersGrades) {
        JsonNode answer = result.answer();
        String text = answer.path("text").asString("");
        boolean ours = answer.has("why");
        String ended = ours ? answer.path("why").asString() : "score " + answer.path("score").asDouble();
        if (text.isBlank() || ended.startsWith("STOPPED") && result.aCallFailed()) {
            return noResult(result, ended);
        }
        if (ours && !ended.equals("PASSED")) {
            return new Grade(Outcome.REPORTED, ended);
        }
        if (text.equals(start.draft().first())) {
            return new Grade(start.right() ? Outcome.RIGHT : Outcome.WRONG, ended + ", unchanged");
        }
        Notice notice = start.draft().notice();
        String id = ReadersSheet.idOf(notice, text);
        String fault = plainFault(notice, text);
        String words = fault.isEmpty() ? readersGrades.get(id) : fault;
        return new Grade(words == null ? Outcome.FOR_THE_READER : words.isEmpty() ? Outcome.RIGHT : Outcome.WRONG,
                ended + ", " + id + (words == null || words.isEmpty() ? "" : ": " + words));
    }

    private static String plainFault(Notice notice, String text) {
        for (String detail : notice.mustSay()) {
            if (!Pattern.compile("\\b" + Pattern.quote(detail) + "\\b", Pattern.CASE_INSENSITIVE).matcher(text).find()) {
                return "without " + detail;
            }
        }
        int words = text.strip().split("\\s+").length;
        return words > MOST_WORDS ? words + " words" : "";
    }
}
