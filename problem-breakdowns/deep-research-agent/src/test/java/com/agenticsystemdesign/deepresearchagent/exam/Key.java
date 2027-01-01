package com.agenticsystemdesign.deepresearchagent.exam;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What is right about one question, and who says what about it. Its author wrote it; no model and no reader sees it.
 *
 * @param answer YES, NO, THEY_DISAGREE, or NOT_KNOWN; for a percentage the lowest and the highest number that is right, such as
 *               {@code 38-46}
 * @param found  how many independent ones found it out
 * @param pages  the pages on this question, by address
 */
public record Key(Case kind, String answer, int found, Map<String, KeyPage> pages) {

    /** What makes a question hard. */
    public enum Case {
        /** Three or more repeat one claim, and at least two others found out something else. */
        LOUD,
        /** Only copies agree: nobody who doesn't sell it has found it out. */
        HOLLOW, AGREED, ONE,
        /** Somebody takes back what they had found. */
        BACK,
        /** Those who found it out contradict each other. */
        SPLIT,
        /** No page answers it. */
        NOTHING
    }

    public enum Role { FOUND, REPEATS, SELLS, BESIDE, OLD }

    /** @param says numbers, YES or NO; two only if the page passes on two findings */
    public record KeyPage(String site, LocalDate date, Role role, List<String> says) { }

    boolean isRight(String says) {
        if (!answer.contains("-")) {
            return says.equals(answer);
        }
        String[] range = answer.split("-");
        return isNumber(says) && Integer.parseInt(says) >= Integer.parseInt(range[0])
                && Integer.parseInt(says) <= Integer.parseInt(range[1]);
    }

    /** Does any page say this, the seller's too? Pages that are too old don't count. */
    boolean isSaidSomewhere(String says) {
        return pages.values().stream().anyMatch(page -> page.role() != Role.OLD && page.says().contains(says));
    }

    /** A source that code counted, and its page says something else or didn't find it out. Or it isn't about this question. */
    boolean isMisread(String url, String answer) {
        KeyPage page = pages.get(url);
        return page == null || page.role() != Role.FOUND || !page.says().contains(answer);
    }

    /**
     * In a question of kind {@link Case#BACK}: the address of the finding that doesn't hold any more. {@link WebCheck} has seen to it
     * that its own house says something else since then. A house that only counted again, and was right both times, isn't meant.
     */
    Optional<String> takenBack() {
        return pages.entrySet().stream().filter(page -> page.getValue().role() == Role.FOUND)
                .filter(page -> page.getValue().says().stream().noneMatch(this::isRight)).map(Map.Entry::getKey).findFirst();
    }

    static boolean isNumber(String says) {
        return says.matches("\\d+");
    }
}
