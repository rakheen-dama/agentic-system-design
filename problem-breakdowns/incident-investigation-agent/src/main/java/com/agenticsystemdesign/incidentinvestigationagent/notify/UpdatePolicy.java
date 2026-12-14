package com.agenticsystemdesign.incidentinvestigationagent.notify;

import com.agenticsystemdesign.incidentinvestigationagent.slack.SlackMessage;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rules that keep responders' updates new, grounded and posted once. Pure.
 * <ul>
 *   <li><b>Only new findings.</b> The summarizer is asked only when the findings version grew.</li>
 *   <li><b>Posted once.</b> An update is a row before it is a post. A request that finds its own row (a retried
 *       activity) never writes a second one; a row without a Slack ts may have been posted by the attempt that died,
 *       so the thread is read back for its update id before posting again. Slack has no idempotency key for
 *       {@code chat.postMessage}: the metadata is the key.</li>
 *   <li><b>No invented links.</b> Only this investigation's evidence is cited; any other {@code ev-N} the model wrote
 *       is taken out of the text.</li>
 * </ul>
 */
public final class UpdatePolicy {

    public static final String EVENT_TYPE = "incident_update";

    /** An {@code updates} row. {@code slackTs} null: not known to be posted. */
    public record Row(int seq, String kind, int findingsVersion, String text, String slackTs, Instant createdAt) { }

    public enum Delivery {
        /** A fresh row: post it. */
        POST,
        /** An earlier attempt may have posted it: look for its update id first. */
        READ_BACK,
        /** Posted and recorded. */
        DONE
    }

    private static final Pattern REF = Pattern.compile("\"?\\bev-(\\d+)\\b\"?");

    private UpdatePolicy() { }

    public static boolean worthAsking(int findingsVersion, int lastVersion) {
        return findingsVersion > lastVersion;
    }

    /**
     * Whether the investigation's latest row is this request's own (written by an earlier attempt), so no new row is
     * written. A row not yet posted is always resumed. A posted one is this request's when it is the only one of its
     * kind (INITIAL, FINAL), says the same findings version (FINDING), or is younger than the heartbeat interval
     * (HEARTBEAT: the workflow asks only after that much silence).
     */
    public static boolean resumes(Row latest, String kind, int findingsVersion, Instant now, Duration heartbeat) {
        if (latest == null || !latest.kind().equals(kind)) {
            return false;
        }
        if (latest.slackTs() == null) {
            return true;
        }
        return switch (kind) {
            case "FINDING" -> latest.findingsVersion() == findingsVersion;
            case "HEARTBEAT" -> latest.createdAt().isAfter(now.minus(heartbeat));
            default -> true;
        };
    }

    public static Delivery delivery(Row row, boolean justWritten) {
        if (row.slackTs() != null) {
            return Delivery.DONE;
        }
        return justWritten ? Delivery.POST : Delivery.READ_BACK;
    }

    public static String updateId(String investigationId, int seq) {
        return investigationId + "/" + seq;
    }

    /** Slack's message metadata for one update. */
    public static Map<String, Object> metadata(String updateId) {
        return Map.of("event_type", EVENT_TYPE, "event_payload", Map.of("update_id", updateId));
    }

    /** The ts of the message that carries {@code updateId}, if an earlier attempt posted it. */
    public static Optional<String> postedTs(List<SlackMessage> messages, String updateId) {
        return messages.stream().filter(m -> EVENT_TYPE.equals(m.metadata().get("event_type"))
                        && m.metadata().get("event_payload") instanceof Map<?, ?> p && updateId.equals(p.get("update_id")))
                .map(SlackMessage::ts).findFirst();
    }

    /** {@code text} without any {@code ev-N} that isn't this investigation's. */
    public static String withoutStrangers(String text, Set<Integer> owned) {
        Matcher m = REF.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, owned.contains(seq(m.group(1))) ? Matcher.quoteReplacement(m.group())
                    : "");
        }
        m.appendTail(out);
        return out.toString().replaceAll(" ?\\(\\s*\\)| ?\\[\\s*]", "").replaceAll(" {2,}", " ");
    }

    /** The evidence an update cites: every {@code ev-N} in its text that is this investigation's, once, in order. */
    public static List<Integer> cited(String text, Set<Integer> owned) {
        List<Integer> seqs = new ArrayList<>();
        Matcher m = REF.matcher(text);
        while (m.find()) {
            int seq = seq(m.group(1));
            if (owned.contains(seq) && !seqs.contains(seq)) {
                seqs.add(seq);
            }
        }
        return seqs;
    }

    /** An evidence number, or -1 when it is too long to be one (so it counts as foreign and is dropped). */
    private static int seq(String digits) {
        return digits.length() > 9 ? -1 : Integer.parseInt(digits);
    }
}
