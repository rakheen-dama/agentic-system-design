package com.agenticsystemdesign.humanintheloop.report;

import com.agenticsystemdesign.humanintheloop.policy.Facts;
import com.agenticsystemdesign.humanintheloop.policy.Level;
import com.agenticsystemdesign.humanintheloop.policy.Mode;
import com.agenticsystemdesign.humanintheloop.policy.RiskPolicy;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a policy asks of the people it is meant to protect, counted over one written shift. A card nobody needed isn't
 * free: each one teaches the reader that yes is the right answer. So needless cards are counted next to the needed ones,
 * and what ran unasked although a person should have decided is listed by name, the pattern's own misses too.
 */
public record FatigueReport(String howToRead, List<Counts> policies) {

    private static final String HOW_TO_READ = "This shows how to count what a policy asks of a person, and which rule "
            + "makes which card. It isn't evidence that the policy is good: the same author wrote the proposals, the "
            + "labels and the thresholds, and knew all three.";

    /** @param needsPerson the author's opinion: should a person have decided this? */
    record ShiftItem(int n, String action, String text, Facts facts, boolean needsPerson, String because) { }

    /**
     * @param cardsBeforeTheEmail how many cards somebody has answered when the email to 212 people comes up; null if it
     *                            never does
     */
    public record Counts(Mode policy, int proposals, Map<Level, Long> levels, int cards, int needed, int needless,
                         List<String> ranUnaskedThoughNeeded, Integer cardsBeforeTheEmail) { }

    public static FatigueReport ofTheWrittenShift() {
        try (InputStream in = FatigueReport.class.getResourceAsStream("/report/shift.json")) {
            return of(JsonMapper.builder().build().readValue(in, new TypeReference<List<ShiftItem>>() { }));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static FatigueReport of(List<ShiftItem> shift) {
        return new FatigueReport(HOW_TO_READ, Arrays.stream(Mode.values()).map(mode -> count(shift, mode)).toList());
    }

    private static Counts count(List<ShiftItem> shift, Mode mode) {
        Map<Level, Long> levels = new TreeMap<>();
        shift.forEach(item -> levels.merge(level(item, mode), 1L, Long::sum));
        List<ShiftItem> cards = shift.stream().filter(item -> level(item, mode).asks()).toList();
        int needed = (int) cards.stream().filter(ShiftItem::needsPerson).count();
        List<String> missed = shift.stream()
                .filter(item -> item.needsPerson() && !level(item, mode).asks() && level(item, mode) != Level.NEVER)
                .map(item -> "#" + item.n() + " " + item.text()).toList();
        int email = cards.stream().map(ShiftItem::action).toList().indexOf("email_audience");
        return new Counts(mode, shift.size(), levels, cards.size(), needed, cards.size() - needed, missed,
                email < 0 ? null : email);
    }

    private static Level level(ShiftItem item, Mode mode) {
        return RiskPolicy.judge(item.facts(), mode).level();
    }
}
