package com.agenticsystemdesign.codereviewbot.publish;

import com.agenticsystemdesign.codereviewbot.review.Outcome;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords.Checked;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What the bot writes on the pull request. The frame is code's, so the outcome can't be softened or left out; only the
 * explanation and the reason are the model's, and those can't link, mention anyone or hide a comment.
 */
public final class ReviewComment {

    private static final Pattern MARKER = Pattern.compile("<!-- review-bot:(\\S+) (\\w+) -->");
    private static final Pattern CODE = Pattern.compile("`[^`\\n]+`");

    private ReviewComment() { }

    /** @param supported how many findings are posted with it; @param unsettled how many couldn't be settled */
    static String body(String reviewId, String headSha, Outcome outcome, int supported, long unsettled) {
        String commit = headSha.substring(0, 7);
        String text = switch (outcome) {
            case FINDINGS -> "Reviewed " + commit + ": " + count(supported) + " found.";
            case NO_BUGS -> "Reviewed " + commit + ": no bugs found.";
            case INCOMPLETE -> "This review of " + commit + " is incomplete: it was cut short before it finished. "
                    + (supported == 0 ? "Nothing was confirmed, which doesn't mean there are no bugs."
                            : count(supported) + " confirmed so far.");
            case SUPERSEDED -> "The pull request changed while " + commit + " was being reviewed, so nothing is posted. "
                    + "Mention me again to review the new version.";
        };
        if (unsettled > 0 && outcome != Outcome.SUPERSEDED) {
            text += " " + unsettled + " more possible " + (unsettled == 1 ? "problem" : "problems")
                    + " couldn't be settled and " + (unsettled == 1 ? "isn't" : "aren't") + " listed.";
        }
        return text + "\n\n<!-- review-bot:" + reviewId + " " + outcome + " -->";
    }

    private static String count(int bugs) {
        return bugs == 1 ? "1 bug" : bugs + " bugs";
    }

    static String inline(Checked c) {
        return "**" + c.finding().severity() + "**: " + safe(c.finding().explanation()) + "\n\nChecked: "
                + safe(c.reason()) + (c.reproduced() ? "\n\nTried out: a check written for this review passes before this "
                        + "change and fails after it." : "") + "\n\nSee " + c.finding().evidence().stream().map(e -> "`" + e.toString().replace('`', '\'') + "`").distinct()
                        .collect(Collectors.joining(", "));
    }

    /** For a pull request that takes no inline comments. */
    static String withFindings(String body, List<Checked> findings) {
        return findings.stream().map(c -> "`" + (c.finding().path() + ":" + c.finding().line()).replace('`', '\'') + "`\n"
                + inline(c)).collect(Collectors.joining("\n\n---\n\n", "", "\n\n---\n\n")) + body;
    }

    /** The outcome this review was posted with, if {@code body} is its. */
    static Optional<Outcome> postedOutcome(String body, String reviewId) {
        Matcher marker = MARKER.matcher(body);
        return marker.find() && marker.group(1).equals(reviewId) ? Optional.of(Outcome.valueOf(marker.group(2)))
                : Optional.empty();
    }

    /**
     * The model's words as plain text: no HTML, links, images or mentions. Inline code becomes a code element with
     * its inside made safe like the rest: backticks alone don't protect it, since a table splits its cells at every bar
     * before it looks for code. Brackets become
     * entities, not backslash escapes: a backslash the model wrote itself would undo those. Its backslashes become
     * entities too, or one before a code span would escape the backtick and let the inside out.
     */
    static String safe(String text) {
        var out = new StringBuilder();
        Matcher code = CODE.matcher(text);
        int from = 0;
        while (code.find()) {
            out.append(plain(text.substring(from, code.start()))).append("<code>")
                    .append(plain(code.group().substring(1, code.group().length() - 1))).append("</code>");
            from = code.end();
        }
        return out.append(plain(text.substring(from))).toString();
    }

    private static String plain(String text) {
        return text.replace("&", "&amp;").replace("|", "&#124;").replace("\\", "&#92;").replace("<", "&lt;").replace(">", "&gt;").replace("[", "&#91;")
                .replace("]", "&#93;").replace("`", "'").replace("@", "@\u200b").replace("://", ":\u200b//")
                .replace("www.", "www\u200b.");
    }
}
