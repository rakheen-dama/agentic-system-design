package com.agenticsystemdesign.personalassistant.broker;

import java.time.Duration;
import java.time.Instant;

/**
 * Component 9: what to do with an action found EXECUTING (an attempt died or lost its response, so whether the
 * provider did it can't be told). Guarantee: <b>never done twice, never reported done unless it was</b>. The answer
 * comes from what the provider can promise, not from hope:
 * <pre>
 * provider still holds our idempotency key  -> RESEND with the same key (the provider returns the first result)
 * else read back:  found                    -> DONE
 *                  absent, strong read-back -> RESEND (it really didn't happen)
 *                  absent, eventual         -> UNKNOWN (it may just not show yet)
 *                  read-back unavailable    -> UNKNOWN
 * </pre>
 * UNKNOWN goes to the user ("did it happen?"), never to a blind retry. Pure.
 */
public final class RecoveryPlan {

    /** How far a read-back can be trusted: STRONG shows every completed write, EVENTUAL may lag. */
    public enum ReadBack { STRONG, EVENTUAL }

    /** @param keyRetention how long the provider honours an idempotency key; null if it takes none */
    public record Capabilities(Duration keyRetention, ReadBack readBack) { }

    public enum Found { FOUND, ABSENT, UNAVAILABLE }

    public enum Step { RESEND, DONE, UNKNOWN }

    private RecoveryPlan() {
    }

    /** What each kind's provider promises (see {@link ActionKind}). */
    public static Capabilities of(ActionKind kind, Duration calendarKeyRetention) {
        return switch (kind) {
            case CREATE_EVENT -> new Capabilities(calendarKeyRetention, ReadBack.STRONG);
            case SEND_EMAIL -> new Capabilities(null, ReadBack.EVENTUAL);
            case WEB_FORM -> new Capabilities(null, ReadBack.STRONG);
        };
    }

    /**
     * Whether a resend with the same key is safe without looking: the key was first sent at {@code firstSentAt}, so
     * the provider still holds it until {@code firstSentAt + retention}.
     */
    public static boolean keyStillHeld(Capabilities caps, Instant firstSentAt, Instant now) {
        return caps.keyRetention() != null && firstSentAt != null && now.isBefore(firstSentAt.plus(caps.keyRetention()));
    }

    /** The step once the read-back has answered (only asked when no key covers a resend). */
    public static Step afterReadBack(Capabilities caps, Found found) {
        return switch (found) {
            case FOUND -> Step.DONE;
            case ABSENT -> caps.readBack() == ReadBack.STRONG ? Step.RESEND : Step.UNKNOWN;
            case UNAVAILABLE -> Step.UNKNOWN;
        };
    }
}
