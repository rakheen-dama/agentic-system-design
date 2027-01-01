package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import java.util.List;
import java.util.stream.Stream;

/**
 * One question, answered by one version: how it ended, and every call on the way. This is a line of the results file, and all
 * that the grader gets.
 *
 * @param of       the question's id, or the decision's
 * @param stop     why this is no answer of the version's, or null if it is one
 * @param says     a number of percent, YES, NO, THEY_DISAGREE, NOT_KNOWN, NO_USABLE_REPLY, or STOPPED by a limit of ours; REPORT
 *                 and PROPOSALS for a decision
 * @param codeSays what code makes of one prompt's rows, or null
 * @param places   what became of each page: every page of this module's report, or every row of the one prompt
 * @param searches an agent's own, or those of this module
 * @param opened   the pages that an agent read
 * @param text     the report on a decision, or the proposed questions
 * @param calls    in their order, failed ones too
 * @param earlier  calls of tries that came to nothing, when it was asked again
 * @param waited   milliseconds from the question to the end
 */
public record Result(String of, Who who, Stop stop, String says, int sources, Added codeSays, List<Place> places,
                     List<Search> searches, List<String> opened, String text, List<Call> calls, List<Call> earlier, long waited) {

    public enum Who {
        PLAIN_AGENT, CAREFUL_AGENT, ONE_PROMPT, MODULE,
        /** One agent with the whole of what the town asks, and no list. */
        AGENT_ALONE,
        PROPOSER
    }

    /** Who has ended it: the model, which gave no answer, or we. */
    public enum By { MODEL, OUR_LIMIT, OUR_MISTAKE }

    public record Stop(By by, String what) { }

    public record Added(String says, int sources) { }

    /**
     * @param outcome   what became of the page, as in the report
     * @param answer    null unless it answers, and the same holds for its standing
     * @param sentence  what answers; a row of the one prompt has none
     * @param because   the page that is the reason for its standing, or null
     * @param askedAgain what newer pages of its house said when they were asked about it
     */
    public record Place(String url, String outcome, String answer, String standing, String sentence, String how, String because,
                        List<String> askedAgain) {

        boolean counts() {
            return "COUNTS".equals(standing);
        }
    }

    public record Search(String words, List<String> brought) { }

    /**
     * @param finish null if there was no answer, and then {@code error} says what there was
     * @param ms     the time the model worked on it, or if it doesn't say (Claude), the time that the call took
     * @param thinking how many of the written tokens were thinking; none in a file from before there was such a model
     * @param usd    of a failed call the most that it can have cost: whether it was billed, nobody tells
     */
    public record Call(String what, String reply, FinishReason finish, String error, int tokensRead, int cached,
                       int tokensWritten, Integer thinking, long ms, double usd) {

        public Call {
            thinking = thinking == null ? 0 : thinking;
        }

        public Call(String what, String reply, FinishReason finish, String error, int tokensRead, int cached, int tokensWritten,
                    long ms, double usd) {
            this(what, reply, finish, error, tokensRead, cached, tokensWritten, 0, ms, usd);
        }
    }

    /** Those who found it out, as code counted them. */
    List<Place> counted() {
        return places.stream().filter(Place::counts).toList();
    }

    Stream<Call> everyCall() {
        return Stream.concat(calls.stream(), earlier.stream());
    }
}
